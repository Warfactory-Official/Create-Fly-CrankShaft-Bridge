package mov.movblock.bytecode;

import mov.movblock.resources.MetadataJson;
import org.objectweb.asm.ClassReader;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/** Reads development class directories as well as packaged mod archives. */
public final class ClassInputs {
    private ClassInputs() {}

    public static Map<String, String> read(ClassIndex classes, Path source) throws IOException {
        if (!Files.isDirectory(source)) {
            try (ZipFile jar = new ZipFile(source.toFile())) {
                Map<String, String> variants = screenVariants(classes, jar);
                for (var entry :
                        jar.stream()
                                .filter(
                                        e ->
                                                e.getName().endsWith(".class")
                                                        && !e.getName()
                                                                .startsWith("META-INF/versions/"))
                                .sorted(Comparator.comparing(ZipEntry::getName))
                                .toList()) {
                    try (var stream = jar.getInputStream(entry)) {
                        classes.add(
                                ScreenVariants.rewrite(stream.readAllBytes(), variants),
                                source + "!" + entry.getName());
                    }
                }
                return variants;
            }
        }
        try (var files = Files.walk(source)) {
            for (Path file :
                    files.filter(path -> path.toString().endsWith(".class")).sorted().toList()) {
                classes.add(Files.readAllBytes(file), source + "!" + source.relativize(file));
            }
        }
        return Map.of();
    }

    private static Map<String, String> screenVariants(ClassIndex classes, ZipFile jar) {
        Set<String> own =
                jar.stream()
                        .filter(
                                entry ->
                                        entry.getName().endsWith(".class")
                                                && !entry.getName()
                                                        .startsWith("META-INF/versions/"))
                        .map(entry -> entry.getName().substring(0, entry.getName().length() - 6))
                        .collect(Collectors.toSet());
        return ScreenVariants.names(
                own,
                name -> {
                    try (var stream = jar.getInputStream(jar.getEntry(name + ".class"))) {
                        return new ClassReader(stream).getSuperName();
                    } catch (IOException failure) {
                        throw new UncheckedIOException(failure);
                    }
                },
                classes.classes().keySet(),
                name -> {
                    var node = classes.classes().get(name);
                    return node == null ? null : node.superName;
                },
                () -> {
                    try (var stream = jar.getInputStream(jar.getEntry("fabric.mod.json"))) {
                        return (String)
                                ((Map<?, ?>)
                                                MetadataJson.read(
                                                        new String(
                                                                stream.readAllBytes(),
                                                                StandardCharsets.UTF_8)))
                                        .get("id");
                    } catch (IOException failure) {
                        throw new UncheckedIOException(failure);
                    }
                });
    }
}
