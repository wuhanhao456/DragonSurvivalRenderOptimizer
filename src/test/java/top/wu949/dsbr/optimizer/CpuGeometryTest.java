package top.wu949.dsbr.optimizer;

import java.lang.reflect.*;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.joml.*;
import com.mojang.blaze3d.vertex.*;
import net.minecraft.core.Direction;
import net.minecraft.world.phys.Vec3;
import software.bernie.geckolib.cache.object.*;
import software.bernie.geckolib.renderer.GeoRenderer;
import software.bernie.geckolib.util.RenderUtil;
import top.wu949.dsbr.optimizer.compat.Contracts.FlatNormals;
import top.wu949.dsbr.optimizer.compat.IrisBridge;
import top.wu949.dsbr.optimizer.gpu.*;
import static org.junit.jupiter.api.Assertions.*;

class CpuGeometryTest {
    /** GeckoLib 4.9.4+'s isFacingCamera reads RenderSystem's vertex sorting, which asserts the render thread. */
    @org.junit.jupiter.api.BeforeAll static void renderThread() {
        if (!com.mojang.blaze3d.systems.RenderSystem.isOnRenderThread()) com.mojang.blaze3d.systems.RenderSystem.initRenderThread();
    }
    private static GeoRenderer<?> renderer(boolean scratch) {
        return (GeoRenderer<?>)Proxy.newProxyInstance(CpuGeometryTest.class.getClassLoader(),new Class[]{GeoRenderer.class},(proxy,method,args)->{
            if (scratch && method.getName().equals("createVerticesOfQuad")) {
                CpuGeometry.quad((GeoQuad)args[0],(Matrix4f)args[1],(Vector3f)args[2],(VertexConsumer)args[3],(int)args[4],(int)args[5],(int)args[6]); return null;
            }
            if(method.isDefault())return InvocationHandler.invokeDefault(proxy,method,args);
            throw new AssertionError("Unexpected renderer call: "+method);
        });
    }
    private static VertexConsumer recorder(List<List<Object>> rows) {
        return (VertexConsumer)Proxy.newProxyInstance(CpuGeometryTest.class.getClassLoader(),new Class[]{VertexConsumer.class},(proxy,method,args)->{
            if(method.getName().equals("addVertex") && args.length==11){rows.add(List.of(args.clone()));return null;}
            throw new AssertionError("Consumer calls changed: "+method);
        });
    }
    private static GeoVertex[] vertices() {
        return new GeoVertex[]{new GeoVertex(new Vector3f(-1,2,3),0,.2f),new GeoVertex(new Vector3f(4,-5,6),.2f,.3f),new GeoVertex(new Vector3f(2,8,-9),.9f,.4f),new GeoVertex(new Vector3f(5,3,7),1,1)};
    }
    private static PoseStack stack(float x, float y, float z) {
        var stack=new PoseStack();stack.translate(x,y,z);stack.mulPose(new Quaternionf().rotationXYZ(.5f,.3f,-.2f));stack.scale(-.75f,2,.5f);return stack;
    }
    /** The build classpath carries GeckoLib 4.9.6: CpuGeometry's FACING rule must reproduce its renderCube exactly. */
    @Test void facingRuleMatchesInstalledGeckoLibBitForBit() {
        int flatFlipped=0, flatKept=0;
        for(var direction:List.of(Direction.DOWN,Direction.EAST,Direction.SOUTH))
            for(var normal:List.of(new Vector3f(-1,0,0),new Vector3f(0,-1,0),new Vector3f(0,0,-1),new Vector3f(0,0,1)))
                for(var size:List.of(new Vec3(1,2,3),new Vec3(0,2,3),new Vec3(1,0,3),new Vec3(1,2,0),Vec3.ZERO))
                    for(var rotation:List.of(new Vec3(.3,-.5,.9),Vec3.ZERO,new Vec3(0,0,.4)))
                        // The camera sits at the origin: opposite translations put the quad in front of and behind its normal.
                        for(var at:List.of(new Vector3f(4,-3,8),new Vector3f(-40,30,-80))) {
                            var cube=new GeoCube(new GeoQuad[]{new GeoQuad(vertices(),normal,direction),null},new Vec3(3,4,5),rotation,size,0,false);
                            var a=stack(at.x,at.y,at.z);var b=stack(at.x,at.y,at.z);
                            var expected=new ArrayList<List<Object>>();var actual=new ArrayList<List<Object>>();
                            renderer(false).renderCube(a,cube,recorder(expected),0xf000f0,0x12345678,0x80112233);
                            CpuGeometry.cube(FlatNormals.FACING,renderer(true),b,cube,recorder(actual),0xf000f0,0x12345678,0x80112233);
                            assertEquals(expected,actual,direction+" "+normal+" "+size+" "+rotation+" "+at);
                            assertEquals(a.last().pose(),b.last().pose());assertEquals(a.last().normal(),b.last().normal());
                            if(RenderUtil.isFlatQuad(cube,cube.quads()[0])) {
                                var transformed=b.last().normal().transform(new Vector3f(normal));var row=expected.getFirst();
                                var emitted=new Vector3f((float)row.get(8),(float)row.get(9),(float)row.get(10));
                                if(!emitted.equals(transformed)&&emitted.equals(new Vector3f(transformed).negate())) flatFlipped++; else flatKept++;
                            }
                        }
        assertTrue(flatFlipped>0&&flatKept>0,"both facing outcomes exercised: flipped="+flatFlipped+" kept="+flatKept);
        CpuVertexScratch.INSTANCE.clear();
    }
    /** GeckoLib up to 4.9.3: pivot every cube, then RenderUtil.fixInvertedFlatCube (the installed helper) on each normal. */
    @Test void legacyRuleKeepsTheOriginalCallSequence() {
        for(var size:List.of(new Vec3(1,2,3),new Vec3(0,2,3),Vec3.ZERO)) {
            var cube=new GeoCube(new GeoQuad[]{new GeoQuad(vertices(),new Vector3f(-1,0,0),Direction.WEST),null},new Vec3(3,4,5),Vec3.ZERO,size,0,false);
            var a=stack(4,-3,8);var b=stack(4,-3,8);
            var expected=new ArrayList<List<Object>>();var actual=new ArrayList<List<Object>>();
            RenderUtil.translateToPivotPoint(a,cube);RenderUtil.rotateMatrixAroundCube(a,cube);RenderUtil.translateAwayFromPivotPoint(a,cube);
            var n=a.last().normal().transform(new Vector3f(-1,0,0));RenderUtil.fixInvertedFlatCube(cube,n);
            renderer(false).createVerticesOfQuad(cube.quads()[0],new Matrix4f(a.last().pose()),n,recorder(expected),0xf000f0,0x12345678,0x80112233);
            CpuGeometry.cube(FlatNormals.LEGACY,renderer(true),b,cube,recorder(actual),0xf000f0,0x12345678,0x80112233);
            assertEquals(expected,actual);assertEquals(a.last().pose(),b.last().pose());
        }
        CpuVertexScratch.INSTANCE.clear();
    }
    @Test void meshBakesTheDetectedFlatNormalRule() {
        var bone=new GeoBone(null,"wing",false,0d,false,false);
        // Flat in y: UP lies in the zero-thickness axis, NORTH does not.
        bone.getCubes().add(new GeoCube(new GeoQuad[]{new GeoQuad(vertices(),new Vector3f(0,1,0),Direction.UP),new GeoQuad(vertices(),new Vector3f(0,0,-1),Direction.NORTH),null},
                new Vec3(3,4,5),Vec3.ZERO,new Vec3(1,0,3),0,false));
        var model=new BakedGeoModel(List.of(bone),null);
        var facing=StaticMesh.bake(model,FlatNormals.FACING);
        assertEquals(List.of(StaticMesh.FACING_FLAT,0),facing.quads.stream().map(StaticMesh.Quad::flatMask).toList());
        // Unrotated cubes are not pivoted, exactly as the installed renderCube.
        for(int i=0;i<4;i++) assertEquals(vertices()[i].position(),facing.quads.getFirst().positions()[i]);
        var legacy=StaticMesh.bake(model,FlatNormals.LEGACY);
        assertEquals(List.of(5,5),legacy.quads.stream().map(StaticMesh.Quad::flatMask).toList());
        assertThrows(IllegalStateException.class,()->StaticMesh.bake(model,null));
    }
    @Test void compactPosesKeepAllParentsAndLocatorsInTheReuseCheck() {
        var root = new GeoBone(null, "parent", false, 0d, false, false);
        var body = new GeoBone(root, "body", false, 0d, false, false);
        var locator = new GeoBone(body, "BreathSource", false, 0d, false, false);
        var wing = new GeoBone(root, "wing", false, 0d, false, false);
        root.getChildBones().addAll(List.of(body, wing));
        body.getChildBones().add(locator);
        for (var b : List.of(body, wing))
            b.getCubes().add(new GeoCube(new GeoQuad[]{new GeoQuad(vertices(), new Vector3f(0,1,0), Direction.UP)},
                    Vec3.ZERO, Vec3.ZERO, new Vec3(1,2,3), 0, false));
        var model = new BakedGeoModel(List.of(root), null);
        var mesh = StaticMesh.bake(model, FlatNormals.FACING);
        assertEquals(List.of(root, body, locator, wing), mesh.order);
        assertEquals(2, mesh.poseBones());
        for (int i = 0; i < mesh.order.size(); i++) {
            var bone = mesh.order.get(i);
            assertEquals(mesh.bones.get(bone), mesh.poseSlot(bone, i));
            assertEquals(mesh.bones.get(bone), mesh.poseSlot(bone, i + 1));
        }
        assertEquals(1, mesh.poseSlot(wing, 1)); // Hidden body subtree.
        assertNull(mesh.poseSlot(new GeoBone(null, "wing", false, 0d, false, false), 3));
        assertEquals(List.of(0, 1), mesh.quads.stream().map(StaticMesh.Quad::bone).toList());
        var pool = new PosePool();
        var pose = pool.acquire(mesh.poseBones());
        var top = new PoseStack().last();
        var actor = new Object();
        try (var reuse = new RerenderPoses(pool)) {
            pose.bone(mesh.bones.get(wing), top, 1, 2, 3);
            reuse.touch(model, actor);
            var template = reuse.prepare(model, actor, mesh, top.pose(), top.normal());
            assertTrue(reuse.commit(template, this, pose));
            assertSame(pose, reuse.find(this, actor, model, mesh, top.pose(), top.normal()).pose());
            root.setRotY(.25f);
            assertEquals(RerenderPoses.Miss.BONES, reuse.find(this, actor, model, mesh, top.pose(), top.normal()).miss());
            root.setRotY(0);
            locator.setHidden(true);
            assertEquals(RerenderPoses.Miss.BONES, reuse.find(this, actor, model, mesh, top.pose(), top.normal()).miss());
        } finally {
            pool.release(pose);
            pool.clear();
        }
    }

