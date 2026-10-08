package mov.movblock.bootstrap;

import net.fabricmc.loader.api.ModContainer;

import java.lang.reflect.Field;
import java.net.URI;
import java.nio.file.FileSystem;
import java.nio.file.FileSystemAlreadyExistsException;
import java.nio.file.FileSystems;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Keeps resource-pack roots and class-tweaker lookup consistent with the replacement classpath. */
public final class ModRootInstaller {
    @SuppressWarnings("unchecked")
    public void install(Collection<ModContainer> mods, Map<Path, Path> replacements)
            throws Exception {
        Set<Path> seen = new HashSet<>();
        List<RootUpdate> updates = new ArrayList<>();
        for (ModContainer mod : mods) {
            if (!mod.getClass().getName().equals("net.fabricmc.loader.impl.ModContainerImpl")) {
                throw new IllegalStateException(
                        "Unsupported Fabric mod container: " + mod.getClass().getName());
            }
            var pathsField = KnotClasspathInstaller.field(mod.getClass(), "codeSourcePaths");
            List<Path> original = (List<Path>) pathsField.get(mod);
            List<Path> next = new ArrayList<>();
            boolean changed = false;
            for (Path path : original) {
                Path normalized = path.toAbsolutePath().normalize();
                Path replacement = replacements.get(normalized);
                next.add(replacement == null ? path : replacement);
                if (replacement != null) {
                    seen.add(normalized);
                    changed = true;
                }
            }
            if (!changed) {
                continue;
            }
            List<Path> roots = new ArrayList<>();
            for (Path path : next) {
                if (Files.isDirectory(path)) {
                    roots.add(path);
                } else {
                    URI uri = URI.create("jar:" + path.toUri());
                    FileSystem fs;
                    // Loader keeps these paths for later reads, so the jar filesystem must stay
                    // open.
                    try {
                        fs = FileSystems.newFileSystem(uri, Map.of());
                    } catch (FileSystemAlreadyExistsException _) {
                        fs = FileSystems.getFileSystem(uri);
                    }
                    roots.add(fs.getPath("/"));
                }
            }
            updates.add(
                    new RootUpdate(
                            mod,
                            pathsField,
                            KnotClasspathInstaller.field(mod.getClass(), "roots"),
                            List.copyOf(next),
                            List.copyOf(roots)));
        }
        if (!seen.equals(replacements.keySet())) {
            throw new IllegalStateException(
                    "Not every migrated jar belongs to a discovered Fabric mod");
        }
        for (var update : updates) {
            update.pathsField().set(update.mod(), update.paths());
            update.rootsField().set(update.mod(), update.roots());
        }
    }

    private record RootUpdate(
            ModContainer mod,
            Field pathsField,
            Field rootsField,
            List<Path> paths,
            List<Path> roots) {}
}
