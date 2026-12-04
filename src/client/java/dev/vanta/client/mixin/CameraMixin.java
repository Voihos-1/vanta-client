package dev.vanta.client.mixin;

import dev.vanta.client.Modules;
import dev.vanta.client.VantaClient;
import net.minecraft.client.Camera;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(Camera.class)
public class CameraMixin {
    @Inject(method = "calculateFov", at = @At("RETURN"), cancellable = true)
    private void vanta$zoom(float partialTick, CallbackInfoReturnable<Float> info) {
        if (VantaClient.enabled("zoom") && VantaClient.zoomKey.isDown()) {
            info.setReturnValue(info.getReturnValueF() / Modules.zoomFactor.get().floatValue());
        }
    }
}
