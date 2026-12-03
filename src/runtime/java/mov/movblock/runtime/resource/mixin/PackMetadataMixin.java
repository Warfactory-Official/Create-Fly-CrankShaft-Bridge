package mov.movblock.runtime.resource.mixin;

import mov.movblock.runtime.resource.BridgePackResources;
import net.minecraft.server.packs.metadata.MetadataSectionType;
import net.minecraft.server.packs.resources.ResourceMetadata;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.io.IOException;

@Pseudo
@Mixin(
        targets = {
            "net.minecraft.server.packs.AbstractPackResources",
            "net.minecraft.server.packs.AbstractPackMetadataResources"
        },
        remap = false)
abstract class PackMetadataMixin implements BridgePackResources.MetadataView {
    @Shadow private ResourceMetadata metadata;

    @Inject(method = "getMetadataSection", at = @At("HEAD"))
    private <T> void fixAddonMetadata(
            MetadataSectionType<T> type, CallbackInfoReturnable<T> callback) throws IOException {
        if (metadata == null) metadata = BridgePackResources.patchedMetadata(this);
    }
}
