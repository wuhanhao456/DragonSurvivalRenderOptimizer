package top.wu949.dsbr.optimizer;

import com.mojang.blaze3d.vertex.PoseStack;
import org.joml.Matrix4f;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import software.bernie.geckolib.cache.object.GeoBone;
import top.wu949.dsbr.optimizer.gpu.*;
import java.util.ArrayList;
import static org.junit.jupiter.api.Assertions.*;

class RerenderPosesTest {
    private final Object renderer = new Object(), dragon = new Object(), other = new Object(), model = new Object();

    private final PosePool poses = new PosePool();
    private final ArrayList<PoseSnapshot> captured = new ArrayList<>();

    @AfterEach void closePoses() {
        captured.forEach(poses::release);
        poses.clear();
    }

    private static StaticMesh mesh() {
        var mesh = new StaticMesh(); var body = new GeoBone(null, "body", false, 0d, false, false); var wing = new GeoBone(body, "wing", false, 0d, false, false);
        for (var bone : new GeoBone[]{body, wing}) { mesh.bones.put(bone, mesh.order.size()); mesh.order.add(bone); }
        return mesh;
    }
    private PoseSnapshot capture(PoseStack root) {
        var pose = poses.acquire(2); captured.add(pose); root.pushPose(); root.translate(1, 2, 3);
        pose.bone(0, root.last(), 0xffffffff, 0xf000f0, 0); root.popPose();
        return pose;
    }
    /** One base pass as GpuDispatcher drives it: touch, prepare before the traversal, commit after it. */
    private boolean base(RerenderPoses cache, Object animatable, StaticMesh mesh, PoseStack root, PoseSnapshot pose) {
        cache.touch(model, animatable);
        var t = cache.prepare(model, animatable, mesh, root.last().pose(), root.last().normal());
        return cache.commit(t, renderer, pose);
    }
    private RerenderPoses.Template prepare(RerenderPoses cache, StaticMesh mesh, PoseStack root) {
        return cache.prepare(model, dragon, mesh, root.last().pose(), root.last().normal());
    }
    private RerenderPoses.Match rerender(RerenderPoses cache, StaticMesh mesh, PoseStack root) {
        cache.touch(model, dragon);
        return cache.find(renderer, dragon, model, mesh, root.last().pose(), root.last().normal());
    }

    @Test void identicalRerenderBorrowsTheOriginalImmutablePose() {
        var mesh = mesh(); var root = new PoseStack(); root.translate(4, 5, 6);
        try (var cache = new RerenderPoses(poses)) {
            var pose = capture(root);
            assertTrue(base(cache, dragon, mesh, root, pose));
            var match = rerender(cache, mesh, root);
            assertSame(pose, match.pose());
            assertNull(match.miss());
            assertTrue(match.pose().visible[0]);
            assertFalse(match.pose().visible[1]);
            assertEquals(0xffffffff, pose.colours[0]);
        }
    }

    @Test void anyChangedInputTraversesAgain() {
        var mesh = mesh(); var root = new PoseStack();
        try (var cache = new RerenderPoses(poses)) {
            var pose = capture(root);
            assertTrue(base(cache, dragon, mesh, root, pose));
            assertEquals(RerenderPoses.Miss.NO_TEMPLATE, cache.find(renderer, new Object(), model, mesh, root.last().pose(), root.last().normal()).miss());
            assertEquals(RerenderPoses.Miss.RENDERER, cache.find(new Object(), dragon, model, mesh, root.last().pose(), root.last().normal()).miss());
            assertEquals(RerenderPoses.Miss.RENDERER, cache.find(renderer, dragon, new Object(), mesh, root.last().pose(), root.last().normal()).miss());
            var moved = new Matrix4f(root.last().pose()).translate(0, 0, 1e-6f);
            assertEquals(RerenderPoses.Miss.ROOT, cache.find(renderer, dragon, model, mesh, moved, root.last().normal()).miss());
            mesh.order.get(1).setRotX(0.1f);
            assertEquals(RerenderPoses.Miss.BONES, rerender(cache, mesh, root).miss());
            mesh.order.get(1).setRotX(0); mesh.order.get(1).setHidden(true);
            assertEquals(RerenderPoses.Miss.BONES, rerender(cache, mesh, root).miss());
            mesh.order.get(1).setHidden(false); mesh.order.get(0).setChildrenHidden(true);
            assertEquals(RerenderPoses.Miss.BONES, rerender(cache, mesh, root).miss());
            mesh.order.get(0).setChildrenHidden(false);
            assertNull(rerender(cache, mesh, root).miss());
        }
    }

    @Test void anotherDragonRenderingTheSharedModelDropsTheTemplate() {
        var mesh = mesh(); var root = new PoseStack();
        try (var cache = new RerenderPoses(poses)) {
            var pose = capture(root);
            // A -> B -> A: B's render may rewrite the shared bones' tracked matrices, so A must traverse again.
            assertTrue(base(cache, dragon, mesh, root, pose));
            cache.touch(model, other);
            assertEquals(RerenderPoses.Miss.NO_TEMPLATE, rerender(cache, mesh, root).miss());
            // A different model does not affect the template.
            assertTrue(base(cache, dragon, mesh, root, pose));
            cache.touch(new Object(), other);
            assertNull(rerender(cache, mesh, root).miss());

            // The previous owner of a model can have a template for a different model.
            var otherModel = new Object();
            cache.touch(otherModel, dragon);
            var otherTemplate = cache.prepare(otherModel, dragon, mesh, root.last().pose(), root.last().normal());
            assertTrue(cache.commit(otherTemplate, renderer, pose));
            cache.touch(model, other);
            assertNull(cache.find(renderer, dragon, otherModel, mesh, root.last().pose(), root.last().normal()).miss());
        }
    }

