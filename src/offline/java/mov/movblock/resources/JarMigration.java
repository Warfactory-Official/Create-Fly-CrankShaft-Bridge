package mov.movblock.resources;

import mov.movblock.bytecode.BatchMigrationCompiler;
import mov.movblock.bytecode.ClassIndex;
import mov.movblock.bytecode.ClassInputs;
import mov.movblock.bytecode.EngineTakeover;
import mov.movblock.bytecode.LayoutAnalyzer;
import mov.movblock.bytecode.MigrationPreparation;
import mov.movblock.bytecode.NamespaceRemapper;
import mov.movblock.bytecode.NormalizedLayouts;
import mov.movblock.bytecode.WriterAnalyzer;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import java.util.zip.ZipOutputStream;

/** Creates replacement jars without modifying any installed or supplied input. */
public final class JarMigration {
    private static final List<String> SUPPORT_CLASSES =
            List.of(
                    "mov/movblock/runtime/PrimitiveTransforms",
                    "mov/movblock/runtime/BorrowedArguments",
                    "mov/movblock/runtime/BorrowedArguments$Verifier",
                    "mov/movblock/runtime/BorrowedArguments$1");

    public record Result(Map<Path, Path> replacements, int classes, int resources) {
        public Result {
            replacements = Map.copyOf(replacements);
        }
    }

    public Result compile(List<Path> inputs, Path target, Path directory) throws IOException {
        MigrationCache cache = new MigrationCache(inputs, target, directory);
        Result cached = cache.load();
        if (cached != null) return cached;
        ClassIndex original = new ClassIndex();
        Map<Path, Map<String, String>> inputNames = new LinkedHashMap<>();
        for (Path input : inputs) {
            inputNames.put(input.toAbsolutePath().normalize(), ClassInputs.read(original, input));
        }
        ClassIndex nativeClasses;
        Set<String> nativeResources;
        try (var nativeInputs = new NativeInputs(target)) {
            nativeClasses = nativeInputs.classes();
            nativeResources = nativeInputs.entries();
        }
        Files.createDirectories(directory);
        ClassIndex prepared = new MigrationPreparation(false).prepare(original);
        NamespaceRemapper names =
                NamespaceRemapper.forMigration(prepared, nativeClasses, false, false);
        var writers = new WriterAnalyzer(prepared).discover();
        var layouts =
                NormalizedLayouts.compile(
                        prepared, new LayoutAnalyzer().discover(prepared, writers));
        if (layouts.writers().size() != writers.size()) {
            throw new IllegalArgumentException(
                    "Some analyzed writers have no supported inline layout registration");
        }
        Map<String, byte[]> compiled = BatchMigrationCompiler.compile(prepared, layouts, names);
        validateReferences(compiled, nativeClasses);
        Map<Path, Path> replacements = new LinkedHashMap<>();
        int resourceCount = 0;
        int classCount = 0;
        for (Path input : inputs) {
            Path absolute = input.toAbsolutePath().normalize();
            if (!Files.isRegularFile(absolute)) {
                throw new IllegalArgumentException(
                        "Jar migration currently requires packaged mod inputs: " + absolute);
            }
            Map<String, byte[]> entries = new TreeMap<>();
            try (ZipFile jar = new ZipFile(absolute.toFile())) {
                var metadata = JarResources.metadata(jar);
                JarResources resources = JarResources.forJar(names, nativeResources, jar, metadata);
                for (ZipEntry entry :
                        jar.stream()
                                .filter(it -> !it.isDirectory())
                                .sorted(Comparator.comparing(ZipEntry::getName))
                                .toList()) {
                    String path = entry.getName();
                    if (path.startsWith("META-INF/versions/")) {
                        throw new IllegalArgumentException(
                                "Multi-release mod jars require version-aware migration: "
                                        + absolute);
                    }
                    if (path.matches("META-INF/[^/]+\\.(SF|RSA|DSA|EC)")) {
                        throw new IllegalArgumentException(
                                "Signed mod jars require explicit signature handling: " + absolute);
                    }
                    if (path.endsWith(".class")) {
                        String name = path.substring(0, path.length() - 6);
                        String source = inputNames.get(absolute).getOrDefault(name, name);
                        if (EngineTakeover.retired(source) || names.externalDefinition(source)) {
                            continue;
                        }
                        byte[] bytes = compiled.get(names.map(source));
                        if (bytes == null) {
                            throw new IllegalArgumentException("Missing compiled class: " + source);
                        }
                        put(entries, names.map(source) + ".class", bytes);
                        classCount++;
                    } else {
                        String destination = resources.destination(path);
                        if (destination == null) {
                            continue;
                        }
                        try (var stream = jar.getInputStream(entry)) {
                            put(
                                    entries,
                                    destination,
                                    resources.rewrite(path, stream.readAllBytes()));
                        }
                        resourceCount++;
                    }
                }
                if (metadata.get("id").equals("create")) {
                    for (String support : SUPPORT_CLASSES) {
                        try (var stream =
                                JarMigration.class.getResourceAsStream('/' + support + ".class")) {
                            put(entries, support + ".class", stream.readAllBytes());
                            classCount++;
                        }
                    }
                }
            }
            byte[] fingerprint = ContentHash.entries(entries);
            String key = HexFormat.of().formatHex(fingerprint).substring(0, 24);
            Path output = directory.resolve(key + '-' + absolute.getFileName());
            Path temporary = Files.createTempFile(directory, key + '-', ".tmp");
            try {
                try (ZipOutputStream jar = new ZipOutputStream(Files.newOutputStream(temporary))) {
                    for (var entry : entries.entrySet()) {
                        ZipEntry header = new ZipEntry(entry.getKey());
                        header.setTime(0);
                        jar.putNextEntry(header);
                        jar.write(entry.getValue());
                        jar.closeEntry();
                    }
                }
                Files.move(temporary, output, StandardCopyOption.REPLACE_EXISTING);
            } finally {
                Files.deleteIfExists(temporary);
            }
            replacements.put(absolute, output.toAbsolutePath().normalize());
        }
        Result result = new Result(replacements, classCount, resourceCount);
        cache.save(result);
        return result;
    }

    private static void put(Map<String, byte[]> entries, String name, byte[] bytes) {
        if (entries.putIfAbsent(name, bytes) != null) {
            throw new IllegalArgumentException("Two entries map to " + name);
        }
    }

    static void validateReferences(Map<String, byte[]> compiled, ClassIndex target) {
        ClassIndex emitted = new ClassIndex();
        compiled.forEach((name, bytes) -> emitted.add(bytes, "emitted:" + name));
        validateReferences(compiled, target, emitted, compiled.keySet());
    }

    static void validateReferences(
            Map<String, byte[]> compiled,
            ClassIndex target,
            ClassIndex hierarchy,
            Set<String> available) {
        new GeneratedClassValidator(target, hierarchy, available, Set.of()).validate(compiled);
    }
}
