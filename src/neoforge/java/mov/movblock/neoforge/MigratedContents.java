package mov.movblock.neoforge;

import mov.movblock.resources.DemandMigration;
import mov.movblock.resources.MigrationFileSystem;
import net.neoforged.fml.jarcontents.JarContents;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.net.URI;
import java.nio.file.FileSystem;
import java.nio.file.FileSystems;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/**
 * FML requires its own JarContents implementations. A sparse index supplies paths while all reads
 * pass through the migration view before scanning, Mixin, and class definition.
 */
final class MigratedContents implements MigrationFileSystem.ResourceView, AutoCloseable {
    final NeoForgeInput input;
    final JarContents contents;
    private final FileSystem index;
    private final FileSystem view;
    private final Path root;

    MigratedContents(NeoForgeInput input) throws IOException {
        this.input = input;
        Path skeleton = Files.createTempFile(NeoForgeBridge.cacheDirectory(), "index-", ".jar");
        try (var output = new ZipOutputStream(Files.newOutputStream(skeleton))) {
            for (String name : input.exported.keySet()) {
                output.putNextEntry(new ZipEntry(input.path().getFileName() + "/" + name));
                output.closeEntry();
            }
        }
        index = FileSystems.newFileSystem(skeleton);
        root = index.getPath("/" + input.path().getFileName());
        Path viewed = MigrationFileSystem.root(root, this);
        view = viewed.getFileSystem();
        try {
            contents = JarContents.ofPath(viewed);
        } catch (IOException | RuntimeException failure) {
            try (view;
                    index) {
                // Release the sparse index if FML cannot construct its content adapter.
            } catch (IOException closing) {
                failure.addSuppressed(closing);
            }
            throw failure;
        }
    }

    private DemandMigration.Source source() throws IOException {
        return NeoForgeBridge.migration().source(input.path());
    }

    @Override
    public boolean visible(String name) {
        if (!name.startsWith("assets/flywheel/")) return true;
        try {
            return source().visible(name);
        } catch (IOException exception) {
            throw new UncheckedIOException(exception);
        }
    }

    @Override
    public InputStream open(String name) throws IOException {
        if (input.overrides.containsKey(name)
                && !name.equals("create_crankshaft_bridge.adapted.mixins.json"))
            return new ByteArrayInputStream(input.overrides.get(name));
        if (name.equals(NeoForgeInput.TOML)
                || name.equals(NeoForgeInput.JARJAR)
                || name.equals("META-INF/MANIFEST.MF")
                || name.endsWith(".jar")) return input.resources.get(name).open();
        DemandMigration.Source source = source();
        if (!source.exists(name)) throw new java.nio.file.NoSuchFileException(name);
        return source.open(name);
    }

    @Override
    public URI origin(Path root) {
        return input.original.getPrimaryPath().toUri();
    }

    @Override
    public void close() throws IOException {
        try (var original = input.original;
                input;
                index;
                view) {
            // Close in reverse acquisition order, retaining failures from every resource.
        }
    }
}
