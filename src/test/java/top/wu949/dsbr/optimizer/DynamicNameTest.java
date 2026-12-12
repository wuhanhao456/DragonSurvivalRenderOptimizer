package top.wu949.dsbr.optimizer;

import net.minecraft.resources.ResourceLocation;
import org.junit.jupiter.api.Test;
import top.wu949.dsbr.optimizer.texture.AppearanceCache;

import static org.junit.jupiter.api.Assertions.*;

class DynamicNameTest {
    @Test void pathsMustMatchEvenOnCollisionAndClearOnReload() {
        var first = ResourceLocation.fromNamespaceAndPath("dragonsurvival", "dynamic_a0");
        var second = ResourceLocation.fromNamespaceAndPath("dragonsurvival", "dynamic_cr");
        assertEquals(first.getPath().hashCode() & 127, second.getPath().hashCode() & 127);
        AppearanceCache.rememberDynamicName(first);
        assertSame(first, AppearanceCache.dynamicName(first.getPath()));
        assertNull(AppearanceCache.dynamicName(second.getPath()));
        AppearanceCache.rememberDynamicName(second);
        assertNull(AppearanceCache.dynamicName(first.getPath()));
        AppearanceCache.clear();
        assertNull(AppearanceCache.dynamicName(second.getPath()));
        AppearanceCache.rememberDynamicName(ResourceLocation.fromNamespaceAndPath("other", first.getPath()));
        assertNull(AppearanceCache.dynamicName(first.getPath()));
    }
}
