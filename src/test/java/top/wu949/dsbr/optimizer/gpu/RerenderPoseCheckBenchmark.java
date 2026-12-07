package top.wu949.dsbr.optimizer.gpu;

import software.bernie.geckolib.cache.object.GeoBone;
import java.util.*;

/**
 * Issue #5: cost of RerenderPoses' bone consistency check on a Dragon Survival sized model (272 bones in
 * dragon_model.geo.json), and two equivalent checks that skip the scratch array. Run with {@code gradlew poseCheckBench}.
 * Not a JUnit test; plain nanoTime loops, so compare variants within one run on one machine only.
 */
public final class RerenderPoseCheckBenchmark {
    static final int F = RerenderPoses.FLOATS, BONES = 272, TEMPLATES = 12;
    private static float[] scratch = new float[0];
    private static byte[] scratchFlags = new byte[0];

    /** Same steps as RerenderPoses.unchanged: read every bone into a scratch array, then two Arrays.equals. */
    static boolean current(List<GeoBone> bones, float[] expected, byte[] expectedFlags) {
        int n = bones.size();
        if (scratch.length < n * F) { scratch = new float[n * F]; scratchFlags = new byte[n]; }
        RerenderPoses.state(bones, scratch, scratchFlags);
        return Arrays.equals(scratch, 0, n * F, expected, 0, n * F) && Arrays.equals(scratchFlags, 0, n, expectedFlags, 0, n);
    }

    private static boolean same(float a, float b) { return Float.floatToIntBits(a) == Float.floatToIntBits(b); }
    private static byte flags(GeoBone b) { return (byte)((b.isHidden() ? 1 : 0) | (b.isHidingChildren() ? 2 : 0)); }

    /** Compare while reading, Arrays.equals semantics (floatToIntBits), stop at the first difference. */
    static boolean fused(List<GeoBone> bones, float[] e, byte[] expectedFlags) {
        for (int i = 0, at = 0, n = bones.size(); i < n; i++, at += F) if (!sameBone(bones.get(i), e, at, expectedFlags[i])) return false;
        return true;
    }
    private static boolean sameBone(GeoBone b, float[] e, int at, byte flags) {
        return same(b.getRotX(), e[at]) && same(b.getRotY(), e[at + 1]) && same(b.getRotZ(), e[at + 2])
            && same(b.getPosX(), e[at + 3]) && same(b.getPosY(), e[at + 4]) && same(b.getPosZ(), e[at + 5])
            && same(b.getScaleX(), e[at + 6]) && same(b.getScaleY(), e[at + 7]) && same(b.getScaleZ(), e[at + 8])
            && same(b.getPivotX(), e[at + 9]) && same(b.getPivotY(), e[at + 10]) && same(b.getPivotZ(), e[at + 11]) && flags(b) == flags;
    }

    private static int raw(float v) { return Float.floatToRawIntBits(v); }
    /** Branch-light: XOR raw bits per bone; equal raw bits imply equal floatToIntBits, any difference is re-checked exactly. */
    static boolean fusedRaw(List<GeoBone> bones, float[] e, byte[] expectedFlags) {
        for (int i = 0, at = 0, n = bones.size(); i < n; i++, at += F) {
            var b = bones.get(i);
            int d = (raw(b.getRotX()) ^ raw(e[at])) | (raw(b.getRotY()) ^ raw(e[at + 1])) | (raw(b.getRotZ()) ^ raw(e[at + 2]))
                  | (raw(b.getPosX()) ^ raw(e[at + 3])) | (raw(b.getPosY()) ^ raw(e[at + 4])) | (raw(b.getPosZ()) ^ raw(e[at + 5]))
                  | (raw(b.getScaleX()) ^ raw(e[at + 6])) | (raw(b.getScaleY()) ^ raw(e[at + 7])) | (raw(b.getScaleZ()) ^ raw(e[at + 8]))
                  | (raw(b.getPivotX()) ^ raw(e[at + 9])) | (raw(b.getPivotY()) ^ raw(e[at + 10])) | (raw(b.getPivotZ()) ^ raw(e[at + 11]))
                  | (flags(b) ^ expectedFlags[i]);
            if (d != 0 && !sameBone(b, e, at, expectedFlags[i])) return false;
        }
        return true;
    }

