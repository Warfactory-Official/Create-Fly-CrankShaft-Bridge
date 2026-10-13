package mov.movblock.clienttest.mixin;

import net.minecraft.client.Minecraft;
import net.minecraft.client.server.IntegratedServer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

@Mixin(IntegratedServer.class)
public class IntegratedServerTestShutdown {
    @Redirect(
            method = "halt",
            at =
                    @At(
                            value = "INVOKE",
                            target =
                                    "Lnet/minecraft/client/server/IntegratedServer;executeBlocking(Ljava/lang/Runnable;)V"))
    private void bridge$allowServerTestPhase(IntegratedServer server, Runnable task) {
        // Fabric pumps test phases during disconnect rendering, but halt first waits on a server
        // task. Let that task run without blocking the client participant at the phase barrier.
        if (server.getPlayerList().getPlayers().isEmpty()) return;
        var completion = server.submit(task);
        var phases = (ClientTestPhases) Minecraft.getInstance();
        while (!completion.isDone()) {
            if (server.isStopped()) {
                if (!server.getPlayerList().getPlayers().isEmpty())
                    throw new AssertionError("Server stopped before disconnecting its players");
                completion.cancel(false);
                return;
            }
            phases.bridge$advanceTestPhase();
        }
        completion.join();
    }
}
