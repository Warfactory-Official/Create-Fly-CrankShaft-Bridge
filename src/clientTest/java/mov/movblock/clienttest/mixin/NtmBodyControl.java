package mov.movblock.clienttest.mixin;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Pseudo
@Mixin(targets = "com.hbm.client.model.SectionGeometry$Snapshot", remap = false)
public class NtmBodyControl {
    @Inject(method = "emit", at = @At("HEAD"), cancellable = true)
    private void bridge$omitBody(CallbackInfo ci) {
        if (Boolean.getBoolean("bridge.clientTest.omitNtmBodies")) {
            ci.cancel();
        }
    }
}