    /** The Java oracle of the compute shader negates a flat quad's normal only when it faces away from the camera. */
    @Test void encoderAppliesTheFacingRulePerProjection() {
        var mesh=new StaticMesh();var bone=new GeoBone(null,"wing",false,0d,false,false);mesh.bones.put(bone,0);mesh.order.add(bone);
        var front=new Vector3f[]{new Vector3f(-1,-1,-5),new Vector3f(1,-1,-5),new Vector3f(1,1,-5),new Vector3f(-1,1,-5)};
        var behind=new Vector3f[]{new Vector3f(-1,-1,5),new Vector3f(1,-1,5),new Vector3f(1,1,5),new Vector3f(-1,1,5)};
        float[] uv={0,0,1,0,1,1,0,1};
        mesh.quads.add(new StaticMesh.Quad(0,front,new Vector3f(0,0,1),uv,StaticMesh.FACING_FLAT));   // normal points at the camera
        mesh.quads.add(new StaticMesh.Quad(0,behind,new Vector3f(0,0,1),uv,StaticMesh.FACING_FLAT));  // normal points away
        mesh.quads.add(new StaticMesh.Quad(0,behind,new Vector3f(0,0,1),uv,0));                       // not flat: untouched
        try(var pose=new PoseSnapshot(1)) {
            pose.bone(0,new PoseStack().last(),0xffffffff,0xf000f0,0);
            var attributes=new IrisBridge.Attributes(DefaultVertexFormat.NEW_ENTITY,0,0,0,false,false);
            int stride=DefaultVertexFormat.NEW_ENTITY.getVertexSize();
            var perspective=CpuVertexEncoder.encode(mesh,pose,attributes,null,false);
            var orthographic=CpuVertexEncoder.encode(mesh,pose,attributes,null,true);
            try {
                assertEquals(127,perspective.get(34));assertEquals(-127,perspective.get(4*stride+34));assertEquals(127,perspective.get(8*stride+34));
                // Orthographic (GUI) sorting faces +z regardless of position.
                for(int q=0;q<3;q++) assertEquals(127,orthographic.get(q*4*stride+34));
            } finally { org.lwjgl.system.MemoryUtil.memFree(perspective);org.lwjgl.system.MemoryUtil.memFree(orthographic); }
        }
    }
}