    static List<GeoBone> model(int count, Random r) {
        var bones = new ArrayList<GeoBone>(count);
        for (int i = 0; i < count; i++) {
            var b = new GeoBone(i == 0 ? null : bones.get(r.nextInt(i)), "bone" + i, false, 0d, false, false);
            b.setRotX(r.nextFloat()); b.setRotY(r.nextFloat()); b.setRotZ(r.nextFloat());
            b.setPosX(r.nextFloat()); b.setPosY(r.nextFloat()); b.setPosZ(r.nextFloat());
            b.setPivotX(r.nextFloat() * 16); b.setPivotY(r.nextFloat() * 16); b.setPivotZ(r.nextFloat() * 16);
            if (r.nextInt(20) == 0) b.setHidden(true);
            bones.add(b);
        }
        return bones;
    }

    interface Check { boolean run(List<GeoBone> bones, float[] e, byte[] f); }
    private static volatile int sink;
    private static double nsPerCall(Check check, List<GeoBone> bones, float[][] e, byte[][] f, int calls) {
        long start = System.nanoTime(); int ok = 0;
        for (int i = 0; i < calls; i++) { int k = i % e.length; if (check.run(bones, e[k], f[k])) ok++; }
        long elapsed = System.nanoTime() - start; sink += ok; return (double)elapsed / calls;
    }
    private static double median(double[] v) { var c = v.clone(); Arrays.sort(c); return c[c.length / 2]; }

    /** Disagreements with the current check over random single-field edits, including -0/+0 and NaN payloads. */
    static int disagreements(int trials) {
        var bones = model(40, new Random(7)); float[] e = new float[40 * F]; byte[] f = new byte[40]; var r = new Random(11);
        float[] special = {0f, -0f, Float.NaN, Float.intBitsToFloat(0x7fc00001), Float.MIN_VALUE, 1f, Math.nextUp(1f)};
        int wrong = 0;
        for (int t = 0; t < trials; t++) {
            RerenderPoses.state(bones, e, f);
            var b = bones.get(r.nextInt(40)); float v = special[r.nextInt(special.length)];
            switch (r.nextInt(6)) {
                case 0 -> b.setRotX(v); case 1 -> b.setPosY(v); case 2 -> b.setScaleZ(v); case 3 -> b.setPivotX(v);
                case 4 -> b.setHidden(!b.isHidden()); default -> b.setChildrenHidden(!b.isHidingChildren());
            }
            if (r.nextBoolean()) RerenderPoses.state(bones, e, f); // half the trials compare an unchanged pose
            boolean expected = current(bones, e, f);
            if (expected != fused(bones, e, f) || expected != fusedRaw(bones, e, f)) wrong++;
        }
        return wrong;
    }

    public static void main(String[] args) {
        System.out.println("equivalence: 200000 random edits, disagreements=" + disagreements(200_000));
        var bones = model(BONES, new Random(5));
        float[][] expected = new float[TEMPLATES][BONES * F]; byte[][] flags = new byte[TEMPLATES][BONES];
        for (int k = 0; k < TEMPLATES; k++) RerenderPoses.state(bones, expected[k], flags[k]);
        Check[] checks = {RerenderPoseCheckBenchmark::current, RerenderPoseCheckBenchmark::fused, RerenderPoseCheckBenchmark::fusedRaw};
        String[] names = {"current", "fused", "fusedRaw"};
        int calls = 200_000, rounds = 15;
        for (int w = 0; w < 5; w++) for (var c : checks) nsPerCall(c, bones, expected, flags, calls);
        var out = new StringBuilder();
        for (int which : new int[]{-1, 0, BONES - 1}) {
            float old = which < 0 ? 0 : bones.get(which).getRotX();
            if (which >= 0) bones.get(which).setRotX(old + 1);
            double[][] ns = new double[checks.length][rounds];
            // Rotate the order each round so drift affects every variant alike.
            for (int i = 0; i < rounds; i++) for (int j = 0; j < checks.length; j++) { int c = (i + j) % checks.length; ns[c][i] = nsPerCall(checks[c], bones, expected, flags, calls); }
            if (which >= 0) bones.get(which).setRotX(old);
            out.append(which < 0 ? "all " + BONES + " bones equal" : "difference at bone " + which).append(':');
            for (int c = 0; c < checks.length; c++) out.append(String.format(Locale.ROOT, " %s %.0f ns", names[c], median(ns[c])));
            out.append('\n');
        }
        double[] capture = new double[rounds];
        for (int i = 0; i < rounds; i++) { long t = System.nanoTime(); for (int j = 0; j < calls; j++) RerenderPoses.state(bones, expected[j % TEMPLATES], flags[j % TEMPLATES]); capture[i] = (double)(System.nanoTime() - t) / calls; }
        out.append(String.format(Locale.ROOT, "base-pass capture state(): %.0f ns%n", median(capture)));
        System.out.print(out);
    }
}
