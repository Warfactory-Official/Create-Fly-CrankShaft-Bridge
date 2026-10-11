package mov.movblock.resources;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.Map;
import java.util.Set;
import java.util.jar.JarFile;
import java.util.zip.ZipFile;

final class JarInput implements MigrationInput {
    private final Path path;
    private final JarFile jar;
    private final Set<String> entries;

    JarInput(Path path) throws IOException {
        this.path = path.toAbsolutePath().normalize();
        jar = new JarFile(this.path.toFile(), true, ZipFile.OPEN_READ, Runtime.version());
        entries = Set.copyOf(jar.stream().map(entry -> entry.getName()).toList());
    }

    @Override
    public Path path() {
        return path;
    }

    @Override
    public Set<String> entries() {
        return entries;
    }

    @Override
    public InputStream open(String name) throws IOException {
        return jar.getInputStream(jar.getEntry(name));
    }

    @Override
    public byte[] read(String name) throws IOException {
        try (var stream = jar.getInputStream(jar.getEntry(name))) {
            return stream.readAllBytes();
        }
    }

    @Override
    @SuppressWarnings("unchecked")
    public Map<String, Object> metadata() throws IOException {
        return (Map<String, Object>)
                MetadataJson.read(new String(read("fabric.mod.json"), StandardCharsets.UTF_8));
    }

    @Override
    public JarFile jarFile() {
        return jar;
    }

    @Override
    public void close() throws IOException {
        jar.close();
    }
}
