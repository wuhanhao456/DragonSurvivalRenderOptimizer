package top.wu949.dsbr.optimizer;

import top.wu949.dsbr.optimizer.compat.IrisBridge;
import top.wu949.dsbr.optimizer.gpu.*;
import top.wu949.dsbr.optimizer.texture.GpuComposedTexture;
import com.mojang.blaze3d.pipeline.TextureTarget;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.*;
import org.joml.Quaternionf;
import org.joml.Vector3f;
import org.lwjgl.glfw.GLFW;
import org.lwjgl.opengl.*;
import org.lwjgl.system.MemoryUtil;
import java.nio.ByteBuffer;
import java.nio.file.*;
import java.util.*;

/** Hidden real GL context. Verifies binary shader output and GPU texture copies on this driver. */
public final class GlIntegrationCheck {
    public static void main(String[] args) throws Exception {
        if (!GLFW.glfwInit()) throw new IllegalStateException("GLFW initialization failed");
        GLFW.glfwWindowHint(GLFW.GLFW_VISIBLE, GLFW.GLFW_FALSE);
        GLFW.glfwWindowHint(GLFW.GLFW_CONTEXT_VERSION_MAJOR, 4); GLFW.glfwWindowHint(GLFW.GLFW_CONTEXT_VERSION_MINOR, 3);
        GLFW.glfwWindowHint(GLFW.GLFW_OPENGL_PROFILE, GLFW.GLFW_OPENGL_CORE_PROFILE);
        long window = GLFW.glfwCreateWindow(64, 64, "BeLoong GL validation", 0, 0);
        if (window == 0) throw new IllegalStateException("No OpenGL 4.3 context");
        GLFW.glfwMakeContextCurrent(window); GL.createCapabilities(); RenderSystem.initRenderThread();
        var results = new LinkedHashMap<String, Object>();
        results.put("vendor", GL11.glGetString(GL11.GL_VENDOR)); results.put("renderer", GL11.glGetString(GL11.GL_RENDERER)); results.put("version", GL11.glGetString(GL11.GL_VERSION));
        try {
            textureCheck(); results.put("gpuTextureCopyAndLazyReadback", "pass");
            deletedTextureCheck(); results.put("deletedTextureRemovedFromShaderSamplers", "pass");
            reloadSamplerCheck(); results.put("reloadDeletedSamplersClearedWithoutChangingLiveTextures", "pass");
            shaderCheck(); results.put("computeVanillaAndIris54ByteOutput", "pass"); results.put("threeIndependentAnimatedInstances", "pass"); results.put("rerenderPoseReuseMatchesFreshCapture", "pass");
            poseCapacityCheck(); results.put("poseGrowthAtFrameBoundary", "pass");
            compactCheck(); results.put("compactPosesAndIdenticalLayerMatchFullOutput", "pass");
            facingCheck(); results.put("geckolib494FlatQuadsFaceCameraPerspectiveAndOrthographic", "pass");
            bindingCheck(); results.put("batchBindingsRestoredAfterException", "pass");
            int error = GL11.glGetError(); if (error != GL11.GL_NO_ERROR) throw new AssertionError("GL error " + error);
            results.put("glError", error);
        } finally { GLFW.glfwDestroyWindow(window); GLFW.glfwTerminate(); }
        var directory = Path.of(System.getProperty("dsbr.glResults", "validation/alpha5")); Files.createDirectories(directory);
        Files.writeString(directory.resolve("gl-results.json"), new com.google.gson.GsonBuilder().setPrettyPrinting().create().toJson(results));
        System.out.println(results);
    }
    private static void textureCheck() {
        var target = new TextureTarget(32, 16, false, false); var texture = new GpuComposedTexture();
        try {
            target.setClearColor(.25f, .5f, .75f, .125f); target.clear(false);
            int oldRead = GL11.glGetInteger(GL30.GL_READ_FRAMEBUFFER_BINDING);
            long reads = ((Map<?, ?>)top.wu949.dsbr.optimizer.diagnostics.Diagnostics.INSTANCE.snapshot().get("totals")).size();
            texture.copy(target);
            if (GL11.glGetInteger(GL30.GL_READ_FRAMEBUFFER_BINDING) != oldRead) throw new AssertionError("read framebuffer not restored");
            var counters = (Map<?, ?>)top.wu949.dsbr.optimizer.diagnostics.Diagnostics.INSTANCE.snapshot().get("totals");
            if (counters.containsKey("READBACK")) throw new AssertionError("normal copy read back pixels");
            var pixels = texture.getPixels(); int rgba = pixels.getPixelRGBA(0, 0);
            if (Math.abs((rgba & 255) - 64) > 1 || Math.abs((rgba >>> 8 & 255) - 128) > 1 || Math.abs((rgba >>> 16 & 255) - 191) > 1 || Math.abs((rgba >>> 24 & 255) - 32) > 1)
                throw new AssertionError("GPU copy channel/orientation mismatch: " + Integer.toHexString(rgba));
            if (pixels != texture.getPixels()) throw new AssertionError("lazy image not reused");
            target.setClearColor(1, 0, 0, 1); target.clear(false); texture.copy(target);
            if (texture.getPixels().getPixelRGBA(0, 0) != 0xff0000ff) throw new AssertionError("readback was not invalidated");
            try (var image = new com.mojang.blaze3d.platform.NativeImage(4, 4, false)) {
                image.fillRect(0, 0, 4, 4, 0xff00ff00); texture.setPixels(image); texture.upload();
            }
            if (texture.getPixels().getPixelRGBA(0, 0) != 0xff00ff00) throw new AssertionError("explicit upload retained a disposed DS input image");
        } finally { texture.close(); texture.close(); target.destroyBuffers(); }
    }
    private static void bindingCheck() {
        int vao = GL30.glGenVertexArrays(), changedVao = GL30.glGenVertexArrays();
        int original = GL15.glGenBuffers(), changed = GL15.glGenBuffers();
        int alignment = GL11.glGetInteger(GL43.GL_SHADER_STORAGE_BUFFER_OFFSET_ALIGNMENT);
        try {
            GL30.glBindVertexArray(vao); GL15.glBindBuffer(GL15.GL_ARRAY_BUFFER, original);
            GL15.glBufferData(GL15.GL_ARRAY_BUFFER, alignment * 4L, GL15.GL_STATIC_DRAW);
            for (int i = 0; i < 4; i++) GL30.glBindBufferRange(GL43.GL_SHADER_STORAGE_BUFFER, i, original, alignment, alignment);
            GL15.glBindBuffer(GL43.GL_SHADER_STORAGE_BUFFER, original);
            try (var restore = new GlBindings()) {
                for (int command = 0; command < 4; command++) {
                    GL30.glBindVertexArray(changedVao); GL15.glBindBuffer(GL15.GL_ARRAY_BUFFER, changed);
                    GL30.glBindBufferBase(GL43.GL_SHADER_STORAGE_BUFFER, command, changed);
                }
                throw new IllegalArgumentException("simulated failed command");
            } catch (IllegalArgumentException expected) { }
            if (GL11.glGetInteger(GL30.GL_VERTEX_ARRAY_BINDING) != vao || GL11.glGetInteger(GL15.GL_ARRAY_BUFFER_BINDING) != original
                || GL11.glGetInteger(GL43.GL_SHADER_STORAGE_BUFFER_BINDING) != original) throw new AssertionError("batch did not restore bindings");
            for (int i = 0; i < 4; i++) if (GL30.glGetIntegeri(GL43.GL_SHADER_STORAGE_BUFFER_BINDING, i) != original
                || GL32.glGetInteger64i(GL43.GL_SHADER_STORAGE_BUFFER_START, i) != alignment
                || GL32.glGetInteger64i(GL43.GL_SHADER_STORAGE_BUFFER_SIZE, i) != alignment) throw new AssertionError("indexed range not restored");
            GL30.glBindBufferBase(GL43.GL_SHADER_STORAGE_BUFFER, 1, 0);
            try (var restore = new GlBindings()) {
                GL30.glBindBufferBase(GL43.GL_SHADER_STORAGE_BUFFER, 1, changed);
            }
            if (GL30.glGetIntegeri(GL43.GL_SHADER_STORAGE_BUFFER_BINDING, 1) != 0)
                throw new AssertionError("empty binding was not restored");
        } finally {
            for (int i = 0; i < 4; i++) GL30.glBindBufferBase(GL43.GL_SHADER_STORAGE_BUFFER, i, 0);
            GL30.glBindVertexArray(0); GL15.glBindBuffer(GL15.GL_ARRAY_BUFFER, 0); GL15.glBindBuffer(GL43.GL_SHADER_STORAGE_BUFFER, 0);
            GL15.glDeleteBuffers(original); GL15.glDeleteBuffers(changed); GL30.glDeleteVertexArrays(vao); GL30.glDeleteVertexArrays(changedVao);
        }
    }
    private static void deletedTextureCheck() {
        int[] previous = new int[12];
        for (int i = 0; i < previous.length; i++) previous[i] = RenderSystem.getShaderTexture(i);
        var target = new TextureTarget(4, 4, false, false);
        var texture = new GpuComposedTexture();
        int id = texture.getId(), unrelated = target.getColorTextureId();
        try {
            // Same RenderSystem sampler IDs consumed by Iris ExtendedShader.setupTextures.
            RenderSystem.setShaderTexture(0, id);
            RenderSystem.setShaderTexture(1, unrelated);
            RenderSystem.setShaderTexture(2, id);
            RenderSystem.setShaderTexture(11, id);
            texture.close(); texture.close();
            if (GL11.glIsTexture(id)) throw new AssertionError("closed texture still allocated");
            for (int i : new int[]{0, 2, 11}) if (RenderSystem.getShaderTexture(i) != 0)
                throw new AssertionError("deleted texture retained in shader sampler " + i);
            if (RenderSystem.getShaderTexture(1) != unrelated) throw new AssertionError("unrelated shader sampler changed");
            if (GL.getCapabilities().OpenGL45 || GL.getCapabilities().GL_ARB_direct_state_access) {
                // This was GL_INVALID_OPERATION before close detached the deleted texture.
                for (int i = 0; i < 3; i++) GL45.glBindTextureUnit(i, RenderSystem.getShaderTexture(i));
                if (GL11.glGetError() != GL11.GL_NO_ERROR) throw new AssertionError("DSA sampler bind failed after texture deletion");
            }
        } finally {
            texture.close(); target.destroyBuffers();
            for (int i = 0; i < previous.length; i++) RenderSystem.setShaderTexture(i, previous[i]);
        }
    }
    private static void reloadSamplerCheck() {
        int[] previous = new int[12];
        for (int i = 0; i < previous.length; i++) previous[i] = RenderSystem.getShaderTexture(i);
        var target = new TextureTarget(4, 4, false, false);
        int deleted = GL11.glGenTextures();
        try {
            GL11.glBindTexture(GL11.GL_TEXTURE_2D, deleted);
            RenderSystem.setShaderTexture(0, deleted);
            RenderSystem.setShaderTexture(1, target.getColorTextureId());
            RenderSystem.setShaderTexture(2, deleted);
            GL11.glDeleteTextures(deleted); // Reload listeners can delete textures owned outside DSRO.
            if (top.wu949.dsbr.optimizer.compat.ShaderTextureState.clearDeleted() != 2)
                throw new AssertionError("reload failed to clear exactly the deleted samplers");
            if (RenderSystem.getShaderTexture(0) != 0 || RenderSystem.getShaderTexture(2) != 0
                    || RenderSystem.getShaderTexture(1) != target.getColorTextureId()) throw new AssertionError("reload changed live sampler state");
            if (top.wu949.dsbr.optimizer.compat.ShaderTextureState.clearDeleted() != 0) throw new AssertionError("sampler cleanup not idempotent");
            if (GL.getCapabilities().OpenGL45 || GL.getCapabilities().GL_ARB_direct_state_access)
                for (int unit = 0; unit < 3; unit++) GL45.glBindTextureUnit(unit, RenderSystem.getShaderTexture(unit));
            if (GL11.glGetError() != GL11.GL_NO_ERROR) throw new AssertionError("DSA bind failed after reload sampler cleanup");
        } finally {
            target.destroyBuffers();
            for (int i = 0; i < previous.length; i++) RenderSystem.setShaderTexture(i, previous[i]);
        }
    }
    private static VertexFormat irisFormat;
    /** Vertex format elements register globally once per JVM; every check shares the format. */
    private static VertexFormat irisFormat() {
        if (irisFormat == null) irisFormat = buildIrisFormat();
        return irisFormat;
    }
    private static VertexFormat buildIrisFormat() {
        return VertexFormat.builder().add("Position", VertexFormatElement.POSITION).add("Color", VertexFormatElement.COLOR).add("UV0", VertexFormatElement.UV0)
                .add("UV1", VertexFormatElement.UV1).add("UV2", VertexFormatElement.UV2).add("Normal", VertexFormatElement.NORMAL).padding(1)
                .add("iris_Entity", VertexFormatElement.register(10, 3, VertexFormatElement.Type.USHORT, VertexFormatElement.Usage.UV, 3))
                .add("mc_midTexCoord", VertexFormatElement.register(11, 0, VertexFormatElement.Type.FLOAT, VertexFormatElement.Usage.GENERIC, 2))
                .add("at_tangent", VertexFormatElement.register(12, 0, VertexFormatElement.Type.BYTE, VertexFormatElement.Usage.GENERIC, 4)).build();
    }
    private static void shaderCheck() throws Exception {
        var extended = irisFormat(); var mesh = new StaticMesh(); var random = new Random(124091);
        // Odd/even quads exercise Iris's 54-byte two-byte alignment; hidden bones and flat wings included.
        for (int i = 0; i < 129; i++) {
            float z = random.nextFloat(); var positions = new Vector3f[]{new Vector3f(-1, -1, z), new Vector3f(1, -1, z), new Vector3f(1, 1, z), new Vector3f(-1, 1, z)};
            // Fractional UVs exercise both halves of the Iris mid-texture floats.
            float[] uv = {0.037f, 0.123f, 0.731f, 0.123f, 0.731f, 0.625f, 0.037f, 0.625f};
            mesh.quads.add(new StaticMesh.Quad(i % 3, positions, new Vector3f(0, 0, -1), uv, i % 2 == 0 ? 7 : 0));
        }
        mesh.upload(); int poses = GL15.glGenBuffers(), output = GL15.glGenBuffers();
        try (var compute = new ComputeProgram(); var snapshot = new PoseSnapshot(3)) {
            compute.compile(); var stack = new PoseStack(); stack.translate(5, -3, .25); stack.mulPose(new Quaternionf().rotationXYZ(.4f, .6f, -.3f)); stack.scale(-.75f, 1.25f, 2f);
            snapshot.bone(0, stack.last(), 0x80123456, 0xf000f0, 0x12340056);
            stack.translate(-4, 3, 2); snapshot.bone(1, stack.last(), 0xff765432, 0x120078, 0x000a000b);
            GL15.glBindBuffer(GL43.GL_SHADER_STORAGE_BUFFER, poses); GL15.glBufferData(GL43.GL_SHADER_STORAGE_BUFFER, snapshot.data, GL15.GL_STREAM_DRAW);
            for (var format : List.of(DefaultVertexFormat.NEW_ENTITY, extended)) for (boolean recalc : List.of(false, true)) {
                var attributes = new IrisBridge.Attributes(format, 65530, 124, 25000, recalc, false);
                int size = mesh.quads.size() * 4 * format.getVertexSize();
                GL15.glBindBuffer(GL43.GL_SHADER_STORAGE_BUFFER, output); GL15.glBufferData(GL43.GL_SHADER_STORAGE_BUFFER, size, GL15.GL_STREAM_DRAW);
                compute.dispatch(mesh.buffer, poses, output, mesh.quads.size(), new ComputeProgram.IrisIds(65530, 124, 25000, recalc), format.getVertexSize());
                GL42.glMemoryBarrier(GL43.GL_BUFFER_UPDATE_BARRIER_BIT);
                var actual = MemoryUtil.memAlloc(size); var expected = CpuVertexEncoder.encode(mesh, snapshot, attributes);
                try {
                    GL15.glBindBuffer(GL43.GL_SHADER_STORAGE_BUFFER, output); GL15.glGetBufferSubData(GL43.GL_SHADER_STORAGE_BUFFER, 0, actual);
                    compare(actual, expected, format.getVertexSize(), mesh);
                } finally { MemoryUtil.memFree(actual); MemoryUtil.memFree(expected); }
            }
            var snapshots = List.of(snapshot, new PoseSnapshot(3), new PoseSnapshot(3));
            try {
                for (int i = 1; i < snapshots.size(); i++) {
                    var independent = new PoseStack(); independent.translate(i * 7, i * 3, -i);
                    independent.mulPose(new Quaternionf().rotationXYZ(i * .3f, -.2f, i * .8f)); independent.scale(i, .5f, -1);
                    snapshots.get(i).bone(0, independent.last(), 0xff112233 + i, 0x500060 + i, i);
                    independent.translate(0, 5, 2); snapshots.get(i).bone(1, independent.last(), 0x80112233 + i, 0x700080, 0x55);
                }
                GL15.glBindBuffer(GL43.GL_SHADER_STORAGE_BUFFER, poses); GL15.glBufferData(GL43.GL_SHADER_STORAGE_BUFFER, (long)snapshot.data.capacity() * snapshots.size(), GL15.GL_STREAM_DRAW);
                try (var staging = new PoseStaging()) {
                    var packed = staging.prepare(snapshot.data.capacity() * snapshots.size());
                    for (int i = 0; i < snapshots.size(); i++) PoseStaging.copy(packed, i * snapshot.data.capacity(), snapshots.get(i).data);
                    GL15.glBufferData(GL43.GL_SHADER_STORAGE_BUFFER, packed, GL15.GL_STREAM_DRAW);
                }
                for (var format : List.of(DefaultVertexFormat.NEW_ENTITY, extended)) for (boolean recalc : List.of(false, true)) {
                    var attributes = new IrisBridge.Attributes(format, 65530, 124, 25000, recalc, false);
                    int size = mesh.quads.size() * 4 * format.getVertexSize();
                    GL15.glBindBuffer(GL43.GL_SHADER_STORAGE_BUFFER, output); GL15.glBufferData(GL43.GL_SHADER_STORAGE_BUFFER, (long)size * snapshots.size(), GL15.GL_STREAM_DRAW);
                    compute.dispatch(mesh.buffer, poses, output, mesh.quads.size(), snapshots.size(), 3, new ComputeProgram.IrisIds(65530, 124, 25000, recalc), format.getVertexSize());
                    GL42.glMemoryBarrier(GL43.GL_BUFFER_UPDATE_BARRIER_BIT);
                    var actual = MemoryUtil.memAlloc(size * snapshots.size());
                    try {
                        GL15.glBindBuffer(GL43.GL_SHADER_STORAGE_BUFFER, output); GL15.glGetBufferSubData(GL43.GL_SHADER_STORAGE_BUFFER, 0, actual);
                        for (int i = 0; i < snapshots.size(); i++) {
                            var expected = CpuVertexEncoder.encode(mesh, snapshots.get(i), attributes);
                            try { compare(actual.slice(i * size, size).order(java.nio.ByteOrder.nativeOrder()), expected, format.getVertexSize(), mesh); }
                            finally { MemoryUtil.memFree(expected); }
                        }
                    } finally { MemoryUtil.memFree(actual); }
                }
            } finally { snapshots.get(1).close(); snapshots.get(2).close(); }
            rerenderCheck(compute, mesh, poses, output, extended);
        } finally { GL15.glDeleteBuffers(poses); GL15.glDeleteBuffers(output); mesh.close(); }
    }
    private record Pass(PoseSnapshot pose, PoseMaterial material) implements SharedPoseBuffer.Instance {}

