package mov.movblock.bootstrap;

import mov.movblock.resources.DemandMigration;
import net.fabricmc.loader.api.ModContainer;
import net.fabricmc.loader.impl.FabricLoaderImpl;
import net.fabricmc.loader.impl.launch.FabricLauncherBase;
import net.fabricmc.loader.impl.lib.classtweaker.api.ClassTweaker;
import net.fabricmc.loader.impl.lib.classtweaker.api.ClassTweakerReader;
import net.fabricmc.loader.impl.metadata.LoaderModMetadata;

import java.io.IOException;
import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.lang.reflect.Field;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Collection;
import java.util.Map;

/** Installs migration before Fabric class tweaks and Mixin, retaining the original mod sources. */
public final class GameTransformerInstaller {
    public void install(ClassLoader knot, Collection<ModContainer> mods, DemandMigration migration)
            throws Exception {
        Object delegate = field(knot.getClass(), "delegate").get(knot);
        if ((Boolean) field(delegate.getClass(), "transformInitialized").get(delegate))
            throw new IllegalStateException(
                    "Migration must be installed before transformer initialization");
        migration.trackDefinedClasses(FabricLauncherBase.getLauncher()::isClassLoaded);
        ClassTweaker tweaker = classTweaker(mods, migration.sources());
        var provider = FabricLoaderImpl.INSTANCE.getGameProvider();
        Field transformer = field(provider.getClass(), "transformer");
        write(
                setter(transformer),
                provider,
                new FabricClassTransformer(
                        provider.getEntrypointTransformer(),
                        migration,
                        tweaker,
                        setter(field(FabricLoaderImpl.class, "classTweaker")),
                        new MixinRefmaps(migration)));
    }

    private static ClassTweaker classTweaker(
            Collection<ModContainer> mods, Map<Path, DemandMigration.Source> sources)
            throws IOException {
        ClassTweaker tweaker = ClassTweaker.newInstance();
        ClassTweakerReader reader = ClassTweakerReader.create(tweaker);
        String namespace =
                FabricLauncherBase.getLauncher().getMappingConfiguration().getRuntimeNamespace();
        for (ModContainer mod : mods) {
            String location = ((LoaderModMetadata) mod.getMetadata()).getClassTweaker();
            if (location != null) reader.read(classTweakerBytes(mod, location, sources), namespace);
        }
        return tweaker;
    }

    private static byte[] classTweakerBytes(
            ModContainer mod, String location, Map<Path, DemandMigration.Source> sources)
            throws IOException {
        for (Path path : ModInputs.sourcePaths(mod)) {
            DemandMigration.Source source = sources.get(path.toAbsolutePath().normalize());
            if (source != null) {
                try (var input = source.open(location)) {
                    return input.readAllBytes();
                }
            }
        }
        return Files.readAllBytes(mod.findPath(location).orElseThrow());
    }

    static Field field(Class<?> type, String name) throws ReflectiveOperationException {
        Field field = type.getDeclaredField(name);
        field.setAccessible(true);
        return field;
    }

    static MethodHandle setter(Field field) throws IllegalAccessException {
        return MethodHandles.lookup()
                .unreflectSetter(field)
                .asType(MethodType.methodType(void.class, Object.class, Object.class));
    }

    static void write(MethodHandle setter, Object receiver, Object value) {
        try {
            setter.invokeExact(receiver, value);
        } catch (RuntimeException | Error failure) {
            throw failure;
        } catch (Throwable failure) {
            throw new IllegalStateException("Cannot update loader state", failure);
        }
    }
}
