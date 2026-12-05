package top.wu949.dsbr.optimizer.compat;

import com.mojang.blaze3d.systems.RenderSystem;
import org.lwjgl.opengl.GL11;

/** RenderSystem's sampler names outlive driver bindings when a texture is deleted. */
public final class ShaderTextureState {
    private static final int SAMPLERS = 12; // Minecraft 1.21.1 RenderSystem.shaderTextures.
    private ShaderTextureState() {}

    public static void detach(int texture) {
        if (texture <= 0) return;
        for (int unit = 0; unit < SAMPLERS; unit++) {
            if (RenderSystem.getShaderTexture(unit) == texture) RenderSystem.setShaderTexture(unit, 0);
        }
    }

    /** Once after reload, before Iris binds these names with glBindTextureUnit. */
    public static int clearDeleted() {
        int cleared = 0;
        for (int unit = 0; unit < SAMPLERS; unit++) {
            int texture = RenderSystem.getShaderTexture(unit);
            if (texture > 0 && !GL11.glIsTexture(texture)) {
                RenderSystem.setShaderTexture(unit, 0);
                cleared++;
            }
        }
        return cleared;
    }
}