    private static void poseCapacityCheck() {
        try (var shared = new SharedPoseBuffer(); var staging = new PoseStaging();
             var first = new PoseSnapshot(300); var second = new PoseSnapshot(300)) {
            var a = List.of(new Pass(first, null));
            var b = List.of(new Pass(second, null));
            if (!shared.upload(a, 2_000_000, staging) || shared.bytes() != 65536 + 16)
                throw new AssertionError("small frame reserved more than one 64 KiB block");
            if (shared.upload(b, 2_000_000, staging) || !shared.upload(a, 0, staging) || shared.uploadedBytes() != 0)
                throw new AssertionError("in-flight pose offsets changed on overflow");
            shared.finishFrame();
            if (!shared.upload(a, 2_000_000, staging) || !shared.upload(b, 2_000_000, staging)
                    || shared.bytes() != 131072 + 16)
                throw new AssertionError("next frame did not grow");
            shared.finishFrame();
            if (shared.upload(a, 1_000 - shared.bytes(), staging))
                throw new AssertionError("exceeded new budget");
        }
    }

    /** Two geometry bones with three intervening parent/locator slots in the original pose. */
    private static void compactCheck() throws Exception {
        int poses = GL15.glGenBuffers(), output = GL15.glGenBuffers();
        try (var full = new StaticMesh(); var compact = new StaticMesh(); var compute = new ComputeProgram();
             var shared = new SharedPoseBuffer(); var staging = new PoseStaging();
             var a = new PoseSnapshot(5); var b = new PoseSnapshot(5);
             var ca = new PoseSnapshot(2); var cb = new PoseSnapshot(2)) {
            var layer = new PoseMaterial(0xff123456, 0x700070, 0x000a000b);
            for (int i = 0; i < 2; i++) {
                int original = i == 0 ? 1 : 4;
                var p = new Vector3f[]{new Vector3f(-1, -1, i), new Vector3f(1, -1, i),
                        new Vector3f(1, 1, i), new Vector3f(-1, 1, i)};
                var n = new Vector3f(0, 0, 1);
                var uv = new float[]{0,0,1,0,1,1,0,1};
                full.quads.add(new StaticMesh.Quad(original, p, n, uv, StaticMesh.FACING_FLAT));
                compact.quads.add(new StaticMesh.Quad(i, p, n, uv, StaticMesh.FACING_FLAT));
                var stack = new PoseStack();
                stack.translate(1, 2, i - 4);
                a.bone(original, stack.last(), layer.colour(), layer.light(), layer.overlay());
                ca.bone(i, stack.last(), layer.colour(), layer.light(), layer.overlay());
                if (i == 0) continue; // One hidden bone in the second instance.
                stack.translate(5, -2, 1);
                b.bone(original, stack.last(), 1, 2, 3);
                cb.bone(i, stack.last(), 1, 2, 3);
            }
            full.upload(); compact.upload(); compute.compile();
            for (int stride : new int[]{36, 54}) for (boolean recalc : new boolean[]{true, false}) {
                int size = 8 * stride;
                var ids = new ComputeProgram.IrisIds(21, 33, 44, recalc);
                GL15.glBindBuffer(GL43.GL_SHADER_STORAGE_BUFFER, output);
                GL15.glBufferData(GL43.GL_SHADER_STORAGE_BUFFER, 2L * size, GL15.GL_STREAM_DRAW);
                var data = staging.prepare(2 * a.data.capacity());
                PoseStaging.copy(data, 0, a.data);
                PoseStaging.copy(data, a.data.capacity(), b.data);
                GL15.glBindBuffer(GL43.GL_SHADER_STORAGE_BUFFER, poses);
                GL15.glBufferData(GL43.GL_SHADER_STORAGE_BUFFER, data, GL15.GL_STREAM_DRAW);
                compute.dispatch(full.buffer, poses, output, 2, 2, 5, ids, stride);
                // Keep the original result in a separate buffer while we transform the compact poses.
                var expected = readOutput(output, 2 * size);
                try {
                    var packed = staging.prepare(2 * ca.data.capacity());
                    PoseStaging.copy(packed, 0, ca.data);
                    PoseStaging.copy(packed, ca.data.capacity(), cb.data);
                    GL15.glBindBuffer(GL43.GL_SHADER_STORAGE_BUFFER, poses);
                    GL15.glBufferData(GL43.GL_SHADER_STORAGE_BUFFER, packed, GL15.GL_STREAM_DRAW);
                    compute.dispatch(compact.buffer, poses, output, 2, 2, 2, ids, stride);
                    requireOutput(output, 2 * size, expected, "compact batch changed output");
                    shared.finishFrame();
                    for (var single : List.of(new Pass(ca, null), new Pass(ca, layer))) {
                        if (!shared.upload(List.of(single), 1_000_000, staging)) throw new AssertionError("no shared pose");
                        compute.dispatch(compact.buffer, shared.buffer(), output, 2, 1, 2, ids, stride, shared.instanceBuffer());
                        requireOutput(output, size, expected.slice(0, size), "single layer changed output");
                        // The single-draw path must also work if Iris flushes the layer first.
                        var direct = staging.prepare(ca.data.capacity());
                        PoseStaging.copy(direct, 0, ca, single.material());
                        GL15.glBindBuffer(GL43.GL_SHADER_STORAGE_BUFFER, poses);
                        GL15.glBufferData(GL43.GL_SHADER_STORAGE_BUFFER, direct, GL15.GL_STREAM_DRAW);
                        compute.dispatch(compact.buffer, poses, output, 2, 1, 2, ids, stride);
                        requireOutput(output, size, expected.slice(0, size), "direct single upload changed output");
                    }
                } finally { MemoryUtil.memFree(expected); }
            }
        } finally { GL15.glDeleteBuffers(poses); GL15.glDeleteBuffers(output); }
    }

