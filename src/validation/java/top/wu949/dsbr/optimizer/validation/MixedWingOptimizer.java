package top.wu949.dsbr.optimizer.validation;

import java.util.Map;
import top.wu949.dsbr.optimizer.OptimizerConfig;
import top.wu949.dsbr.optimizer.RenderOptimizer;
import top.wu949.dsbr.optimizer.compat.OptimizerMixinPlugin;
import top.wu949.dsbr.optimizer.diagnostics.Diagnostics;
import top.wu949.dsbr.optimizer.gpu.GpuDispatcher;
import top.wu949.dsbr.optimizer.texture.TextureCache;

/** Loaded only when the published optimizer is present. */
final class MixedWingOptimizer {
    private MixedWingOptimizer() {}

    static void setMode(String mode) { OptimizerConfig.MODE.set(OptimizerConfig.Mode.valueOf(mode)); }
    static void reset() { Diagnostics.INSTANCE.reset(); }
    static Map<String,Object> snapshot() { return Diagnostics.INSTANCE.snapshot(); }
    static String status() { return OptimizerMixinPlugin.status; }
    static void clear() { RenderOptimizer.clear(); }
    static long meshBytes() { return GpuDispatcher.bytes(); }
    static long textureBytes() { return TextureCache.bytes(); }
}
