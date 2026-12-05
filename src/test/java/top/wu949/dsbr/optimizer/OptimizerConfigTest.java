package top.wu949.dsbr.optimizer;

import com.electronwill.nightconfig.core.CommentedConfig;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class OptimizerConfigTest {
    @Test void exposesOnlyOriginalAndGpuRendering() {
        assertArrayEquals(new OptimizerConfig.Mode[]{OptimizerConfig.Mode.VANILLA, OptimizerConfig.Mode.GPU}, OptimizerConfig.Mode.values());
    }

    @Test void removedTextureOnlyValueIsCorrectedToTheGpuDefault() {
        var config = CommentedConfig.inMemory();
        config.set("mode", "TEXTURES");
        OptimizerConfig.SPEC.correct(config);
        assertEquals("GPU", config.get("mode").toString());
        assertTrue(OptimizerConfig.SPEC.isCorrect(config));
    }

    @Test void correctingAnOldConfigKeepsUnrelatedSettingsAndVanillaSelection() {
        var config = CommentedConfig.inMemory();
        config.set("mode", "VANILLA");
        config.set("meshBudgetMiB", 256);
        config.set("lowEndGpuSupport", true);
        OptimizerConfig.SPEC.correct(config);
        assertEquals("VANILLA", config.get("mode").toString());
        assertEquals(256, (int)config.get("meshBudgetMiB"));
        assertEquals(true, config.get("lowEndGpuSupport"));
    }
}
