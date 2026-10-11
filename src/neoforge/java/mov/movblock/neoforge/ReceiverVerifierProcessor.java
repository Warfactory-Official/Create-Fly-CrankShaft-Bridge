package mov.movblock.neoforge;

import net.neoforged.api.distmarker.Dist;
import net.neoforged.fml.loading.FMLLoader;
import net.neoforged.neoforgespi.transformation.ClassProcessor;
import net.neoforged.neoforgespi.transformation.ClassProcessorIds;
import net.neoforged.neoforgespi.transformation.ProcessorName;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.Set;

/** The transforming game loader exists only after discovery and module scanning finish. */
public final class ReceiverVerifierProcessor implements ClassProcessor {
    private volatile boolean installed;

    @Override
    public ProcessorName name() {
        return new ProcessorName("create_crankshaft_bridge", "receiver_verifier");
    }

    @Override
    public Set<ProcessorName> runsBefore() {
        return Set.of(ClassProcessorIds.MIXIN);
    }

    @Override
    public boolean handlesClass(SelectionContext context) {
        return !installed && FMLLoader.getCurrent().getDist() == Dist.CLIENT;
    }

    @Override
    public synchronized ComputeFlags processClass(TransformationContext context) {
        if (!installed) {
            try {
                NeoForgeBridge.migration()
                        .installReceiverVerifier(FMLLoader.getCurrent().getCurrentClassLoader());
                installed = true;
            } catch (IOException exception) {
                throw new UncheckedIOException(exception);
            }
        }
        return ComputeFlags.NO_REWRITE;
    }
}
