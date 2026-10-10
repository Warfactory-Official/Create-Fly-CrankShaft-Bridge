package mov.movblock.bootstrap;

import net.fabricmc.loader.api.ModContainer;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

public final class ModInputs {
    public record Inputs(List<Path> mods, Path create, Path crankshaft) {
        public Inputs {
            mods = List.copyOf(mods);
        }
    }

    @SuppressWarnings("unchecked")
    public Inputs discover(Collection<ModContainer> mods) throws Exception {
        Set<Path> jars = new LinkedHashSet<>();
        Path crankshaft = null;
        Path create = null;
        for (ModContainer mod : mods) {
            String id = mod.getMetadata().getId();
            if (id.equals("fabricloader")
                    || id.equals("create_crankshaft_bridge")
                    || mod.getMetadata().getType().equals("builtin")) {
                continue;
            }
            List<Path> paths =
                    (List<Path>)
                            KnotClasspathInstaller.field(mod.getClass(), "codeSourcePaths")
                                    .get(mod);
            for (Path path : paths) {
                path = path.toAbsolutePath().normalize();
                if (!Files.isRegularFile(path)) {
                    throw new IllegalStateException(
                            "Early migration currently requires packaged mod jars: " + path);
                }
                if (id.equals("crankshaft")) {
                    if (crankshaft != null) {
                        throw new IllegalStateException("CrankShaft has multiple code sources");
                    }
                    crankshaft = path;
                } else {
                    jars.add(path);
                    if (id.equals("create")) create = path;
                }
            }
        }
        if (crankshaft == null || create == null) {
            throw new IllegalStateException("Missing original Create Fly or CrankShaft inputs");
        }
        return new Inputs(List.copyOf(jars), create, crankshaft);
    }
}