    @Test void nestedRenderOrBoneChangeDuringTheBasePassIsNotRecorded() {
        var mesh = mesh(); var root = new PoseStack();
        try (var cache = new RerenderPoses(poses)) {
            var pose = capture(root);
            cache.touch(model, dragon);
            var nested = prepare(cache, mesh, root);
            cache.touch(model, other); cache.touch(model, dragon);   // a per-bone layer rendered another dragon
            assertFalse(cache.commit(nested, renderer, pose));
            var changed = prepare(cache, mesh, root);
            mesh.order.get(0).setPosY(3);                                // bones moved after the traversal read them
            assertFalse(cache.commit(changed, renderer, pose));
            assertEquals(0, cache.size());
            assertEquals(RerenderPoses.Miss.NO_TEMPLATE, rerender(cache, mesh, root).miss());
        }
    }

    @Test void templatesLastOneWorldRenderAndAreBudgeted() {
        var mesh = mesh(); var root = new PoseStack();
        try (var cache = new RerenderPoses(poses)) {
            var pose = capture(root);
            assertTrue(base(cache, dragon, mesh, root, pose));
            assertEquals(1, cache.size()); long bytes = cache.bytes(); assertEquals(RerenderPoses.estimate(2), bytes);
            cache.clear();
            assertEquals(0, cache.size()); assertEquals(bytes, cache.bytes(), "idle template stays allocated and counted");
            assertEquals(RerenderPoses.Miss.NO_TEMPLATE, rerender(cache, mesh, root).miss());
            assertTrue(base(cache, dragon, mesh, root, pose));
            assertEquals(bytes, cache.bytes(), "idle template reused");
            var abandoned = prepare(cache, mesh, root); cache.discard(abandoned);
            assertEquals(1, cache.size());
            cache.close(); assertEquals(0, cache.bytes());
            assertFalse(cache.commit(abandoned, renderer, pose), "closed templates are never committed");
        }
    }

    @Test void mixedModelSizesReuseTheirOwnStorageAcrossRenderOrderChanges() {
        var small = mesh(); var large = mesh(); var root = new PoseStack();
        large.order.add(new GeoBone(null, "tail", false, 0d, false, false));
        try (var cache = new RerenderPoses(poses)) {
            var smallTemplate = prepare(cache, small, root);
            var largeTemplate = prepare(cache, large, root);
            cache.discard(smallTemplate);
            cache.discard(largeTemplate);
            long retained = cache.bytes();
            assertSame(largeTemplate, prepare(cache, large, root));
            assertSame(smallTemplate, prepare(cache, small, root));
            assertEquals(retained, cache.bytes());
        }
    }

    @Test void baseRootIsCopiedBeforeTraversal() {
        var mesh = mesh(); var root = new PoseStack();
        try (var cache = new RerenderPoses(poses)) {
            var pose = capture(root);
            cache.touch(model, dragon);
            var template = prepare(cache, mesh, root);
            root.translate(1, 2, 3);
            assertTrue(cache.commit(template, renderer, pose));
            assertEquals(RerenderPoses.Miss.ROOT, rerender(cache, mesh, root).miss());
            assertNull(rerender(cache, mesh, new PoseStack()).miss());
        }
    }

    @Test void differentlySizedModelsShareTheirOwnPosesAcrossInterleavedPasses() {
        var models = new ArrayList<Object>();
        var actors = new ArrayList<Object>();
        var meshes = new ArrayList<StaticMesh>();
        var roots = new ArrayList<PoseStack>();
        try (var cache = new RerenderPoses(poses)) {
            for (int i = 0; i < 12; i++) {
                var mesh = mesh();
                for (int bone = 0; bone < i; bone++) mesh.order.add(new GeoBone(null, "tail" + bone, false, 0d, false, false));
                var root = new PoseStack(); root.translate(i * 5.0, 1, -3);
                var snapshot = poses.acquire(mesh.order.size());
                captured.add(snapshot);
                snapshot.bone(0, root.last(), 1, 2, 3);
                var modelId = new Object(); var actor = new Object();
                models.add(modelId); actors.add(actor); meshes.add(mesh); roots.add(root);
                cache.touch(modelId, actor);
                var template = cache.prepare(modelId, actor, mesh, root.last().pose(), root.last().normal());
                assertTrue(cache.commit(template, renderer, snapshot));
            }
            for (int i = 11; i >= 0; i--) {
                var root = roots.get(i).last();
                var first = cache.find(renderer, actors.get(i), models.get(i), meshes.get(i), root.pose(), root.normal());
                assertSame(captured.get(i), first.pose());
                var second = cache.find(renderer, actors.get(i), models.get(i), meshes.get(i), root.pose(), root.normal());
                assertSame(first.pose(), second.pose());
            }
        }
    }
}
