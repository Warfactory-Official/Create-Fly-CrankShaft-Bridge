package mov.movblock.resources;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

class MigrationCacheTest {
    @TempDir Path directory;

    @Test
    void reusesExactContentWithoutRewritingAndInvalidatesInputsAndTarget() throws Exception {
        Path input = Files.writeString(directory.resolve("input.jar"), "input");
        Path target = Files.writeString(directory.resolve("target.jar"), "target");
        Path cache = Files.createDirectory(directory.resolve("cache"));
        Path output = Files.writeString(cache.resolve("replacement.jar"), "emitted");
        var result = new JarMigration.Result(Map.of(input, output), 7, 11);
        MigrationCache first = new MigrationCache(List.of(input), target, cache);
        assertNull(first.load());
        first.save(result);
        var modified = Files.getLastModifiedTime(output);
        assertEquals(result, new MigrationCache(List.of(input), target, cache).load());
        assertEquals(modified, Files.getLastModifiedTime(output));
        Files.writeString(input, "new input");
        assertNull(new MigrationCache(List.of(input), target, cache).load());
        Files.writeString(input, "input");
        Files.writeString(target, "new target");
        assertNull(new MigrationCache(List.of(input), target, cache).load());
    }

    @Test
    void rejectsMissingOrCorruptedArtifactsInsteadOfTrustingTheFilename() throws Exception {
        Path input = Files.writeString(directory.resolve("input.jar"), "input");
        Path target = Files.writeString(directory.resolve("target.jar"), "target");
        Path cache = Files.createDirectory(directory.resolve("cache"));
        Path output = Files.writeString(cache.resolve("replacement.jar"), "emitted");
        MigrationCache migration = new MigrationCache(List.of(input), target, cache);
        migration.save(new JarMigration.Result(Map.of(input, output), 7, 11));
        Files.writeString(output, "corrupt");
        assertThrows(IOException.class, migration::load);
        Files.delete(output);
        assertThrows(IOException.class, migration::load);
    }
}