    /** GeckoLib 4.9.4+ flat quads: the shader must negate exactly the normals the Java oracle negates, in both projections. */
    private static void facingCheck() throws Exception {
        var extended = irisFormat(); var mesh = new StaticMesh(); var random = new Random(4904);
        for (int i = 0; i < 128; i++) {
            float z = (random.nextFloat() - .5f) * 20;
            var positions = new Vector3f[]{new Vector3f(-1, -1, z), new Vector3f(1, -1, z), new Vector3f(1, 1, z), new Vector3f(-1, 1, z)};
            float[] uv = {0.037f, 0.123f, 0.731f, 0.123f, 0.731f, 0.625f, 0.037f, 0.625f};
            mesh.quads.add(new StaticMesh.Quad(i % 2, positions, new Vector3f(0, 0, random.nextBoolean() ? 1 : -1), uv, i % 4 == 3 ? 0 : StaticMesh.FACING_FLAT));
        }
        mesh.upload(); int poses = GL15.glGenBuffers(), output = GL15.glGenBuffers();
        try (var compute = new ComputeProgram(); var snapshot = new PoseSnapshot(2)) {
            compute.compile(); var stack = new PoseStack(); stack.translate(.5, -1, -2); stack.mulPose(new Quaternionf().rotationXYZ(.2f, -.4f, .1f));
            snapshot.bone(0, stack.last(), 0xffffffff, 0xf000f0, 0);
            stack.mulPose(new Quaternionf().rotationXYZ(0, 3.1f, 0)); snapshot.bone(1, stack.last(), 0xffffffff, 0xf000f0, 0);
            // The case must reach both outcomes, otherwise a shader that never (or always) negates would pass.
            int towards = 0, away = 0; var position = new org.joml.Matrix4f(); var normal = new org.joml.Matrix3f();
            for (var q : mesh.quads) {
                if (q.flatMask() != StaticMesh.FACING_FLAT) continue;
                snapshot.position(q.bone(), position); snapshot.normal(q.bone(), normal);
                if (normal.transform(new Vector3f(q.normal())).dot(position.transformPosition(new Vector3f(q.positions()[0]))) <= 0) towards++; else away++;
            }
            if (towards == 0 || away == 0) throw new AssertionError("facing case degenerate: towards=" + towards + " away=" + away);
            GL15.glBindBuffer(GL43.GL_SHADER_STORAGE_BUFFER, poses); GL15.glBufferData(GL43.GL_SHADER_STORAGE_BUFFER, snapshot.data, GL15.GL_STREAM_DRAW);
            for (var format : List.of(DefaultVertexFormat.NEW_ENTITY, extended)) for (boolean orthographic : List.of(false, true)) {
                var attributes = new IrisBridge.Attributes(format, 65530, 124, 25000, false, false);
                int size = mesh.quads.size() * 4 * format.getVertexSize();
                GL15.glBindBuffer(GL43.GL_SHADER_STORAGE_BUFFER, output); GL15.glBufferData(GL43.GL_SHADER_STORAGE_BUFFER, size, GL15.GL_STREAM_DRAW);
                compute.dispatch(mesh.buffer, poses, output, mesh.quads.size(), 1, 0, new ComputeProgram.IrisIds(65530, 124, 25000, false), format.getVertexSize(), 0, orthographic);
                GL42.glMemoryBarrier(GL43.GL_BUFFER_UPDATE_BARRIER_BIT);
                var actual = MemoryUtil.memAlloc(size); var expected = CpuVertexEncoder.encode(mesh, snapshot, attributes, null, orthographic);
                try {
                    GL15.glBindBuffer(GL43.GL_SHADER_STORAGE_BUFFER, output); GL15.glGetBufferSubData(GL43.GL_SHADER_STORAGE_BUFFER, 0, actual);
                    compare(actual, expected, format.getVertexSize(), mesh);
                } finally { MemoryUtil.memFree(actual); MemoryUtil.memFree(expected); }
            }
        } finally { GL15.glDeleteBuffers(poses); GL15.glDeleteBuffers(output); mesh.close(); }
    }

