package mov.movblock.runtime.resource.mixin;

import mov.movblock.runtime.resource.BridgePackResources;
import net.minecraft.server.packs.PackResources;
import net.minecraft.server.packs.resources.MultiPackResourceManager;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyVariable;

import java.io.IOException;
import java.util.List;

@Mixin(MultiPackResourceManager.class)
abstract class ResourceManagerPacksMixin {
    @ModifyVariable(method = "<init>", at = @At("HEAD"), argsOnly = true)
    private static List<PackResources> createBridgeResources(List<PackResources> packs)
            throws IOException {
        return BridgePackResources.wrap(packs);
    }
}
