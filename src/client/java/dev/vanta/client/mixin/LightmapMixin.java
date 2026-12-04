package dev.vanta.client.mixin;

import dev.vanta.client.VantaClient;
import net.minecraft.client.renderer.LightmapRenderStateExtractor;
import net.minecraft.client.renderer.state.LightmapRenderState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(LightmapRenderStateExtractor.class)
public class LightmapMixin {
    @Inject(method = "extract", at = @At("TAIL"))
    private void vanta$fullbright(LightmapRenderState state, float partialTick, CallbackInfo info) {
        if (VantaClient.enabled("fullbright")) state.ambientColor = LightmapRenderStateExtractor.WHITE;
    }
}
