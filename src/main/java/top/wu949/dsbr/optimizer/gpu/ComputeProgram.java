package top.wu949.dsbr.optimizer.gpu;

import org.lwjgl.opengl.*;
import java.nio.charset.StandardCharsets;

public final class ComputeProgram implements AutoCloseable {
    private int program;
    private int quadCountLocation, strideLocation, entityIdsLocation, normalLocation;
    private int instanceCountLocation, boneCountLocation, indexedPosesLocation, orthographicLocation;
    public int id() { return program; }
    public void compile() throws java.io.IOException {
        if (program != 0) return;
        String source;
        try (var in = ComputeProgram.class.getResourceAsStream("/assets/dsbr/shaders/transform.comp")) {
            if (in == null) throw new java.io.IOException("missing compute shader"); source = new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
        int shader = GL20.glCreateShader(GL43.GL_COMPUTE_SHADER);
        int candidate = GL20.glCreateProgram();
        try {
            GL20.glShaderSource(shader, source); GL20.glCompileShader(shader);
            if (GL20.glGetShaderi(shader, GL20.GL_COMPILE_STATUS) == 0) throw new IllegalStateException(GL20.glGetShaderInfoLog(shader));
            GL20.glAttachShader(candidate, shader); GL20.glLinkProgram(candidate);
            if (GL20.glGetProgrami(candidate, GL20.GL_LINK_STATUS) == 0) throw new IllegalStateException(GL20.glGetProgramInfoLog(candidate));
            quadCountLocation = GL20.glGetUniformLocation(candidate, "quadCount"); strideLocation = GL20.glGetUniformLocation(candidate, "stride");
            entityIdsLocation = GL20.glGetUniformLocation(candidate, "entityIds"); normalLocation = GL20.glGetUniformLocation(candidate, "recalculateNormal");
            instanceCountLocation = GL20.glGetUniformLocation(candidate, "instanceCount"); boneCountLocation = GL20.glGetUniformLocation(candidate, "boneCount");
            indexedPosesLocation = GL20.glGetUniformLocation(candidate, "indexedPoses");
            orthographicLocation = GL20.glGetUniformLocation(candidate, "orthographicFacing");
            if (quadCountLocation < 0 || strideLocation < 0 || entityIdsLocation < 0 || normalLocation < 0 || instanceCountLocation < 0 || boneCountLocation < 0
                    || indexedPosesLocation < 0 || orthographicLocation < 0) throw new IllegalStateException("missing compute uniform");
            program = candidate; candidate = 0;
        } finally { GL20.glDeleteShader(shader); if (candidate != 0) GL20.glDeleteProgram(candidate); }
    }
    public void dispatch(int mesh, int pose, int output, int quads, IrisIds ids, int stride) {
        dispatch(mesh, pose, output, quads, 1, 0, ids, stride);
    }
    public void dispatch(int mesh, int pose, int output, int quads, int instances, int bones, IrisIds ids, int stride) {
        dispatch(mesh, pose, output, quads, instances, bones, ids, stride, 0, false);
    }
    public void dispatch(int mesh, int pose, int output, int quads, int instances, int bones, IrisIds ids, int stride, int passBuffer) {
        dispatch(mesh, pose, output, quads, instances, bones, ids, stride, passBuffer, false);
    }
    /** {@code orthographic}: the commands were captured under {@code VertexSorting.ORTHOGRAPHIC_Z} (GeckoLib's facing test). */
    public void dispatch(int mesh, int pose, int output, int quads, int instances, int bones, IrisIds ids, int stride, int passBuffer, boolean orthographic) {
        GL20.glUseProgram(program);
        boolean cached = top.wu949.dsbr.optimizer.OptimizationStage.VALUE >= 4;
        GL30.glUniform1ui(cached ? quadCountLocation : GL20.glGetUniformLocation(program, "quadCount"), quads);
        GL30.glUniform1ui(cached ? strideLocation : GL20.glGetUniformLocation(program, "stride"), stride);
        GL30.glUniform3ui(cached ? entityIdsLocation : GL20.glGetUniformLocation(program, "entityIds"), ids.entity, ids.block, ids.item);
        GL20.glUniform1i(cached ? normalLocation : GL20.glGetUniformLocation(program, "recalculateNormal"), ids.recalculateNormal ? 1 : 0);
        GL30.glUniform1ui(instanceCountLocation, instances); GL30.glUniform1ui(boneCountLocation, bones);
        GL20.glUniform1i(indexedPosesLocation, passBuffer == 0 ? 0 : 1);
        GL20.glUniform1i(orthographicLocation, orthographic ? 1 : 0);
        GL30.glBindBufferBase(GL43.GL_SHADER_STORAGE_BUFFER, 0, mesh); GL30.glBindBufferBase(GL43.GL_SHADER_STORAGE_BUFFER, 1, pose); GL30.glBindBufferBase(GL43.GL_SHADER_STORAGE_BUFFER, 2, output);
        if (passBuffer != 0) GL30.glBindBufferBase(GL43.GL_SHADER_STORAGE_BUFFER, 3, passBuffer);
        GL43.glDispatchCompute((int)(((long)quads * instances + 63) / 64), 1, 1);
        GL42.glMemoryBarrier(GL43.GL_VERTEX_ATTRIB_ARRAY_BARRIER_BIT | GL43.GL_SHADER_STORAGE_BARRIER_BIT);
    }
    public record IrisIds(int entity, int block, int item, boolean recalculateNormal) {}
    public void close() { if (program != 0) GL20.glDeleteProgram(program); program = 0; }
}
