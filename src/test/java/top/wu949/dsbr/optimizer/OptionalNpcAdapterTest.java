package top.wu949.dsbr.optimizer;

import org.junit.jupiter.api.Test;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.Opcodes;
import top.wu949.dsbr.optimizer.compat.OptionalNpcAdapter;
import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Function;
import java.util.function.Predicate;
import static org.junit.jupiter.api.Assertions.*;

class OptionalNpcAdapterTest {
    private static final String WHITE_ENTITY = "com.zonlong.beloong.entity.WhiteDragonEntity";
    private static final String WHITE_MODEL = "com.zonlong.beloong.client.model.WhiteDragonModel";

    private static String resource(String name) { return name.replace('.', '/') + ".class"; }
    private static byte[] type(String resource, String superName) {
        var writer = new ClassWriter(0);
        writer.visit(Opcodes.V21, Opcodes.ACC_PUBLIC, resource.substring(0, resource.length() - ".class".length()), null, superName, null);
        writer.visitEnd();
        return writer.toByteArray();
    }
    private static String parent(String resource) {
        boolean renderer = OptionalNpcAdapter.NPCS.stream().anyMatch(npc -> resource.equals(resource(npc.renderer())));
        return renderer ? OptionalNpcAdapter.BASE.replace('.', '/') : "java/lang/Object";
    }
    /** A Core jar without the classes {@code absent} accepts; every renderer extends NpcRenderer. */
    private static Function<String, InputStream> core(Predicate<String> absent) {
        return name -> absent.test(name) ? null : new ByteArrayInputStream(type(name, parent(name)));
    }
    @Test void absentCoreNeverAttemptsClassDiscovery() {
        var calls = new AtomicInteger();
        OptionalNpcAdapter.discover(null, name -> { calls.incrementAndGet(); throw new AssertionError(); });
        assertFalse(OptionalNpcAdapter.compatible); assertEquals(0, calls.get());
        assertFalse(OptionalNpcAdapter.animated(WHITE_ENTITY, WHITE_MODEL));
    }
    @Test void anyCoreVersionWithTheExpectedClassesEnablesEveryNpc() {
        for (var version : new String[]{"0.10.1", "1.1.1", "2.0.0-beta"}) {
            OptionalNpcAdapter.discover(version, core(name -> false));
            assertTrue(OptionalNpcAdapter.compatible, OptionalNpcAdapter.status);
            assertEquals(Set.of("Mo", "DihuangLoong", "WhiteDragon"), OptionalNpcAdapter.enabled(), OptionalNpcAdapter.status);
            assertTrue(OptionalNpcAdapter.animated(WHITE_ENTITY, WHITE_MODEL));
            assertTrue(OptionalNpcAdapter.animated("com.zonlong.beloong.entity.MoEntity", "com.zonlong.beloong.client.model.MoModel"));
            // Only an NPC's own entity/model pair is eligible.
            assertFalse(OptionalNpcAdapter.animated(WHITE_ENTITY, "com.zonlong.beloong.client.model.MoModel"));
        }
    }
    @Test void coreWithoutTheWhiteDragonKeepsMoAndDihuang() {
        OptionalNpcAdapter.discover("0.10.1", core(name -> name.contains("WhiteDragon")));
        assertTrue(OptionalNpcAdapter.compatible, OptionalNpcAdapter.status);
        assertEquals(Set.of("Mo", "DihuangLoong"), OptionalNpcAdapter.enabled());
        assertTrue(OptionalNpcAdapter.status.contains("skipped WhiteDragon (missing WhiteDragonRenderer)"), OptionalNpcAdapter.status);
        assertFalse(OptionalNpcAdapter.animated(WHITE_ENTITY, WHITE_MODEL));
    }
    @Test void changedHierarchyDisablesOnlyThatNpc() {
        OptionalNpcAdapter.discover("1.2.0", name -> new ByteArrayInputStream(type(name,
                name.equals(resource(OptionalNpcAdapter.WHITE_DRAGON)) ? "java/lang/Object" : parent(name))));
        assertEquals(Set.of("Mo", "DihuangLoong"), OptionalNpcAdapter.enabled());
        assertTrue(OptionalNpcAdapter.status.contains("WhiteDragonRenderer no longer extends NpcRenderer"), OptionalNpcAdapter.status);
        // A missing model class disables only its NPC as well.
        OptionalNpcAdapter.discover("1.2.0", core(name -> name.equals(resource("com.zonlong.beloong.client.model.MoModel"))));
        assertEquals(Set.of("DihuangLoong", "WhiteDragon"), OptionalNpcAdapter.enabled());
    }
    @Test void missingBaseClassesOrUnreadableBytesDisableTheWholeAdapter() {
        OptionalNpcAdapter.discover("0.10.1", name -> null);
        assertFalse(OptionalNpcAdapter.compatible); assertTrue(OptionalNpcAdapter.status.contains("missing"));
        for (var base : List.of(OptionalNpcAdapter.BASE, OptionalNpcAdapter.BASE_ENTITY)) {
            OptionalNpcAdapter.discover("1.1.1", core(name -> name.equals(resource(base))));
            assertFalse(OptionalNpcAdapter.compatible); assertTrue(OptionalNpcAdapter.enabled().isEmpty());
            assertTrue(OptionalNpcAdapter.status.contains("missing " + base), OptionalNpcAdapter.status);
        }
        OptionalNpcAdapter.discover("0.12.0", name -> new ByteArrayInputStream(type(name, "java/lang/Object")));
        assertFalse(OptionalNpcAdapter.compatible); assertTrue(OptionalNpcAdapter.status.contains("NpcRenderer"), OptionalNpcAdapter.status);
        OptionalNpcAdapter.discover("0.12.0", name -> new ByteArrayInputStream(new byte[]{1, 2, 3}));
        assertFalse(OptionalNpcAdapter.compatible); assertTrue(OptionalNpcAdapter.status.contains("inspection failed"));
        assertTrue(OptionalNpcAdapter.enabled().isEmpty());
    }
}
