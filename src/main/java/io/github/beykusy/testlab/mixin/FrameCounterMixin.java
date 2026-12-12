package io.github.beykusy.testlab.mixin;

import io.github.beykusy.testlab.SceneCapture;

import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.GameRenderer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(GameRenderer.class)
abstract class FrameCounterMixin {
    @Inject(method = "render()V", at = @At("RETURN"))
    private void testlab$rendered(CallbackInfo ci) {
        Minecraft client = Minecraft.getInstance();
        if (client.level != null && client.gui.screen() == null) {
            SceneCapture.onRenderedFrame();
        }
    }
}
