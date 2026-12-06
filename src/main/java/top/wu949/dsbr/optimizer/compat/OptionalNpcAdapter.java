package top.wu949.dsbr.optimizer.compat;

import org.objectweb.asm.ClassReader;

import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.function.Function;

/**
 * Optional discovery uses resources and names only; it never loads a Core class. Any Core version is accepted:
 * each NPC is enabled on its own when its renderer, entity and model classes are present and the renderer still
 * extends {@code NpcRenderer}, so a Core without a newer NPC keeps the older ones. Geometry that differs from
 * GeckoLib's default is still rejected per renderer at runtime (see {@link RendererAdmission}).
 */
public final class OptionalNpcAdapter {
    public static final String BASE = "com.zonlong.beloong.client.NpcRenderer";
    public static final String BASE_ENTITY = "com.zonlong.beloong.entity.NpcEntity";
    public static final String MO = "com.zonlong.beloong.client.MoRenderer";
    public static final String DIHUANG = "com.zonlong.beloong.client.DihuangLoongRenderer";
    public static final String WHITE_DRAGON = "com.zonlong.beloong.client.WhiteDragonRenderer";

    /** One Core NPC: the classes matched by name in the GPU and low-end paths. */
    public record Npc(String name, String renderer, String entity, String model) {
        List<String> classes() { return List.of(renderer, entity, model); }
    }
    public static final List<Npc> NPCS = List.of(
            new Npc("Mo", MO, "com.zonlong.beloong.entity.MoEntity", "com.zonlong.beloong.client.model.MoModel"),
            new Npc("DihuangLoong", DIHUANG, "com.zonlong.beloong.entity.DihuangLoongEntity", "com.zonlong.beloong.client.model.DihuangLoongModel"),
            new Npc("WhiteDragon", WHITE_DRAGON, "com.zonlong.beloong.entity.WhiteDragonEntity", "com.zonlong.beloong.client.model.WhiteDragonModel"));

    /** True when at least one NPC is enabled. */
    public static boolean compatible;
    public static String status = "absent";
    private static volatile List<Npc> enabled = List.of();

    public static void discover(String version, Function<String, InputStream> resources) {
        compatible = false;
        enabled = List.of();
        if (version == null) {
            status = "absent (DS remains enabled)";
            return;
        }
        try {
            for (var name : List.of(BASE, BASE_ENTITY)) {
                if (inspect(name, resources) == null) {
                    status = "Core " + version + ": missing " + name;
                    return;
                }
            }
            var found = new ArrayList<Npc>();
            var skipped = new ArrayList<String>();
            for (var npc : NPCS) {
                String problem = check(npc, resources);
                if (problem == null) found.add(npc);
                else skipped.add(npc.name() + " (" + problem + ")");
            }
            enabled = List.copyOf(found);
            compatible = !found.isEmpty();
            status = "Core " + version + " NPC: " + (found.isEmpty() ? "none" : String.join(", ", found.stream().map(Npc::name).toList()))
                    + (skipped.isEmpty() ? "" : "; skipped " + String.join(", ", skipped));
        } catch (Exception | LinkageError e) {
            compatible = false;
            enabled = List.of();
            status = "NPC resource inspection failed: " + e.getClass().getSimpleName();
        }
    }

    /** Null when the NPC can be enabled, otherwise why not. */
    private static String check(Npc npc, Function<String, InputStream> resources) throws java.io.IOException {
        for (var name : npc.classes()) {
            var reader = inspect(name, resources);
            if (reader == null) return "missing " + name.substring(name.lastIndexOf('.') + 1);
            if (name.equals(npc.renderer()) && !reader.getSuperName().equals(BASE.replace('.', '/')))
                return name.substring(name.lastIndexOf('.') + 1) + " no longer extends NpcRenderer";
        }
        return null;
    }

    private static ClassReader inspect(String name, Function<String, InputStream> resources) throws java.io.IOException {
        try (var in = resources.apply(name.replace('.', '/') + ".class")) {
            return in == null ? null : new ClassReader(in.readAllBytes());
        }
    }

    /** Names of the enabled NPCs, in declaration order. */
    public static Set<String> enabled() {
        var names = new java.util.LinkedHashSet<String>();
        for (var npc : enabled) names.add(npc.name());
        return names;
    }

    public static boolean renderer(Class<?> type) {
        if (!compatible || enabled.stream().noneMatch(npc -> npc.renderer().equals(type.getName()))) return false;
        for (var parent = type.getSuperclass(); parent != null; parent = parent.getSuperclass()) if (parent.getName().equals(BASE)) return true;
        return false;
    }

    /** True for an enabled NPC's own entity and model pair (low-end animation cadence). */
    public static boolean animated(String actor, String model) {
        if (!compatible) return false;
        for (var npc : enabled) if (npc.entity().equals(actor) && npc.model().equals(model)) return true;
        return false;
    }

    private OptionalNpcAdapter() {}
}
