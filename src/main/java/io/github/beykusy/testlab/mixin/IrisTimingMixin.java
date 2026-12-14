package io.github.beykusy.testlab.mixin;

import io.github.beykusy.testlab.Hardware;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Pseudo
@Mixin(targets="net.irisshaders.iris.Iris",remap=false)
abstract class IrisTimingMixin {
    @Inject(method="loadShaderpack",at=@At("HEAD"))
    private static void testlab$load(CallbackInfo ci) {
        if (Hardware.ENABLED) Hardware.beginLoad();
    }
    @Inject(method="loadShaderpack",at=@At("RETURN"))
    private static void testlab$loaded(CallbackInfo ci) {
        if (Hardware.ENABLED) Hardware.endLoad();
    }
    @Inject(method="createPipeline",at=@At("HEAD"))
    private static void testlab$compile(CallbackInfoReturnable<Object> ci) {
        if (Hardware.ENABLED) Hardware.beginPipeline();
    }
    @Inject(method="createPipeline",at=@At("RETURN"))
    private static void testlab$compiled(CallbackInfoReturnable<Object> ci) {
        if (Hardware.ENABLED) Hardware.endPipeline();
    }
}
