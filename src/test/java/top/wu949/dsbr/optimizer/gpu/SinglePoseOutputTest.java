package top.wu949.dsbr.optimizer.gpu;

import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.PoseStack;
import org.junit.jupiter.api.Test;
import top.wu949.dsbr.optimizer.compat.IrisBridge;

import static org.junit.jupiter.api.Assertions.*;

class SinglePoseOutputTest {
    private final StaticMesh mesh = new StaticMesh();
    private final SinglePoseOutput output = new SinglePoseOutput();
    private final IrisBridge.Attributes attrs = new IrisBridge.Attributes(DefaultVertexFormat.NEW_ENTITY, 1, 2, 3, false, false);
    private final PoseMaterial layer = new PoseMaterial(1, 2, 3);

    @Test void matchingMaterialCanBeDrawnInEitherOrderAndHiddenBonesAreIgnored() {
        try (var pose = new PoseSnapshot(3)) {
            pose.bone(1, new PoseStack().last(), 1, 2, 3);
            output.remember(mesh, pose, null, attrs, false);
            assertTrue(output.matches(mesh, pose, layer, attrs, false));
            for (var different : new PoseMaterial[]{new PoseMaterial(0, 2, 3), new PoseMaterial(1, 0, 3), new PoseMaterial(1, 2, 0)})
                assertFalse(output.matches(mesh, pose, different, attrs, false));
            output.remember(mesh, pose, layer, attrs, false);
            assertTrue(output.matches(mesh, pose, null, attrs, false));
            assertTrue(output.matches(mesh, pose, new PoseMaterial(1, 2, 3), attrs, false));
            assertFalse(output.matches(mesh, pose, new PoseMaterial(1, 3, 2), attrs, false));
        }
    }

    @Test void aSingleDifferentVisibleBonePreventsReuse() {
        try (var pose = new PoseSnapshot(3)) {
            pose.bone(0, new PoseStack().last(), 1, 2, 3);
            pose.bone(2, new PoseStack().last(), 1, 2, 4);
            output.remember(mesh, pose, null, attrs, false);
            assertFalse(output.matches(mesh, pose, layer, attrs, false));
        }
    }

    @Test void differentMeshPoseProjectionOrIrisInputsAlwaysRecompute() {
        try (var pose = new PoseSnapshot(1); var second = new PoseSnapshot(1)) {
            output.remember(mesh, pose, layer, attrs, false);
            assertFalse(output.matches(new StaticMesh(), pose, layer, attrs, false));
            assertFalse(output.matches(mesh, second, layer, attrs, false));
            assertFalse(output.matches(mesh, pose, layer, attrs, true));
            var format = attrs.format();
            for (var changed : new IrisBridge.Attributes[]{
                    new IrisBridge.Attributes(format, 9, 2, 3, false, false),
                    new IrisBridge.Attributes(format, 1, 9, 3, false, false),
                    new IrisBridge.Attributes(format, 1, 2, 9, false, false),
                    new IrisBridge.Attributes(format, 1, 2, 3, true, false),
                    new IrisBridge.Attributes(format, 1, 2, 3, false, true),
                    new IrisBridge.Attributes(DefaultVertexFormat.BLOCK, 1, 2, 3, false, false)})
                assertFalse(output.matches(mesh, pose, layer, changed, false));
            output.clear();
            assertFalse(output.matches(mesh, pose, layer, attrs, false));
        }
    }

    @Test void recycledPoseCannotReuseOldVerticesEvenWhenOrderAndMaterialMatch() {
        var pool = new PosePool();
        var first = pool.acquire(1);
        output.remember(mesh, first, layer, attrs, false);
        pool.release(first);
        var second = pool.acquire(1);
        try {
            assertSame(first, second);
            assertFalse(output.matches(mesh, second, layer, attrs, false));
        } finally {
            pool.release(second);
            pool.clear();
        }
    }
}
