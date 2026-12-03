package mov.movblock.resources;

import mov.movblock.bytecode.ClassIndex;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.ZipInputStream;

/** The packaged native API includes the modules declared in the target mod's jar metadata. */
public final class TargetInputs {
    private TargetInputs() {}

    public static void read(ClassIndex classes, ArchiveInput input) throws IOException {
        var entries = input.entries();
        for (String name :
                entries.stream()
                        .filter(
                                name ->
                                        name.endsWith(".class")
                                                && !name.startsWith("META-INF/versions/"))
                        .sorted()
                        .toList()) {
            classes.add(input.read(name), input.path() + "!" + name);
        }
        String metadataPath =
                entries.contains("fabric.mod.json")
                        ? "fabric.mod.json"
                        : "META-INF/jarjar/metadata.json";
        if (!entries.contains(metadataPath)) return;
        var metadata =
                (Map<?, ?>)
                        MetadataJson.read(
                                new String(input.read(metadataPath), StandardCharsets.UTF_8));
        for (Object value : jars(metadata)) {
            String path = nestedPath(value);
            nested(classes, input.open(path), input.path() + "!" + path);
        }
    }

    private static void nested(ClassIndex classes, InputStream stream, String origin)
            throws IOException {
        Map<String, byte[]> children = new LinkedHashMap<>();
        Map<?, ?> metadata = Map.of();
        try (ZipInputStream jar = new ZipInputStream(stream)) {
            for (var entry = jar.getNextEntry(); entry != null; entry = jar.getNextEntry()) {
                String name = entry.getName();
                if (name.endsWith(".class") && !name.startsWith("META-INF/versions/")) {
                    classes.add(jar.readAllBytes(), origin + "!" + name);
                } else if (name.equals("fabric.mod.json")
                        || name.equals("META-INF/jarjar/metadata.json")) {
                    metadata =
                            (Map<?, ?>)
                                    MetadataJson.read(
                                            new String(jar.readAllBytes(), StandardCharsets.UTF_8));
                } else if (name.endsWith(".jar")) {
                    children.put(name, jar.readAllBytes());
                }
            }
        }
        for (Object value : jars(metadata)) {
            String path = nestedPath(value);
            nested(classes, new ByteArrayInputStream(children.get(path)), origin + "!" + path);
        }
    }

    private static String nestedPath(Object value) {
        Map<?, ?> entry = (Map<?, ?>) value;
        return (String) entry.get(entry.containsKey("file") ? "file" : "path");
    }

    private static List<?> jars(Map<?, ?> metadata) {
        Object value = metadata.get("jars");
        return value == null ? List.of() : (List<?>) value;
    }
}
