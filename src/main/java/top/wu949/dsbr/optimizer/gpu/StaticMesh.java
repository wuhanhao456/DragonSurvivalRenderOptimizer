package top.wu949.dsbr.optimizer.gpu;

import com.mojang.blaze3d.vertex.PoseStack;
import org.joml.*;
import org.lwjgl.opengl.GL15;
import org.lwjgl.system.MemoryUtil;
import software.bernie.geckolib.cache.object.*;
import software.bernie.geckolib.util.RenderUtil;
import top.wu949.dsbr.optimizer.compat.Contracts.FlatNormals;
import top.wu949.dsbr.optimizer.compat.OptimizerMixinPlugin;
import java.nio.ByteBuffer;
import java.util.*;

/** Immutable geometry extracted from Gecko's baked cubes, retaining cube pivot rotations. */
public final class StaticMesh implements AutoCloseable {
    /**
     * Flat-normal flag bits. GeckoLib up to 4.9.3: bits 0-2 take the absolute value of the normal's x/y/z for cubes
     * flat in another axis. GeckoLib 4.9.4+: this bit marks a quad lying in a zero-thickness axis, whose normal is
     * negated when it faces away from the camera.
     */
    public static final int FACING_FLAT = 8;
    public record Quad(int bone, Vector3f[] positions, Vector3f normal, float[] uv, int flatMask) {}
    static final int NO_GEOMETRY = -1;
    /** GPU indices are dense. A transform-only bone still belongs to the skeleton. */
    public final IdentityHashMap<GeoBone, Integer> bones = new IdentityHashMap<>();
    private int transformOnly;
    private Integer[] orderedSlots;

    /** A hidden subtree or a custom traversal can skip or reorder bones. Never guess its slot. */
    public Integer poseSlot(GeoBone bone, int ordinal) {
        if (orderedSlots != null && ordinal >= 0 && ordinal < orderedSlots.length && order.get(ordinal) == bone)
            return orderedSlots[ordinal];
        return bones.get(bone);
    }
    public int poseBones() { return order.size() - transformOnly; }
    /** Full traversal order, including parents and tracked locators used for re-render validation. */
    public final List<GeoBone> order = new ArrayList<>();
    public final List<Quad> quads = new ArrayList<>();
    public int buffer;
    public static StaticMesh bake(BakedGeoModel model) { return bake(model, OptimizerMixinPlugin.flatNormals); }
    public static StaticMesh bake(BakedGeoModel model, FlatNormals rule) {
        if (rule == null) throw new IllegalStateException("unrecognised GeckoLib flat-normal rule");
        var mesh = new StaticMesh();
        for (var bone : model.topLevelBones()) mesh.bakeBone(bone, rule);
        mesh.orderedSlots = new Integer[mesh.order.size()];
        for (int i = 0; i < mesh.order.size(); i++) mesh.orderedSlots[i] = mesh.bones.get(mesh.order.get(i));
        return mesh;
    }
    private void bakeBone(GeoBone bone, FlatNormals rule) {
        int index = poseBones();
        if (bone.getCubes().isEmpty()) {
            index = NO_GEOMETRY;
            transformOnly++;
        }
        order.add(bone);
        bones.put(bone, index);
        for (var cube : bone.getCubes()) {
            var stack = new PoseStack(); var rotation = cube.rotation();
            // Like the installed renderCube: 4.9.4+ only pivots rotated cubes.
            if (rule == FlatNormals.LEGACY || rotation.x != 0 || rotation.y != 0 || rotation.z != 0) {
                RenderUtil.translateToPivotPoint(stack, cube); RenderUtil.rotateMatrixAroundCube(stack, cube); RenderUtil.translateAwayFromPivotPoint(stack, cube);
            }
            int legacy = rule != FlatNormals.LEGACY ? 0 : (cube.size().y == 0 || cube.size().z == 0 ? 1 : 0)
                    | (cube.size().x == 0 || cube.size().z == 0 ? 2 : 0) | (cube.size().x == 0 || cube.size().y == 0 ? 4 : 0);
            for (var quad : cube.quads()) {
                if (quad == null) continue;
                // Same test as RenderUtil.isFlatQuad, written with vanilla calls so older GeckoLib can bake too.
                int flat = rule == FlatNormals.FACING ? (cube.size().get(quad.direction().getAxis()) == 0 ? FACING_FLAT : 0) : legacy;
                if (quad.vertices().length != 4) throw new IllegalArgumentException("non-quad Gecko geometry");
                var positions = new Vector3f[4]; var uv = new float[8];
                for (int i = 0; i < 4; i++) {
                    var v = quad.vertices()[i]; positions[i] = stack.last().pose().transformPosition(new Vector3f(v.position()));
                    uv[i * 2] = v.texU(); uv[i * 2 + 1] = v.texV();
                }
                quads.add(new Quad(index, positions, stack.last().normal().transform(new Vector3f(quad.normal())), uv, flat));
            }
        }
        for (var child : bone.getChildBones()) bakeBone(child, rule);
    }
    public ByteBuffer encoded() {
        var data = MemoryUtil.memAlloc(quads.size() * 128);
        for (var q : quads) {
            for (var p : q.positions) data.putFloat(p.x).putFloat(p.y).putFloat(p.z).putFloat(1);
            data.putFloat(q.normal.x).putFloat(q.normal.y).putFloat(q.normal.z).putFloat(0);
            for (float f : q.uv) data.putFloat(f);
            data.putInt(q.bone).putInt(q.flatMask).putInt(0).putInt(0);
        }
        return data.flip();
    }
    public void upload() {
        buffer = GL15.glGenBuffers(); var data = encoded(); int old = GL15.glGetInteger(org.lwjgl.opengl.GL43.GL_SHADER_STORAGE_BUFFER_BINDING);
        try { GL15.glBindBuffer(org.lwjgl.opengl.GL43.GL_SHADER_STORAGE_BUFFER, buffer); GL15.glBufferData(org.lwjgl.opengl.GL43.GL_SHADER_STORAGE_BUFFER, data, GL15.GL_STATIC_DRAW); }
        finally { GL15.glBindBuffer(org.lwjgl.opengl.GL43.GL_SHADER_STORAGE_BUFFER, old); MemoryUtil.memFree(data); }
    }
    public long bytes() { return quads.size() * 256L + bones.size() * 144L + (orderedSlots == null ? 0 : 24L + 8L * orderedSlots.length); }
    public void close() { if (buffer != 0) GL15.glDeleteBuffers(buffer); buffer = 0; }
}