    /** Exercises indexed pose sharing, streaming fallback and CPU replay with independent draw attributes. */
    private static void rerenderCheck(ComputeProgram compute, StaticMesh mesh, int poses, int output, VertexFormat extended) {
        var baseMaterial = new PoseMaterial(0xffffffff, 0x00f000f0, 0);
        var glow = new PoseMaterial(0x80ff8040, 0x00f000f0, 0x000a000b);
        var armour = new PoseMaterial(0xff2080c0, 0x00200030, 0x00030004);
        try (var baseA = layerPose(2, baseMaterial); var baseB = layerPose(9, baseMaterial);
             var freshA = layerPose(2, glow); var freshB = layerPose(9, armour);
             var otherModel = new PoseSnapshot(5); var shared = new SharedPoseBuffer(); var staging = new PoseStaging()) {
            var baseBatch = List.of(new Pass(baseA, null), new Pass(baseB, null));
            // Reverse the order of the later batch and override the two instances independently.
            var layers = List.of(new Pass(baseB, armour), new Pass(baseA, glow));
            for (var format : List.of(DefaultVertexFormat.NEW_ENTITY, extended)) for (boolean recalc : List.of(false, true)) {
                var attributes = new IrisBridge.Attributes(format, 65530, 124, 25000, recalc, false);
                var ids = new ComputeProgram.IrisIds(attributes.entity(), attributes.blockEntity(), attributes.item(), attributes.recalculateNormal());
                int stride = format.getVertexSize(), size = mesh.quads.size() * 4 * stride * 2;
                GL15.glBindBuffer(GL43.GL_SHADER_STORAGE_BUFFER, output);
                GL15.glBufferData(GL43.GL_SHADER_STORAGE_BUFFER, size, GL15.GL_STREAM_DRAW);
                shared.finishFrame();
                if (!shared.upload(baseBatch, 1_000_000, staging) || shared.uploadedBytes() != baseA.data.capacity() * 2)
                    throw new AssertionError("base poses were not uploaded once each");
                compute.dispatch(mesh.buffer, shared.buffer(), output, mesh.quads.size(), 2, 3, ids, stride, shared.instanceBuffer());
                if (!shared.upload(List.of(new Pass(otherModel, null)), 0, staging) || shared.uploadedBytes() != otherModel.data.capacity())
                    throw new AssertionError("differently sized poses did not append after an active dispatch");
                if (!shared.upload(layers, 32, staging) || shared.uploadedBytes() != 0 || shared.reusedInstances() != 2)
                    throw new AssertionError("re-render reuploaded bone matrices");
                compute.dispatch(mesh.buffer, shared.buffer(), output, mesh.quads.size(), 2, 3, ids, stride, shared.instanceBuffer());
                var actual = readOutput(output, size);
                try {
                    if (!shared.upload(layers, 0, staging) || shared.uploadedBytes() != 0 || shared.reusedInstances() != 2)
                        throw new AssertionError("third pass should reuse the same matrix upload");
                    compute.dispatch(mesh.buffer, shared.buffer(), output, mesh.quads.size(), 2, 3, ids, stride, shared.instanceBuffer());
                    requireOutput(output, size, actual, "third pass changed vertex bytes");
                    otherModel.reset();
                    if (!shared.upload(List.of(new Pass(otherModel, null)), 32, staging) || shared.uploadedBytes() != otherModel.data.capacity())
                        throw new AssertionError("a recycled pose must upload again within the same frame");

                    var packed = staging.prepare(freshB.data.capacity() * 2);
                    PoseStaging.copy(packed, 0, freshB.data);
                    PoseStaging.copy(packed, freshB.data.capacity(), freshA.data);
                    dispatchPacked(compute, mesh, poses, output, ids, stride, packed);
                    requireOutput(output, size, actual, "shared re-render changed vertex bytes");

                    if (shared.upload(layers, -shared.bytes(), staging)) throw new AssertionError("over-budget sharing should stream");
                    packed = staging.prepare(freshB.data.capacity() * 2);
                    PoseStaging.copy(packed, 0, baseB, armour);
                    PoseStaging.copy(packed, freshB.data.capacity(), baseA, glow);
                    dispatchPacked(compute, mesh, poses, output, ids, stride, packed);
                    requireOutput(output, size, actual, "streaming fallback changed vertex bytes");
                    var cpu = CpuVertexEncoder.encode(mesh, baseA, attributes, glow);
                    var expectedCpu = CpuVertexEncoder.encode(mesh, freshA, attributes);
                    try {
                        if (!cpu.equals(expectedCpu)) throw new AssertionError("CPU replay changed re-render material");
                    } finally { MemoryUtil.memFree(cpu); MemoryUtil.memFree(expectedCpu); }
                } finally { MemoryUtil.memFree(actual); }
            }
        }
    }

