package mov.movblock.resources;

import java.io.ByteArrayInputStream;
import java.io.Closeable;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Path;
import java.util.Set;

/** Original archive entries with an immutable name index and explicit stream ownership. */
public interface ArchiveInput extends Closeable {
    Path path();

    Set<String> entries();

    byte[] read(String name) throws IOException;

    default InputStream open(String name) throws IOException {
        return new ByteArrayInputStream(read(name));
    }

    @Override
    void close() throws IOException;
}
