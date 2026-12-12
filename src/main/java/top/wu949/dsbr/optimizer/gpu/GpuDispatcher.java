package top.wu949.dsbr.optimizer.gpu;

import top.wu949.dsbr.optimizer.*;
import top.wu949.dsbr.optimizer.cache.BudgetCache;
import top.wu949.dsbr.optimizer.compat.*;
import top.wu949.dsbr.optimizer.diagnostics.Diagnostics;
import top.wu949.dsbr.optimizer.texture.TextureCache;
import com.mojang.blaze3d.platform.GlStateManager;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.*;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.*;
import org.joml.Matrix4f;
import org.lwjgl.opengl.*;
import org.lwjgl.system.MemoryUtil;
import software.bernie.geckolib.cache.object.*;
import java.util.*;

public final class GpuDispatcher {
    private record ModelKey(BakedGeoModel model) {
        @Override public boolean equals(Object other) { return other instanceof ModelKey k && k.model == model; }
        @Override public int hashCode() { return System.identityHashCode(model); }
    }
    private record Binding(Object source, RenderType type) {}
    public static final class Context {
        StaticMesh mesh;
        BudgetCache.Entry<StaticMesh> entry;
        PoseSnapshot pose;
        Binding binding;
        IrisBridge.Attributes attributes;
        long start;
        boolean glow;
        boolean soul;
        /** GeckoLib 4.9.4+'s flat-quad facing test reads the vertex sorting at render time; captured with the pose. */
        boolean orthographic;
        RendererAdmission.Kind kind;
        Class<?> family;
        /** Same-frame re-render reuse: only DS's own renderer, whose traversal and layers are audited. */
        boolean clean = true, reused, sharePose;
        Object renderer;
        int light, overlay, colour;
        PoseMaterial material;
        PoseSnapshot expected;
        List<Tracked> tracked;
        RerenderPoses.Template template;
        VertexConsumer lastBuffer;
        Binding lastBinding;
        long bindingGeneration = -1;
        int boneOrdinal;
    }
    private record Command(StaticMesh mesh, BudgetCache.Entry<StaticMesh> entry, PoseSnapshot pose, PoseMaterial material,
                           IrisBridge.Attributes attributes, boolean sharePose, boolean glow, boolean soul, boolean orthographic,
                           RendererAdmission.Kind kind, Class<?> family) implements SharedPoseBuffer.Instance {}
    private static final ComputeProgram compute = new ComputeProgram();
    private static final PosePool poses = new PosePool();
    private static final PoseStaging staging = new PoseStaging();
    private static final SharedPoseBuffer sharedPoses = new SharedPoseBuffer();
    private static final SinglePoseOutput lastOutput = new SinglePoseOutput();
    private static final BudgetCache<ModelKey, StaticMesh> meshes = new BudgetCache<>(StaticMesh::close);
    private static final Map<VertexConsumer, Binding> bindings = new WeakHashMap<>();
    private static final DeferredBatches<Object, RenderType, Command> queues = new DeferredBatches<>();
    private static final Deque<Context> contexts = new ArrayDeque<>();
    private static final RerenderPoses rerenders = new RerenderPoses(poses);
    private static boolean failed;
    private static int glowDepth;
    private static long bindingGeneration;
    private static int worldDepth;
    public static void enterWorld() { if (worldDepth++ == 0) rerenders.clear(); }
    public static void exitWorld() { worldDepth--; }
    public static void enterGlow() { glowDepth++; }
    public static void exitGlow() { glowDepth--; }
    private static long pendingBytes;
    private static long workingBytes;
    private static int streamingPoseBytes;
    private static int poseBuffer, outputBuffer, arrayObject;
    private static long ssboLimit, workGroupLimit;
    /** Batches checked with glGetError after a (re)start; later batches are only sampled to avoid a CPU/GPU sync each time. */
    private static final int VALIDATED_BATCHES = 64, SAMPLED_BATCH_INTERVAL = 256;
    private static long checkedBatches;
    /** Unknown buffer sources are never admitted. Iris's unflushable wrapper delegates here. */
    private static final ClassValue<Boolean> ADMITTED_SOURCE = new ClassValue<>() {
        @Override protected Boolean computeValue(Class<?> type) {
            return type == MultiBufferSource.BufferSource.class || type.getName().equals("net.irisshaders.batchedentityrendering.impl.FullyBufferedMultiBufferSource");
        }
    };
    /** Commands that can share one dispatch and draw; order inside a (source, type) queue does not matter (opaque or additive only). */
    private record BatchKey(RendererAdmission.Kind kind, Class<?> family, StaticMesh mesh, boolean glow, boolean orthographic, IrisBridge.Attributes attributes) {
        static BatchKey of(Command c) { return new BatchKey(c.kind, c.family, c.mesh, c.glow, c.orthographic, c.attributes); }
    }
    public static void remember(Object source, RenderType type, VertexConsumer buffer) {
        // Runs for every getBuffer in the game: stay allocation-free unless the GPU path is live.
        if (!enabled()) return;
        if (ADMITTED_SOURCE.get(source.getClass())) { bindings.put(buffer, new Binding(source, type)); bindingGeneration++; }
    }
    private static boolean checkErrors() {
        long n = checkedBatches++;
        return n < VALIDATED_BATCHES || n % SAMPLED_BATCH_INTERVAL == 0;
    }
    private static void throwOnError(String what) {
        int error = GL11.glGetError();
        if (error != GL11.GL_NO_ERROR) throw new IllegalStateException(what + " 0x" + Integer.toHexString(error));
    }
    private static boolean reuseEnabled() {
        return OptimizationStage.VALUE >= 5 && OptimizerMixinPlugin.rerenderCompatible && enabled() && OptimizerConfig.REUSE_RERENDER_POSES.get();
    }
    private static boolean reusable(Object renderer, RendererAdmission.Kind kind) {
        return kind != RendererAdmission.Kind.NPC && renderer.getClass() == by.dragonsurvivalteam.dragonsurvival.client.render.entity.dragon.DragonRenderer.class;
    }
    public static Context begin(Object renderer, PoseStack stack, Object animatable, BakedGeoModel model, RenderType type, VertexConsumer buffer,
                                boolean rerender, int light, int overlay, int colour) {
        boolean reuse = reuseEnabled();
        // Any render of a shared baked model, even one that stays on the CPU, may rewrite its bones' tracked matrices.
        if (reuse) rerenders.touch(model, animatable);
        var c = admit(renderer, model, type, buffer);
        if (c.mesh == null) return c;
        boolean eligible = reuse && reusable(renderer, c.kind);
        if (eligible && rerender) findRerender(c, renderer, animatable, model, stack.last(), colour, light, overlay);
        if (c.pose == null) {
            int bones = c.mesh.poseBones();
            c.pose = OptimizationStage.VALUE >= 3 ? poses.acquire(bones) : new PoseSnapshot(bones);
        }
        if (eligible && !rerender) {
            // Templates count against the geometry budget; over budget the re-render simply traverses.
            if (bytes() + RerenderPoses.estimate(c.mesh.order.size()) <= meshBudget()) {
                c.light = light; c.overlay = overlay; c.colour = colour;
                c.renderer = renderer;
                var root = stack.last();
                c.template = rerenders.prepare(model, animatable, c.mesh, root.pose(), root.normal());
            }
        }
        return c;
    }
    private static void findRerender(Context c, Object renderer, Object animatable, BakedGeoModel model, PoseStack.Pose root,
                                     int colour, int light, int overlay) {
        var match = rerenders.find(renderer, animatable, model, c.mesh, root.pose(), root.normal());
        if (match.miss() != null) {
            Diagnostics.INSTANCE.count(Diagnostics.Counter.RERENDER_POSE_MISS, "miss/" + match.miss().name());
            return;
        }
        // Verification still traverses and compares the traversal's capture with the reused bones at end().
        var pose = poses.retain(match.pose());
        c.material = new PoseMaterial(colour, light, overlay);
        Diagnostics.INSTANCE.count(Diagnostics.Counter.RERENDER_POSE_REUSED, "reuse");
        if (VERIFY_RERENDER) {
            c.expected = pose;
            c.tracked = tracked(c.mesh);
        } else {
            c.pose = pose;
            c.reused = c.sharePose = true;
        }
    }
    /** Validation only: traverse anyway and compare with the reused bones and the tracked matrices left in place. */
    private static final boolean VERIFY_RERENDER = Boolean.getBoolean("dsbr.verifyRerenderPoses");
    private record Tracked(GeoBone bone, Matrix4f model, Matrix4f local, Matrix4f world) {}
    private static List<Tracked> tracked(StaticMesh mesh) {
        var out = new ArrayList<Tracked>();
        for (var b : mesh.order) if (b.isTrackingMatrices())
            out.add(new Tracked(b, copy(b.getModelSpaceMatrix()), copy(b.getLocalSpaceMatrix()), copy(b.getWorldSpaceMatrix())));
        return out;
    }
    private static Matrix4f copy(Matrix4f m) { return m == null ? null : new Matrix4f(m); }
    private static void verify(Context c, boolean completed) {
        try {
            boolean same = completed && Arrays.equals(c.expected.visible, c.pose.visible);
            for (int i = 0; same && i < c.pose.visible.length; i++) {
                if (!c.pose.visible[i]) continue;
                int at = i * PoseSnapshot.STRIDE;
                same = c.pose.data.slice(at, PoseSnapshot.DRAW_OFFSET).equals(c.expected.data.slice(at, PoseSnapshot.DRAW_OFFSET))
                        && c.pose.colours[i] == c.material.colour() && c.pose.lights[i] == c.material.light()
                        && c.pose.overlays[i] == c.material.overlay();
            }
            Diagnostics.INSTANCE.count(same ? Diagnostics.Counter.RERENDER_POSE_VERIFIED : Diagnostics.Counter.RERENDER_POSE_MISMATCH, "verify");
            // Skipping the traversal leaves the tracked matrices of the base pass; the traversal must not have changed them.
            for (var t : c.tracked) {
                boolean kept = Objects.equals(t.model, t.bone.getModelSpaceMatrix()) && Objects.equals(t.local, t.bone.getLocalSpaceMatrix()) && Objects.equals(t.world, t.bone.getWorldSpaceMatrix());
                Diagnostics.INSTANCE.count(kept ? Diagnostics.Counter.RERENDER_TRACKED_VERIFIED : Diagnostics.Counter.RERENDER_TRACKED_MISMATCH, "verify");
            }
        } finally { poses.release(c.expected); c.expected = null; c.tracked = null; c.material = null; }
    }
    /** True when this re-render already holds the base pass's bones and must not traverse the skeleton again. */
    public static boolean reused(Context c) { return c.reused; }
    private static Context admit(Object renderer, BakedGeoModel model, RenderType type, VertexConsumer buffer) {
        var c = new Context(); contexts.push(c);
        c.soul = top.wu949.dsbr.optimizer.soul.SoulRenderContext.active();
        c.kind = RendererAdmission.kind(renderer); c.family = renderer.getClass();
        if (!enabled() || !RendererAdmission.gpu(renderer, c.kind) || type == null) return c;
        if (!(buffer instanceof BufferBuilder)) { fallback("unrecognized buffer consumer"); return c; }
        // GUI previews temporarily replace projection, lighting and model-view state. A deferred
        // world batch cannot retain that state. Keep their original immediate CPU submission.
        if (worldDepth == 0) { Diagnostics.INSTANCE.count(Diagnostics.Counter.GUI_CPU_PASS, "gui"); return c; }
        if ((type.sortOnUpload() && glowDepth == 0) || type.mode() != VertexFormat.Mode.QUADS || !type.format().equals(DefaultVertexFormat.NEW_ENTITY)) { fallback("sorted material or custom vertex format"); return c; }
        var binding = bindings.get(buffer); if (binding == null) { fallback("unrecognized buffer source/consumer"); return c; }
        try {
            if (!GL.getCapabilities().OpenGL43) { disable("OpenGL 4.3 unavailable", null); return c; }
            if (!RendererAdmission.originalGeometry(renderer)) {
                fallback("custom cube/vertex geometry"); return c;
            }
            compute.compile(); // Compile before cancelling any CPU geometry.
            if (ssboLimit == 0) { ssboLimit = GL32.glGetInteger64(GL43.GL_MAX_SHADER_STORAGE_BLOCK_SIZE); workGroupLimit = GL30.glGetIntegeri(GL43.GL_MAX_COMPUTE_WORK_GROUP_COUNT, 0); }
            var attributes = IrisBridge.capture(buffer);
            var key = new ModelKey(model); var entry = meshes.get(key, System.nanoTime());
            if (entry == null) {
                StaticMesh mesh;
                try { mesh = StaticMesh.bake(model); }
                catch (RuntimeException | LinkageError e) {
                    if (c.kind != RendererAdmission.Kind.NPC) throw e;
                    RendererAdmission.quarantine(renderer, e); fallback("NPC mesh rejected"); return c;
                }
                if (mesh.quads.isEmpty() || mesh.bytes() > OptimizerConfig.meshMiB() * 1048576L) { fallback("mesh exceeds budget or empty model"); return c; }
                poses.prune(System.nanoTime(), meshBudget() - (bytes() - poses.idleBytes()) - mesh.bytes());
                long available = meshBudget() - (bytes() - meshes.bytes()) - mesh.bytes();
                meshes.prune(System.nanoTime(), Long.MAX_VALUE, available);
                if (meshes.bytes() > available) { fallback("leased meshes exhaust budget"); return c; }
                mesh.upload(); meshes.put(key, mesh, mesh.bytes(), System.nanoTime()); entry = meshes.get(key, System.nanoTime());
            }
            long output = outputBytes(entry.value, attributes);
            long snapshot = PoseSnapshot.retainedBytes(entry.value.poseBones());
            long reserve = output + snapshot;
            if (BatchLimits.instances(entry.value.quads.size(), entry.value.poseBones(), attributes.format().getVertexSize(), meshBudget(),
                    ssboLimit, workGroupLimit) < 1) { fallback("geometry exceeds GL dispatch limits"); return c; }
            poses.prune(System.nanoTime(), meshBudget() - (bytes() - poses.idleBytes()) - reserve);
            long singleWorkingBytes = output + (long)entry.value.poseBones() * PoseSnapshot.STRIDE * 2;
            if (bytes() + reserve + singleWorkingBytes > meshBudget()) { fallback("pending pose/vertex budget exhausted"); return c; }
            c.mesh = entry.value; c.entry = entry; c.binding = binding; c.attributes = attributes;
            c.start = System.nanoTime(); entry.leases++;
            pendingBytes += output + (OptimizationStage.VALUE >= 3 ? 0 : snapshot);
            c.glow = glowDepth > 0;
            c.orthographic = RenderSystem.getVertexSorting() == VertexSorting.ORTHOGRAPHIC_Z;
            Diagnostics.INSTANCE.peak("GPU_RESOURCE_BYTES", bytes());
        } catch (Exception | LinkageError e) { disable("GPU initialization", e); }
        return c;
    }
    public static boolean bone(PoseStack pose, GeoBone bone, VertexConsumer buffer, int light, int overlay, int colour) {
        var c = contexts.peek(); if (c == null || c.mesh == null) return false;
        if (c.reused) throw new IllegalStateException("bone traversal after re-render pose reuse");
        // Cached per pass until any getBuffer rebinds a consumer.
        var binding = buffer == c.lastBuffer && c.bindingGeneration == bindingGeneration ? c.lastBinding : bindings.get(buffer);
        c.lastBuffer = buffer; c.lastBinding = binding; c.bindingGeneration = bindingGeneration;
        // A per-bone layer can replace a consumer. Leave such geometry on its original path.
        if (binding == null || binding.source != c.binding.source || !Objects.equals(binding.type, c.binding.type)) { c.clean = false; fallback("bone consumer changed"); return false; }
        var index = c.mesh.poseSlot(bone, c.boneOrdinal++); if (index == null) { c.clean = false; return false; }
        if (index == StaticMesh.NO_GEOMETRY) {
            // GeckoLib still traverses this bone and updates its child and tracking matrices.
            if (bone.getCubes().isEmpty()) return true;
            c.clean = false; // Another layer added geometry after baking.
            return false;
        }
        if (!bone.isHidden() && c.pose.visible[index]) { c.clean = false; fallback("bone submitted twice in a single pass"); return false; }
        if (c.template != null && (colour != c.colour || light != c.light || overlay != c.overlay)) c.clean = false;
        if (!bone.isHidden()) c.pose.bone(index, pose.last(), colour, light, overlay);
        return true;
    }
    public static void end(Context context, boolean completed) {
        if (contexts.pop() != context) throw new IllegalStateException("GPU pose stack mismatch");
        if (context.mesh == null) return;
        if (context.expected != null) verify(context, completed);
        Diagnostics.INSTANCE.nanos("GPU_POSE_CAPTURE", System.nanoTime() - context.start);
        Diagnostics.INSTANCE.nanos(context.kind == RendererAdmission.Kind.NPC ? "NPC_GPU_POSE_CAPTURE" : context.kind == RendererAdmission.Kind.SOUL ? "SOUL_GPU_POSE_CAPTURE" : "PLAYER_GPU_POSE_CAPTURE", System.nanoTime() - context.start);
        boolean drawable = completed && context.pose.anyVisible();
        if (context.template != null) {
            if (drawable && context.clean) context.sharePose = rerenders.commit(context.template, context.renderer, context.pose);
            else rerenders.discard(context.template);
            context.template = null;
        }
        var command = new Command(context.mesh, context.entry, context.pose, context.material, context.attributes,
                context.sharePose, context.glow, context.soul, context.orthographic, context.kind, context.family);
        if (drawable) queues.add(context.binding.source, context.binding.type, command);
        else release(command);
    }
    public static boolean has(Object source, RenderType type) { return queues.has(source, type); }
    private static boolean needsSharedBuffer(List<Command> commands) {
        // Identical single layers already reuse the transformed output. Stream a miss directly:
        // no shared mapping, descriptor upload or fourth indexed binding for a single draw.
        if (commands.size() == 1) return false;
        for (int i = 0; i < commands.size(); i++) if (commands.get(i).sharePose) return true;
        return false;
    }
    /** Caller owns RenderType state and the original Iris phase. */
    public static void draw(Object source, RenderType type) {
        var commands = queues.take(source, type); if (commands == null) return;
        long stateStart = System.nanoTime();
        try (var restore = OptimizationStage.VALUE >= 4 ? new GlBindings(needsSharedBuffer(commands)) : null) {
            // A single command has already passed the one-instance limits in admit().
            if (commands.size() == 1 && restore != null) {
                try { drawCommands(commands); }
                catch (RuntimeException | LinkageError e) { disable("GPU dispatch/draw", e); }
                return;
            }
            // Group compatible commands even when other models are interleaved between them.
            var groups = new LinkedHashMap<BatchKey, List<Command>>();
            for (var command : commands) groups.computeIfAbsent(BatchKey.of(command), k -> new ArrayList<>()).add(command);
            for (var group : groups.values()) {
                var command = group.getFirst();
                long available = meshBudget() - (bytes() - workingBytes);
                int max = Math.max(1, BatchLimits.instances(command.mesh.quads.size(), command.mesh.poseBones(), command.attributes.format().getVertexSize(), available,
                        ssboLimit, workGroupLimit));
                for (int i = 0; i < group.size(); i += max) {
                    var batch = group.subList(i, Math.min(group.size(), i + max));
                    try {
                        if (OptimizationStage.VALUE >= 4) drawCommands(batch);
                        else try (var perCommand = new GlBindings(false)) { drawCommands(batch); }
                    } catch (RuntimeException | LinkageError e) {
                        disable("GPU dispatch/draw", e);
                    }
                }
            }
        } catch (RuntimeException | LinkageError e) { disable("GPU batch state", e); }
        finally { for (var command : commands) release(command); Diagnostics.INSTANCE.nanos("GPU_BATCH_CPU", System.nanoTime() - stateStart); }
    }
    public static void drawWithState(Object source, RenderType type) {
        if (!has(source, type)) return;
        type.setupRenderState(); try { draw(source, type); } finally { type.clearRenderState(); }
    }
    private static void drawCommands(List<Command> batch) {
        var c = batch.getFirst(); int count = batch.size(), quads = c.mesh.quads.size();
        long drawStart = System.nanoTime();
        boolean check = checkErrors();
        try {
            // Errors left by unrelated earlier GL calls must not be blamed on (and disable) the GPU path.
            if (check) for (int i = 0; i < 16 && GL11.glGetError() != GL11.GL_NO_ERROR; i++) {}
            if (poseBuffer == 0) { poseBuffer = GL15.glGenBuffers(); outputBuffer = GL15.glGenBuffers(); arrayObject = GL30.glGenVertexArrays(); }
            prepareVertices(batch, check);
            // Re-select the shader chosen by the surrounding RenderType, including Iris shadows.
            var shader = RenderSystem.getShader(); if (shader == null) throw new IllegalStateException("no entity shader in active render phase");
            GlStateManager._glBindVertexArray(arrayObject); GlStateManager._glBindBuffer(GL15.GL_ARRAY_BUFFER, outputBuffer);
            c.attributes.format().setupBufferState();
            var indices = RenderSystem.getSequentialBuffer(VertexFormat.Mode.QUADS); indices.bind(quads * count * 6);
            shader.setDefaultUniforms(VertexFormat.Mode.QUADS, RenderSystem.getModelViewMatrix(), RenderSystem.getProjectionMatrix(), Minecraft.getInstance().getWindow());
            // glUseProgram(compute) bypassed the cache; force the raw driver back before shader.apply().
            GL20.glUseProgram(0); GlStateManager._glUseProgram(0);
            shader.apply();
            try { RenderSystem.drawElements(GL11.GL_TRIANGLES, quads * count * 6, indices.type().asGLType); }
            finally { shader.clear(); c.attributes.format().clearBufferState(); }
            if (check) throwOnError("OpenGL draw error");
            Diagnostics.INSTANCE.count(Diagnostics.Counter.GPU_DRAW_CALLS, "draw");
            Diagnostics.INSTANCE.count(c.kind == RendererAdmission.Kind.NPC ? Diagnostics.Counter.NPC_GPU_DRAW_CALLS : c.kind == RendererAdmission.Kind.SOUL ? Diagnostics.Counter.SOUL_GPU_DRAW_CALLS : Diagnostics.Counter.PLAYER_GPU_DRAW_CALLS, "family");
            for (var command : batch) {
                Diagnostics.INSTANCE.count(Diagnostics.Counter.GPU_PASS, c.glow ? (c.attributes.shadow() ? "glow/shadow" : "glow/entity") : (c.attributes.shadow() ? "shadow" : "entity"));
                Diagnostics.INSTANCE.count(command.kind == RendererAdmission.Kind.NPC ? Diagnostics.Counter.NPC_GPU_PASS : command.kind == RendererAdmission.Kind.SOUL ? Diagnostics.Counter.SOUL_GPU_PASS : Diagnostics.Counter.PLAYER_GPU_PASS, "family");
            }
            Diagnostics.INSTANCE.vertices(quads * count * 4);
        } finally { Diagnostics.INSTANCE.nanos("GPU_DRAW_CPU", System.nanoTime() - drawStart); }
    }
    private static void prepareVertices(List<Command> batch, boolean check) {
        var c = batch.getFirst();
        int count = batch.size(), quads = c.mesh.quads.size();
        boolean eligible = count == 1 && c.sharePose && !failed;
        if (eligible && lastOutput.matches(c.mesh, c.pose, c.material, c.attributes, c.orthographic)) {
            Diagnostics.INSTANCE.add("GPU_VERTEX_REUSED", 1);
            return;
        }
        // Every write, including a multi-instance dispatch or CPU replay, invalidates the last result.
        lastOutput.clear();
        int stride = c.attributes.format().getVertexSize();
        long output = outputBytes(c.mesh, c.attributes) * count;
        GL15.glBindBuffer(GL43.GL_SHADER_STORAGE_BUFFER, outputBuffer); GL15.glBufferData(GL43.GL_SHADER_STORAGE_BUFFER, output, GL15.GL_STREAM_DRAW);
        workingBytes = output + streamingPoseBytes;
        try {
            if (failed) throw new IllegalStateException("GPU was disabled earlier in this batch");
            boolean shared = needsSharedBuffer(batch)
                    && sharedPoses.upload(batch, Math.min(meshBudget() - bytes(), meshBudget() / 16 - sharedPoses.bytes()), staging);
            if (shared) {
                if (sharedPoses.uploadedBytes() > 0) recordPoseUpload(sharedPoses.uploadedBytes());
                Diagnostics.INSTANCE.add("POSE_GPU_REUSED", sharedPoses.reusedInstances());
                Diagnostics.INSTANCE.add("POSE_PASS_BYTES", 16L * count);
            } else {
                uploadStreamingPoses(batch);
                workingBytes = output + streamingPoseBytes;
            }
            Diagnostics.INSTANCE.peak("GPU_RESOURCE_BYTES", bytes());
            compute.dispatch(c.mesh.buffer, shared ? sharedPoses.buffer() : poseBuffer, outputBuffer, quads, count, c.mesh.poseBones(),
                    new ComputeProgram.IrisIds(c.attributes.entity(), c.attributes.blockEntity(), c.attributes.item(), c.attributes.recalculateNormal()),
                    stride, shared ? sharedPoses.instanceBuffer() : 0, c.orthographic);
            if (check) throwOnError("OpenGL compute error");
            Diagnostics.INSTANCE.add("GPU_COMPUTE_DISPATCH", 1);
            if (eligible) lastOutput.remember(c.mesh, c.pose, c.material, c.attributes, c.orthographic);
        } catch (RuntimeException | LinkageError e) {
            disable("compute dispatch; replaying captured geometry on CPU", e);
            GL15.glBindBuffer(GL15.GL_ARRAY_BUFFER, outputBuffer);
            for (int i = 0; i < count; i++) {
                var command = batch.get(i);
                var cpu = CpuVertexEncoder.encode(c.mesh, command.pose, c.attributes, command.material, c.orthographic);
                try { GL15.glBufferSubData(GL15.GL_ARRAY_BUFFER, (long)i * quads * 4 * stride, cpu); }
                finally { MemoryUtil.memFree(cpu); }
            }
        }
    }
    private static void uploadStreamingPoses(List<Command> batch) {
        var first = batch.getFirst();
        var packed = first.pose.data;
        // A single unmodified snapshot already has the contiguous upload layout.
        if (batch.size() > 1 || first.material != null) {
            int poseSize = packed.capacity();
            packed = staging.prepare(Math.multiplyExact(poseSize, batch.size()));
            for (int i = 0; i < batch.size(); i++) {
                var command = batch.get(i);
                PoseStaging.copy(packed, i * poseSize, command.pose, command.material);
            }
        }
        GL15.glBindBuffer(GL43.GL_SHADER_STORAGE_BUFFER, poseBuffer);
        GL15.glBufferData(GL43.GL_SHADER_STORAGE_BUFFER, packed, GL15.GL_STREAM_DRAW);
        streamingPoseBytes = packed.remaining();
        recordPoseUpload(streamingPoseBytes);
    }
    private static void recordPoseUpload(int bytes) {
        Diagnostics.INSTANCE.count(Diagnostics.Counter.POSE_UPLOAD, "upload");
        Diagnostics.INSTANCE.add("POSE_UPLOAD_BYTES", bytes);
    }
    private static long outputBytes(StaticMesh mesh, IrisBridge.Attributes attributes) {
        return (long)mesh.quads.size() * attributes.format().getVertexSize() * 4;
    }
    private static void release(Command c) {
        c.entry.leases--;
        pendingBytes -= outputBytes(c.mesh, c.attributes) + (OptimizationStage.VALUE >= 3 ? 0 : c.pose.retainedBytes());
        if (OptimizationStage.VALUE >= 3) poses.release(c.pose); else c.pose.close();
    }
    public static boolean enabled() { return !failed && OptimizerMixinPlugin.gpuCompatible && OptimizerConfig.loaded() && OptimizerConfig.MODE.get() == OptimizerConfig.Mode.GPU; }
    private static void fallback(String reason) {
        Diagnostics.INSTANCE.count(Diagnostics.Counter.CPU_FALLBACK, reason);
        var c = contexts.peek();
        if (c != null && c.kind != RendererAdmission.Kind.OTHER) Diagnostics.INSTANCE.count(c.kind == RendererAdmission.Kind.NPC ? Diagnostics.Counter.NPC_CPU_FALLBACK : c.kind == RendererAdmission.Kind.SOUL ? Diagnostics.Counter.SOUL_CPU_FALLBACK : Diagnostics.Counter.PLAYER_CPU_FALLBACK, reason);
    }
    public static void disable(String reason, Throwable error) { failed = true; Diagnostics.INSTANCE.reason("GPU", reason + (error == null ? "" : ": " + error)); if (error != null) RenderOptimizer.LOGGER.warn("GPU fallback: {}", reason, error); }
    private static long meshBudget() { return OptimizerConfig.meshMiB() * 1048576L; }
    private static long auxiliaryBytes() { return staging.bytes() + sharedPoses.bytes() + CpuVertexScratch.INSTANCE.bytes() + rerenders.bytes(); }
    /** Live same-frame re-render templates; for diagnostics and tests. */
    public static int rerenderTemplates() { return rerenders.size(); }
    public static long bytes() { return meshes.bytes() + pendingBytes + workingBytes + poses.idleBytes() + poses.leasedBytes() + auxiliaryBytes() + top.wu949.dsbr.optimizer.lowend.LowEndAnimations.bytes(); }
    public static void finishFrame() {
        lastOutput.clear();
        rerenders.clear();
        if (!queues.isEmpty()) {
            disable("buffer source left commands unflushed at end of frame", null);
            queues.forEach(GpuDispatcher::release); queues.clear();
        }
        sharedPoses.finishFrame();
    }
    public static void maintenance() {
        if (!OptimizerConfig.loaded()) return;
        long now = System.nanoTime();
        poses.prune(now, meshBudget() - (bytes() - poses.idleBytes()));
        meshes.prune(now, OptimizerConfig.LOW_END.get() ? 10_000_000_000L : 30_000_000_000L, meshBudget() - (bytes() - meshes.bytes()));
    }
    public static void clear() {
        lastOutput.clear();
        queues.forEach(GpuDispatcher::release); queues.clear(); bindings.clear();
        rerenders.close(); poses.clear(); meshes.clear(); compute.close(); staging.close(); sharedPoses.close(); CpuVertexScratch.INSTANCE.clear();
        if (poseBuffer != 0) { GL15.glDeleteBuffers(poseBuffer); GL15.glDeleteBuffers(outputBuffer); GL30.glDeleteVertexArrays(arrayObject); }
        poseBuffer = outputBuffer = arrayObject = streamingPoseBytes = 0; pendingBytes = workingBytes = 0; checkedBatches = 0;
    }
}