    private static PoseSnapshot layerPose(float x, PoseMaterial material) {
        var pose = new PoseSnapshot(3);
        var stack = new PoseStack(); stack.translate(x, 1, -3);
        stack.mulPose(new Quaternionf().rotationXYZ(.7f, -.1f, .2f)); stack.scale(.9f, -.9f, .9f);
        pose.bone(0, stack.last(), material.colour(), material.light(), material.overlay());
        stack.translate(1, 2, 3);
        pose.bone(1, stack.last(), material.colour(), material.light(), material.overlay());
        return pose;
    }

    private static void dispatchPacked(ComputeProgram compute, StaticMesh mesh, int poses, int output,
                                       ComputeProgram.IrisIds ids, int stride, ByteBuffer packed) {
        GL15.glBindBuffer(GL43.GL_SHADER_STORAGE_BUFFER, poses);
        GL15.glBufferData(GL43.GL_SHADER_STORAGE_BUFFER, packed, GL15.GL_STREAM_DRAW);
        compute.dispatch(mesh.buffer, poses, output, mesh.quads.size(), 2, 3, ids, stride);
    }

    private static ByteBuffer readOutput(int output, int size) {
        GL42.glMemoryBarrier(GL43.GL_BUFFER_UPDATE_BARRIER_BIT);
        var bytes = MemoryUtil.memAlloc(size);
        GL15.glBindBuffer(GL43.GL_SHADER_STORAGE_BUFFER, output);
        GL15.glGetBufferSubData(GL43.GL_SHADER_STORAGE_BUFFER, 0, bytes);
        return bytes;
    }

