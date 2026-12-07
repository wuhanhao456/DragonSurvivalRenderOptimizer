package top.wu949.dsbr.optimizer;

import com.electronwill.nightconfig.core.CommentedConfig;
import net.neoforged.fml.config.IConfigSpec;
import net.neoforged.fml.config.ModConfig;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import top.wu949.dsbr.optimizer.compat.OptimizerMixinPlugin;
import top.wu949.dsbr.optimizer.gpu.GpuDispatcher;
import top.wu949.dsbr.optimizer.lowend.LowEndSupport;
import top.wu949.dsbr.optimizer.texture.TextureCache;

import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Issue #9: when another mod fails to load, NeoForge shows its loading error screen without ever loading
 * DSRO's client config. Text drawn on that screen still passes through the buffer source hooks, so every
 * runtime gate must report "off" instead of letting {@code ConfigValue.get()} throw over the original error.
 */
class ConfigLoadGateTest {
    private boolean textures, gpu, lowEnd;

    @BeforeEach void patchesApplied() {
        textures = OptimizerMixinPlugin.texturesCompatible;
        gpu = OptimizerMixinPlugin.gpuCompatible;
        lowEnd = OptimizerMixinPlugin.lowEndCompatible;
        // The mixins are applied in that pack; only the config is missing.
        OptimizerMixinPlugin.texturesCompatible = OptimizerMixinPlugin.gpuCompatible = OptimizerMixinPlugin.lowEndCompatible = true;
    }

    @AfterEach void restore() {
        OptimizerConfig.SPEC.acceptConfig(null);
        OptimizerMixinPlugin.texturesCompatible = textures;
        OptimizerMixinPlugin.gpuCompatible = gpu;
        OptimizerMixinPlugin.lowEndCompatible = lowEnd;
    }

    @Test void gatesStayOffBeforeTheConfigIsLoaded() {
        assertFalse(OptimizerConfig.loaded());
        assertThrows(IllegalStateException.class, OptimizerConfig.MODE::get, "precondition: NeoForge refuses unloaded reads");
        assertFalse(GpuDispatcher.enabled());
        assertFalse(TextureCache.enabled());
        assertFalse(TextureCache.enabled(null));
        assertFalse(LowEndSupport.enabled());
    }

    @Test void bufferHookIgnoresTheLoadingErrorScreen() {
        // BufferSource.getBuffer -> remember on every glyph the error screen draws.
        assertDoesNotThrow(() -> GpuDispatcher.remember(new Object(), null, null));
        assertDoesNotThrow(GpuDispatcher::maintenance);
    }

    @Test void gatesFollowTheConfigOnceLoaded() {
        load("GPU", true);
        assertTrue(OptimizerConfig.loaded());
        assertTrue(GpuDispatcher.enabled());
        assertTrue(TextureCache.enabled());
        assertTrue(LowEndSupport.enabled());

        load("VANILLA", false);
        assertFalse(GpuDispatcher.enabled());
        assertFalse(TextureCache.enabled());
        assertFalse(LowEndSupport.enabled());
    }

    /** What NeoForge's ConfigTracker does once the client config file is read; FML seals the loaded-config type. */
    private static void load(String mode, boolean lowEnd) {
        var config = CommentedConfig.inMemory();
        config.set("mode", mode);
        config.set("lowEndGpuSupport", lowEnd);
        OptimizerConfig.SPEC.correct(config);
        try {
            var loaded = Class.forName("net.neoforged.fml.config.LoadedConfig").getDeclaredConstructor(CommentedConfig.class, Path.class, ModConfig.class);
            loaded.setAccessible(true);
            OptimizerConfig.SPEC.acceptConfig((IConfigSpec.ILoadedConfig) loaded.newInstance(config, null, null));
        } catch (ReflectiveOperationException e) {
            throw new AssertionError(e);
        }
    }
}
