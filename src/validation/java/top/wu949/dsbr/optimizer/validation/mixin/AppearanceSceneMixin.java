package top.wu949.dsbr.optimizer.validation.mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import org.spongepowered.asm.mixin.Mixin;
import software.bernie.geckolib.animatable.GeoAnimatable;
import software.bernie.geckolib.cache.object.BakedGeoModel;
import software.bernie.geckolib.renderer.GeoRenderer;
import top.wu949.dsbr.optimizer.validation.AppearanceCapture;
import top.wu949.dsbr.optimizer.validation.MixedWingProbe;

@Mixin(value = GeoRenderer.class, priority = 1200, remap = false)
public interface AppearanceSceneMixin {
    @WrapMethod(method = "actuallyRender")
    default void dsbr$lockAppearance(PoseStack pose, GeoAnimatable actor, BakedGeoModel model, RenderType type,
                                     MultiBufferSource source, VertexConsumer buffer, boolean rerender, float tick,
                                     int light, int overlay, int colour, Operation<Void> original) {
        AppearanceCapture.beforeDraw(actor, model, type);
        original.call(pose, actor, model, type, source, buffer, rerender, tick, light, overlay, colour);
        if (!rerender) MixedWingProbe.sample(actor, model);
    }
}
