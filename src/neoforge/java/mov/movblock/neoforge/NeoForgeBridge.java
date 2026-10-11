package mov.movblock.neoforge;

import com.electronwill.nightconfig.core.Config;
import com.google.gson.stream.JsonReader;
import mov.movblock.resources.DemandMigration;
import mov.movblock.resources.MetadataJson;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.fml.jarcontents.JarContents;
import net.neoforged.fml.loading.FMLLoader;
import net.neoforged.fml.loading.FMLPaths;
import net.neoforged.fml.loading.moddiscovery.readers.JarModsDotTomlModFileReader;
import net.neoforged.neoforgespi.locating.IModFile;
import net.neoforged.neoforgespi.locating.IModFileReader;
import net.neoforged.neoforgespi.locating.ModFileDiscoveryAttributes;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;

/** Installs the renderer replacement before Jar-in-Jar selection and module construction. */
public final class NeoForgeBridge implements IModFileReader {
    private static final Map<JarContents, MigratedContents> views =
            new java.util.IdentityHashMap<>();
    private static Path create;
    private static Path target;
    private static Path cache;
    private static Path cacheParent;
    private static DemandMigration migration;

    static {
        Runtime.getRuntime()
                .addShutdownHook(
                        new Thread(NeoForgeBridge::close, "create-crankshaft-bridge-close"));
    }

    public NeoForgeBridge() {
        MetadataJson.useReader(JsonReader.class);
    }

    static synchronized Path cacheDirectory() throws IOException {
        if (cache == null) {
            Path parent = FMLPaths.GAMEDIR.get().resolve(".cache/create-crankshaft-bridge");
            Files.createDirectories(parent);
            cacheParent = parent.toRealPath();
            cache = Files.createTempDirectory(cacheParent, "launch-");
        }
        return cache;
    }

    @Override
    public int getPriority() {
        return HIGHEST_SYSTEM_PRIORITY + 1;
    }

    @Override
    public IModFile read(JarContents jar, ModFileDiscoveryAttributes attributes) {
        if (FMLLoader.getCurrent().getDist() != Dist.CLIENT
                || !jar.containsFile(NeoForgeInput.TOML)) return null;
        try {
            Config config = NeoForgeInput.parse(jar);
            List<Config> mods = config.getOrElse("mods", List.of());
            List<String> ids = mods.stream().map(mod -> mod.<String>get("modId")).toList();
            if (ids.contains("crankshaft")) {
                target = jar.getPrimaryPath();
                return null;
            }
            if (attributes.parent() != null && attributes.parent().getId().equals("crankshaft"))
                return null;
            if (ids.contains("minecraft") || ids.contains("neoforge")) return null;
            if (ids.contains("flywheel") || ids.contains("create_flywheel"))
                throw new IllegalArgumentException(
                        "Remove standalone Flywheel when using the Create: Adapted CrankShaft bridge");
            boolean adapted = ids.contains("create");
            if (adapted
                    && mods.stream()
                            .noneMatch(mod -> mod.<String>get("version").contains("adapted")))
                throw new IllegalArgumentException("The NeoForge bridge requires Create: Adapted");
            boolean nativeConsumer =
                    attributes.parent() != null && attributes.parent().getId().equals("crankshaft");
            Config dependencies = config.getOrElse("dependencies", Config.inMemory());
            for (Object value : dependencies.valueMap().values())
                for (Config dependency : (List<Config>) value)
                    nativeConsumer |= "crankshaft".equals(dependency.get("modId"));
            NeoForgeInput input = new NeoForgeInput(jar, config, adapted, nativeConsumer);
            if (adapted) {
                if (create != null)
                    throw new IllegalArgumentException("Multiple Create: Adapted inputs");
                create = input.path();
            }
            MigratedContents view;
            try {
                view = new MigratedContents(input);
            } catch (IOException | RuntimeException failure) {
                try {
                    input.close();
                } catch (IOException closing) {
                    failure.addSuppressed(closing);
                }
                throw failure;
            }
            views.put(view.contents, view);
            return JarModsDotTomlModFileReader.createModFile(
                    view.contents, attributes.withReader(this));
        } catch (IOException exception) {
            throw new UncheckedIOException(
                    "Cannot prepare NeoForge migration: " + jar.getPrimaryPath(), exception);
        }
    }

    static synchronized DemandMigration migration() throws IOException {
        if (migration == null) {
            if (create == null || target == null)
                throw new IllegalStateException(
                        "The NeoForge bridge requires Create: Adapted and CrankShaft");
            var loaded = FMLLoader.getCurrent().getLoadingModList();
            List<NeoForgeInput> selected = new ArrayList<>();
            for (var file : loaded.getAllModFiles())
                if (views.containsKey(file.getContents()))
                    selected.add(views.get(file.getContents()).input);
            migration = new DemandMigration(selected, create, target);
        }
        return migration;
    }

    private static synchronized void close() {
        IOException failure = null;
        for (MigratedContents view : views.values()) {
            try {
                view.close();
            } catch (IOException closing) {
                if (failure == null) failure = closing;
                else failure.addSuppressed(closing);
            }
        }
        try {
            if (cache != null) {
                if (!cache.toAbsolutePath().normalize().getParent().equals(cacheParent))
                    throw new IllegalStateException("Invalid migration cache path: " + cache);
                try (var paths = Files.walk(cache)) {
                    for (Path path : paths.sorted(Comparator.reverseOrder()).toList()) {
                        try {
                            Files.delete(path);
                        } catch (IOException deleting) {
                            if (failure == null) failure = deleting;
                            else failure.addSuppressed(deleting);
                        }
                    }
                }
            }
        } catch (IOException walking) {
            if (failure == null) failure = walking;
            else failure.addSuppressed(walking);
        }
        if (failure != null) {
            System.getLogger(NeoForgeBridge.class.getName())
                    .log(System.Logger.Level.WARNING, "Cannot close migration resources", failure);
        }
    }
}
