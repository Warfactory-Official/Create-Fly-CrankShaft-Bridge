package mov.movblock.resources;

import static mov.movblock.resources.ContentHash.sha256;
import static mov.movblock.resources.ContentHash.text;

import mov.movblock.bytecode.InstanceMigrationCompiler;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.commons.ClassRemapper;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.analysis.Analyzer;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Properties;

/** Content-validated reuse of a complete migration for one exact input/compiler graph. */
final class MigrationCache {
    private final List<Path> inputs;
    private final Path directory;
    private final Path manifest;
    private final String key;

    MigrationCache(List<Path> inputs, Path target, Path directory) throws IOException {
        this.inputs = inputs.stream().map(path -> path.toAbsolutePath().normalize()).toList();
        this.directory = directory.toAbsolutePath().normalize();
        MessageDigest digest = sha256();
        text(digest, "migration-cache-v2");
        text(digest, Runtime.version().toString());
        for (Class<?> compiler :
                List.of(
                        JarMigration.class,
                        InstanceMigrationCompiler.class,
                        ClassReader.class,
                        ClassNode.class,
                        ClassRemapper.class,
                        Analyzer.class)) {
            Path location;
            try {
                location =
                        Path.of(
                                compiler.getProtectionDomain()
                                        .getCodeSource()
                                        .getLocation()
                                        .toURI());
            } catch (Exception exception) {
                throw new IOException(
                        "Cannot identify migration compiler: " + compiler.getName(), exception);
            }
            text(digest, compiler.getName());
            if (Files.isDirectory(location)) {
                try (var files = Files.walk(location)) {
                    for (Path file : files.filter(Files::isRegularFile).sorted().toList()) {
                        text(digest, location.relativize(file).toString());
                        text(digest, ContentHash.file(file));
                    }
                }
            } else text(digest, ContentHash.file(location));
        }
        for (Path input : this.inputs) {
            text(digest, input.toString());
            text(digest, ContentHash.file(input));
        }
        text(digest, target.toAbsolutePath().normalize().toString());
        text(digest, ContentHash.file(target));
        key = HexFormat.of().formatHex(digest.digest());
        manifest = this.directory.resolve("migration-cache-" + key + ".properties");
    }

    JarMigration.Result load() throws IOException {
        if (!Files.exists(manifest)) return null;
        Properties properties = new Properties();
        try (var in = Files.newInputStream(manifest)) {
            properties.load(in);
        }
        try {
            if (Integer.parseInt(properties.getProperty("outputs")) != inputs.size())
                throw new IllegalArgumentException("Output count differs");
            LinkedHashMap<Path, Path> replacements = new LinkedHashMap<>();
            for (int i = 0; i < inputs.size(); i++) {
                if (!inputs.get(i).toString().equals(properties.getProperty("source." + i)))
                    throw new IllegalArgumentException("Input path differs");
                Path output = validated(properties, "output." + i);
                replacements.put(inputs.get(i), output);
            }
            int classes = Integer.parseInt(properties.getProperty("classes"));
            int resources = Integer.parseInt(properties.getProperty("resources"));
            if (classes < 0 || resources < 0)
                throw new IllegalArgumentException("Invalid result counts");
            return new JarMigration.Result(replacements, classes, resources);
        } catch (IOException | RuntimeException exception) {
            throw new IOException(
                    "Invalid migration cache entry; remove " + manifest + " to regenerate",
                    exception);
        }
    }

    void save(JarMigration.Result result) throws IOException {
        Properties properties = new Properties();
        properties.setProperty("outputs", "" + inputs.size());
        properties.setProperty("classes", "" + result.classes());
        properties.setProperty("resources", "" + result.resources());
        for (int i = 0; i < inputs.size(); i++) {
            properties.setProperty("source." + i, inputs.get(i).toString());
            Path output = result.replacements().get(inputs.get(i));
            record(properties, "output." + i, output);
        }
        Path temporary = Files.createTempFile(directory, "migration-cache-", ".tmp");
        try {
            try (var out = Files.newOutputStream(temporary)) {
                properties.store(out, "Complete validated migration");
            }
            Files.move(
                    temporary,
                    manifest,
                    StandardCopyOption.REPLACE_EXISTING,
                    StandardCopyOption.ATOMIC_MOVE);
        } finally {
            Files.deleteIfExists(temporary);
        }
    }

    private void record(Properties properties, String field, Path path) throws IOException {
        properties.setProperty(field, path.getFileName().toString());
        properties.setProperty(field + ".sha256", ContentHash.file(path));
    }

    private Path validated(Properties properties, String field) throws IOException {
        String filename = properties.getProperty(field);
        Path path = directory.resolve(filename).normalize();
        if (!path.getParent().equals(directory)
                || !Files.isRegularFile(path)
                || !ContentHash.file(path).equals(properties.getProperty(field + ".sha256"))) {
            throw new IOException("Missing or changed cached artifact: " + path);
        }
        return path;
    }
}
