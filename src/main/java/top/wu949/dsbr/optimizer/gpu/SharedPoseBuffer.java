package top.wu949.dsbr.optimizer.gpu;

import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL30;
import org.lwjgl.opengl.GL43;

import java.nio.ByteBuffer;
import java.util.List;

/** Append-only storage for unique matrix snapshots drawn during one frame. */
public final class SharedPoseBuffer implements AutoCloseable {
    public interface Instance {
        PoseSnapshot pose();
        PoseMaterial material();
    }

    private static final int TARGET = GL43.GL_SHADER_STORAGE_BUFFER;
    private static final int MAX_BYTES = 2 * 1024 * 1024;
    private static final int INSTANCE_BYTES = 16;
    private static final int OVERRIDE_MATERIAL = 1 << 31;
    private int buffer, instanceBuffer, capacity, instanceBytes, used;
    // Two 151-bone snapshots (entity + shadow) fit in 64 KiB. Grow at frame boundaries
    // only: reallocating midway would invalidate the offsets of already shared poses.
    private static final int INITIAL_BYTES = 64 * 1024;
    private int targetBytes = INITIAL_BYTES;
    private int uploadedBytes, reusedInstances;
    private Object epoch;
    private boolean failedThisFrame;

    public int buffer() { return buffer; }
    public int instanceBuffer() { return instanceBuffer; }
    public int uploadedBytes() { return uploadedBytes; }
    public int reusedInstances() { return reusedInstances; }
    public long bytes() { return (long)capacity + instanceBytes; }

    /** Returns false when this batch should be uploaded using the ordinary streaming path. */
    public boolean upload(List<? extends Instance> batch, long headroom, PoseStaging staging) {
        if (failedThisFrame) return false;
        int descriptors = Math.multiplyExact(batch.size(), INSTANCE_BYTES);
        long matrixBudget = headroom + bytes() - descriptors - Math.max(0, descriptors - staging.bytes());
        if (descriptors == 0 || matrixBudget <= 0) return false;
        long missing = 0;
        for (var instance : batch) {
            var pose = instance.pose();
            if (epoch == null || pose.uploadEpoch != epoch) missing += pose.data.capacity();
        }
        long required = used + missing;
        if (required > MAX_BYTES || required > matrixBudget) return false;
        while (targetBytes < required) targetBytes *= 2;
        int limit = epoch == null ? (int)Math.min(targetBytes, matrixBudget) : capacity;
        if (limit > matrixBudget || required > limit) return false;

        // Orphan once when this frame first needs storage. Every map after that is disjoint from
        // earlier dispatches, so an unsynchronized write does not wait on GPU reads.
        if (epoch == null) {
            if (buffer == 0) buffer = GL15.glGenBuffers();
            GL15.glBindBuffer(TARGET, buffer);
            GL15.glBufferData(TARGET, limit, GL15.GL_STREAM_DRAW);
            capacity = limit;
            epoch = new Object();
        }
        uploadedBytes = 0;
        reusedInstances = batch.size();
        if (missing > 0 && !append(batch, (int)missing)) {
            failedThisFrame = true;
            for (int i = 0; i < 16 && GL11.glGetError() != GL11.GL_NO_ERROR; i++) {}
            return false;
        }

        var records = staging.prepare(descriptors);
        int at = 0;
        for (var instance : batch) {
            var draw = instance.material();
            int bone = instance.pose().firstUploadedBone;
            records.putInt(at, draw == null ? bone : bone | OVERRIDE_MATERIAL);
            records.putInt(at + 4, draw == null ? 0 : draw.colour());
            records.putInt(at + 8, draw == null ? 0 : draw.light());
            records.putInt(at + 12, draw == null ? 0 : draw.overlay());
            at += INSTANCE_BYTES;
        }
        if (instanceBuffer == 0) instanceBuffer = GL15.glGenBuffers();
        GL15.glBindBuffer(TARGET, instanceBuffer);
        GL15.glBufferData(TARGET, records, GL15.GL_STREAM_DRAW);
        instanceBytes = descriptors;
        return true;
    }

    private boolean append(List<? extends Instance> batch, int missing) {
        GL15.glBindBuffer(TARGET, buffer);
        ByteBuffer mapped = GL30.glMapBufferRange(TARGET, used, missing,
                GL30.GL_MAP_WRITE_BIT | GL30.GL_MAP_INVALIDATE_RANGE_BIT | GL30.GL_MAP_UNSYNCHRONIZED_BIT);
        if (mapped == null) return false;
        boolean valid;
        try {
            for (var instance : batch) {
                var pose = instance.pose();
                if (pose.uploadEpoch == epoch) continue;
                PoseStaging.copy(mapped, uploadedBytes, pose.data);
                pose.firstUploadedBone = (used + uploadedBytes) / PoseSnapshot.STRIDE;
                pose.uploadEpoch = epoch;
                uploadedBytes += pose.data.capacity();
                reusedInstances--;
            }
        } finally {
            valid = GL15.glUnmapBuffer(TARGET);
            // Even an interrupted copy owns the bytes already assigned to snapshots.
            used += uploadedBytes;
            failedThisFrame = !valid;
        }
        return valid;
    }

    public void finishFrame() {
        epoch = null;
        used = uploadedBytes = reusedInstances = 0;
        failedThisFrame = false;
    }

    @Override public void close() {
        if (buffer != 0) GL15.glDeleteBuffers(buffer);
        if (instanceBuffer != 0) GL15.glDeleteBuffers(instanceBuffer);
        buffer = instanceBuffer = capacity = instanceBytes = 0;
        targetBytes = INITIAL_BYTES;
        finishFrame();
    }
}
