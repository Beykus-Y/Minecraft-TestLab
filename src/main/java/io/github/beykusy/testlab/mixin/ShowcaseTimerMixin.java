package io.github.beykusy.testlab.mixin;

import io.github.beykusy.testlab.ShowcaseClock;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyVariable;

// Optional target for the no-Iris baseline. ShowcaseClock validates the actual
// hook, timer and render counts before accepting any NOISE capture.
@Pseudo
@Mixin(targets="net.irisshaders.iris.uniforms.SystemTimeUniforms$Timer",remap=false)
abstract class ShowcaseTimerMixin {
    @ModifyVariable(method="beginFrame(J)V",at=@At("HEAD"),argsOnly=true,ordinal=0,remap=false)
    private long testlab$showcaseTime(long wallNanos) {
        return ShowcaseClock.frameStart(wallNanos);
    }
}
