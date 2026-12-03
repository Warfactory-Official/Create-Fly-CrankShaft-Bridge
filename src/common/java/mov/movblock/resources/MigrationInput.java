package mov.movblock.resources;

import java.io.IOException;
import java.util.Map;

/** An indexed mod source. Class bodies are read only when migration needs them. */
public interface MigrationInput extends ArchiveInput {
    default byte[] rewriteResource(String name, byte[] bytes) {
        return bytes;
    }

    Map<String, Object> metadata() throws IOException;

    default boolean adapted() {
        return false;
    }
}
