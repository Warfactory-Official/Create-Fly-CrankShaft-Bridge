package mov.movblock.clienttest.mixin;

import net.minecraft.client.Minecraft;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Invoker;

@Mixin(Minecraft.class)
public interface ClientTestPhases {
    @Invoker(value = "postRunTasks", remap = false)
    void bridge$advanceTestPhase();
}
