package mov.movblock.runtime.resource.mixin;

import mov.movblock.runtime.resource.BridgePackResources;
import net.minecraft.server.packs.metadata.MetadataSectionType;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.io.IOException;

@Pseudo
@Mixin(targets = "net.fabricmc.fabric.impl.resource.pack.ModNioPackResources", remap = false)
abstract class FabricPackMetadataMixin implements BridgePackResources.MetadataView {
    @Inject(method = "getMetadataSection", at = @At("HEAD"), cancellable = true)
    private <T> void fixAddonMetadata(
            MetadataSectionType<T> type, CallbackInfoReturnable<T> callback) throws IOException {
        var metadata = BridgePackResources.patchedMetadata(this);
        if (metadata != null) callback.setReturnValue(metadata.getSection(type).orElse(null));
    }
}
