package mov.movblock.bootstrap;

import mov.movblock.resources.DemandMigration;
import net.fabricmc.loader.impl.FabricLoaderImpl;
import net.fabricmc.loader.impl.game.patch.GameTransformer;
import net.fabricmc.loader.impl.lib.classtweaker.api.ClassTweaker;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.lang.invoke.MethodHandle;

/** Supplies migrated class definitions through Knot's existing transformation pipeline. */
final class FabricClassTransformer extends GameTransformer {
    private final GameTransformer original;
    private final DemandMigration migration;
    private final ClassTweaker tweaker;
    private final MethodHandle tweakerSetter;
    private final MixinRefmaps refmaps;
    private boolean tweakerInstalled;

    FabricClassTransformer(
            GameTransformer original,
            DemandMigration migration,
            ClassTweaker tweaker,
            MethodHandle tweakerSetter,
            MixinRefmaps refmaps) {
        this.original = original;
        this.migration = migration;
        this.tweaker = tweaker;
        this.tweakerSetter = tweakerSetter;
        this.refmaps = refmaps;
    }

    @Override
    public synchronized byte[] transform(String className) {
        if (className.startsWith("mov.movblock.bootstrap.")) return original.transform(className);
        try {
            if (!tweakerInstalled) {
                migration.beginTransforming();
                GameTransformerInstaller.write(tweakerSetter, FabricLoaderImpl.INSTANCE, tweaker);
                tweakerInstalled = true;
            }
            refmaps.install();
            byte[] patched = original.transform(className);
            return patched != null ? patched : migration.transformClass(className);
        } catch (IOException exception) {
            throw new UncheckedIOException("Cannot migrate class " + className, exception);
        } catch (ReflectiveOperationException exception) {
            throw new IllegalStateException("Cannot install Fabric migration state", exception);
        }
    }
}
