package mov.movblock.bootstrap;

import mov.movblock.bytecode.GuiRendererRegistrations;
import mov.movblock.bytecode.NamespaceRemapper;
import mov.movblock.resources.ResourceMigration;
import net.fabricmc.loader.api.ModContainer;
import org.objectweb.asm.ClassReader;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.zip.ZipFile;

public final class ModInputs {
    public record Inputs(List<Path> consumers, Path crankshaft) {
        public Inputs {
            consumers = List.copyOf(consumers);
        }
    }

    @SuppressWarnings("unchecked")
    public Inputs discover(Collection<ModContainer> mods) throws Exception {
        List<Path> inputs = new ArrayList<>();
        Set<Path> jars = new LinkedHashSet<>();
        Path crankshaft = null;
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
                    if (id.equals("create") || requiresMigration(path)) inputs.add(path);
                }
            }
        }
        if (crankshaft == null || inputs.isEmpty()) {
            throw new IllegalStateException("Missing original Create Fly or CrankShaft inputs");
        }
        return new Inputs(closeConsumers(jars, inputs), crankshaft);
    }

    static List<Path> closeConsumers(Collection<Path> jars, Collection<Path> direct)
            throws Exception {
        Map<Path, Map<String, List<String>>> parents = new LinkedHashMap<>();
        Set<Path> selected = new LinkedHashSet<>(direct);
        Set<String> migrated = new HashSet<>();
        byte[] internal = NamespaceRemapper.EMBEDDED.getBytes(StandardCharsets.UTF_8);
        byte[] binary =
                NamespaceRemapper.EMBEDDED.replace('/', '.').getBytes(StandardCharsets.UTF_8);
        for (Path path : jars) {
            Map<String, List<String>> classes = new LinkedHashMap<>();
            try (ZipFile jar = new ZipFile(path.toFile())) {
                for (var entry :
                        jar.stream()
                                .filter(
                                        entry ->
                                                entry.getName().endsWith(".class")
                                                        && !entry.getName()
                                                                .startsWith("META-INF/versions/"))
                                .toList()) {
                    try (var stream = jar.getInputStream(entry)) {
                        byte[] bytes = stream.readAllBytes();
                        ClassReader reader = new ClassReader(bytes);
                        String name = reader.getClassName();
                        List<String> bases = new ArrayList<>();
                        if (reader.getSuperName() != null) bases.add(reader.getSuperName());
                        bases.addAll(Arrays.asList(reader.getInterfaces()));
                        classes.put(name, bases);
                        if (selected.contains(path)
                                && (contains(bytes, internal) || contains(bytes, binary)))
                            migrated.add(name);
                    }
                }
            }
            parents.put(path, classes);
        }
        boolean changed;
        do {
            changed = false;
            for (Path path : jars) {
                for (var entry : parents.get(path).entrySet()) {
                    if (!migrated.contains(entry.getKey())
                            && entry.getValue().stream().anyMatch(migrated::contains)) {
                        selected.add(path);
                        migrated.add(entry.getKey());
                        changed = true;
                    }
                }
            }
        } while (changed);
        return List.copyOf(selected);
    }

    static boolean requiresMigration(Path path) throws Exception {
        byte[] internal = NamespaceRemapper.EMBEDDED.getBytes(StandardCharsets.UTF_8);
        byte[] binary =
                NamespaceRemapper.EMBEDDED.replace('/', '.').getBytes(StandardCharsets.UTF_8);
        try (ZipFile jar = new ZipFile(path.toFile())) {
            var metadataResources = ResourceMigration.metadataResources(jar);
            if (jar.getEntry(GuiRendererRegistrations.VIEWER + ".class") != null) {
                return true;
            }
            for (var entry :
                    jar.stream()
                            .filter(
                                    it ->
                                            it.getName().endsWith(".class")
                                                    || it.getName().endsWith(".json")
                                                    || metadataResources.contains(it.getName())
                                                    || it.getName()
                                                            .startsWith("META-INF/services/"))
                            .toList()) {
                try (var stream = jar.getInputStream(entry)) {
                    byte[] bytes = stream.readAllBytes();
                    if (contains(bytes, internal) || contains(bytes, binary)) {
                        return true;
                    }
                }
            }
        }
        return false;
    }

    private static boolean contains(byte[] bytes, byte[] pattern) {
        outer:
        for (int i = 0; i <= bytes.length - pattern.length; i++) {
            for (int j = 0; j < pattern.length; j++) {
                if (bytes[i + j] != pattern[j]) {
                    continue outer;
                }
            }
            return true;
        }
        return false;
    }
}
