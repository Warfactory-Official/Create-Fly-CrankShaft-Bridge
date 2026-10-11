package mov.movblock.bootstrap;

import mov.movblock.resources.DemandMigration;

import java.io.FileNotFoundException;
import java.io.IOException;
import java.io.InputStream;
import java.net.JarURLConnection;
import java.net.URI;
import java.net.URL;
import java.net.URLConnection;
import java.net.URLStreamHandler;
import java.util.jar.JarFile;

/** Keeps the original jar URL and code source while providing migrated resource streams. */
final class MigrationUrls extends URLStreamHandler {
    private final DemandMigration.Source source;
    private final String base;

    private MigrationUrls(DemandMigration.Source source) {
        this.source = source;
        base = "jar:" + source.path().toUri() + "!/";
    }

    static URL root(DemandMigration.Source source) throws IOException {
        var handler = new MigrationUrls(source);
        return URL.of(URI.create(handler.base), handler);
    }

    @Override
    protected URLConnection openConnection(URL url) throws IOException {
        return new JarURLConnection(url) {
            private String name;

            @Override
            public void connect() throws IOException {
                if (connected) return;
                String text = url.toExternalForm();
                if (!text.startsWith(base))
                    throw new IOException("Resource escaped its mod jar: " + url);
                name = URI.create("file:/" + text.substring(base.length())).getPath().substring(1);
                if (!source.exists(name)) throw new FileNotFoundException(url.toString());
                connected = true;
            }

            @Override
            public InputStream getInputStream() throws IOException {
                connect();
                return source.open(name);
            }

            @Override
            public JarFile getJarFile() throws IOException {
                connect();
                return source.jarFile();
            }
        };
    }
}
