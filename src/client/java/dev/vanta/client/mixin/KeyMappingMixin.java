package dev.vanta.client.mixin;

import com.mojang.blaze3d.platform.InputConstants;
import dev.vanta.client.VantaClient;
import net.minecraft.client.KeyMapping;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Event based, so a tap shorter than a tick is not lost. */
@Mixin(KeyMapping.class)
public class KeyMappingMixin {
    @Inject(method = "set", at = @At("HEAD"))
    private static void vanta$key(InputConstants.Key key, boolean down, CallbackInfo info) {
        VantaClient.onKey(key, down);
    }
}
