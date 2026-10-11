package mov.movblock.bootstrap;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.InputStream;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

class UrlClassPathSwapTest {
    @TempDir Path directory;

    @Test
    void closesTheRetiredPathAndKeepsThePublishedPathUsableWithoutASubclassConstructor()
            throws Exception {
        Path old = jar("old.jar", "old.txt", "old");
        Path replacement = jar("new.jar", "new.txt", "new");
        URL[] next = {replacement.toUri().toURL()};
        try (var loader = new ResourceLoader(old.toUri().toURL(), null)) {
            assertNotNull(loader.findResource("old.txt"));
            UrlClassPathSwap.replace(loader, next);
            assertArrayEquals(next, loader.getURLs());
            assertNull(loader.findResource("old.txt"));
            Files.delete(old);
            try (InputStream stream = loader.getResourceAsStream("new.txt")) {
                assertEquals("new", new String(stream.readAllBytes(), StandardCharsets.UTF_8));
            }
        }
        Files.delete(replacement);
    }

    private static final class ResourceLoader extends URLClassLoader {
        private ResourceLoader(URL url, ClassLoader parent) {
            super(new URL[] {url}, parent);
        }
    }

    private Path jar(String filename, String entry, String contents) throws Exception {
        Path path = directory.resolve(filename);
        try (var jar = new ZipOutputStream(Files.newOutputStream(path))) {
            jar.putNextEntry(new ZipEntry(entry));
            jar.write(contents.getBytes(StandardCharsets.UTF_8));
        }
        return path;
    }
}
