package mov.movblock.resources;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Path;
import java.util.Map;
import java.util.Set;
import java.util.jar.JarFile;

/** An indexed mod source. Class bodies are read only when migration needs them. */
public interface MigrationInput extends AutoCloseable {
    Path path();

    Set<String> entries();

    byte[] read(String name) throws IOException;

    default InputStream open(String name) throws IOException {
        return new ByteArrayInputStream(read(name));
    }

    Map<String, Object> metadata() throws IOException;

    default boolean adapted() {
        return false;
    }

    default JarFile jarFile() {
        throw new UnsupportedOperationException("This source is not a Fabric jar");
    }

    @Override
    void close() throws IOException;
}
