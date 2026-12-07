package top.wu949.dsbr.optimizer.validation.mixin;

import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.BlockGetter;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import top.wu949.dsbr.optimizer.validation.MixedWingProbe;

@Mixin(value = Camera.class, priority = 100)
abstract class AppearanceCameraMixin {
    @Shadow protected abstract void setRotation(float yaw, float pitch);
    @Shadow protected abstract void setPosition(double x, double y, double z);

    @Inject(method = "setup", at = @At("RETURN"))
    private void dsbr$lockCamera(BlockGetter level, Entity entity, boolean detached, boolean mirrored, float partial, CallbackInfo callback) {
        if ((Object) this != Minecraft.getInstance().gameRenderer.getMainCamera()) return;
        var view = MixedWingProbe.view();
        if (view == null) return;
        setPosition(view.x(), view.y(), view.z());
        setRotation(view.yaw(), view.pitch());
    }
}