    private static void requireOutput(int output, int size, ByteBuffer expected, String message) {
        var actual = readOutput(output, size);
        try {
            if (!actual.equals(expected)) throw new AssertionError(message);
        } finally { MemoryUtil.memFree(actual); }
    }

    private static void compare(ByteBuffer actual, ByteBuffer expected, int stride, StaticMesh mesh) {
        for (int v = 0; v < mesh.quads.size() * 4; v++) {
            if (actual.get(v * stride + 35) != 0) throw new AssertionError("nonzero normal padding");
            if (mesh.quads.get(v / 4).bone() == 2) {
                for (int b = 0; b < 16; b++) if (actual.get(v * stride + b) != 0) throw new AssertionError("hidden bone emitted position/colour");
                continue;
            }
            for (int offset : stride == 54 ? new int[]{0, 4, 8, 16, 20, 42, 46} : new int[]{0, 4, 8, 16, 20}) {
                float a = actual.getFloat(v * stride + offset), e = expected.getFloat(v * stride + offset);
                if (!Float.isFinite(a) || Math.abs(a - e) > .00001f) throw new AssertionError("float mismatch vertex=" + v + " offset=" + offset + " actual=" + a + " expected=" + e);
            }
            for (int offset : new int[]{12, 24, 28}) if (actual.getInt(v * stride + offset) != expected.getInt(v * stride + offset)) throw new AssertionError("colour/light/overlay mismatch");
            for (int offset : stride == 54 ? new int[]{32, 33, 34, 50, 51, 52, 53} : new int[]{32, 33, 34})
                if (Math.abs(actual.get(v * stride + offset) - expected.get(v * stride + offset)) > 1) throw new AssertionError("normal/tangent mismatch");
            if (stride == 54) for (int offset : new int[]{36, 38, 40}) if (actual.getShort(v * stride + offset) != expected.getShort(v * stride + offset)) throw new AssertionError("Iris entity ID mismatch");
        }
    }
}
