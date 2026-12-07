package top.wu949.dsbr.optimizer.validation.mixin;

import net.minecraft.client.Camera;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.BlockGetter;
import org.spongepowered.asm.mixin.*;
import org.spongepowered.asm.mixin.injection.*;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import top.wu949.dsbr.optimizer.validation.Alpha5SceneProbe;
import top.wu949.dsbr.optimizer.validation.NpcSmokeProbe;
import top.wu949.dsbr.optimizer.validation.SingleRoundProbe;
import top.wu949.dsbr.optimizer.validation.ReloadTextureProbe;
import top.wu949.dsbr.optimizer.validation.FullVisualProbe;
import top.wu949.dsbr.optimizer.validation.MixedWingProbe;

/** Test-only fixed projection after pack camera hooks; applied identically to both versions. */
@Mixin(value = Camera.class, priority = 100)
abstract class FixedCameraMixin {
    @Shadow protected abstract void setRotation(float yaw, float pitch);
    @Shadow protected abstract void setPosition(double x, double y, double z);
    @Inject(method = "setup", at = @At("RETURN"))
    private void dsbrValidation$camera(BlockGetter level, Entity entity, boolean detached, boolean mirrored, float partial, CallbackInfo ci) {
        if ((Object)this != net.minecraft.client.Minecraft.getInstance().gameRenderer.getMainCamera()) return;
        var visual = FullVisualProbe.view();
        var mixed = MixedWingProbe.view();
        if (visual != null) {
            setPosition(visual.x(), visual.y(), visual.z());
            setRotation(visual.yaw(), visual.pitch());
        } else if (mixed != null) {
            setPosition(mixed.x(), mixed.y(), mixed.z());
            setRotation(mixed.yaw(), mixed.pitch());
        } else if (top.wu949.dsbr.optimizer.validation.LowEndRuntimeProbe.fixedCamera()) { setPosition(0, -55, top.wu949.dsbr.optimizer.validation.LowEndRuntimeProbe.farCamera()?60:20); setRotation(180, 12); }
        else if (SingleRoundProbe.fixedCamera()) { setPosition(0, -55, 20); setRotation(180, 12); }
        else if (top.wu949.dsbr.optimizer.validation.LowEndSceneProbe.fixedCamera() || Alpha5SceneProbe.fixedCamera() || NpcSmokeProbe.fixedCamera() || ReloadTextureProbe.fixedCamera()) { setPosition(0, -52, 36); setRotation(180, 13); }
    }
}
