package mov.movblock.resources;

import mov.movblock.bytecode.ClassIndex;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.ZipFile;
import java.util.zip.ZipInputStream;

/** The packaged native API includes the modules declared in the target mod's jar metadata. */
public final class TargetInputs {
    private TargetInputs() {}

    public static void read(ClassIndex classes, Path target) throws IOException {
        classes.read(target);
        try (ZipFile jar = new ZipFile(target.toFile())) {
            String metadataPath =
                    jar.getEntry("fabric.mod.json") != null
                            ? "fabric.mod.json"
                            : "META-INF/jarjar/metadata.json";
            if (jar.getEntry(metadataPath) == null) return;
            Map<?, ?> metadata;
            try (var stream = jar.getInputStream(jar.getEntry(metadataPath))) {
                metadata =
                        (Map<?, ?>)
                                MetadataJson.read(
                                        new String(stream.readAllBytes(), StandardCharsets.UTF_8));
            }
            for (Object value : jars(metadata)) {
                String path = nestedPath(value);
                try (var stream = jar.getInputStream(jar.getEntry(path))) {
                    nested(classes, stream.readAllBytes(), target + "!" + path);
                }
            }
        }
    }

    private static void nested(ClassIndex classes, byte[] bytes, String origin) throws IOException {
        Map<String, byte[]> children = new LinkedHashMap<>();
        Map<?, ?> metadata = Map.of();
        try (ZipInputStream jar = new ZipInputStream(new ByteArrayInputStream(bytes))) {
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
            nested(classes, children.get(path), origin + "!" + path);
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
