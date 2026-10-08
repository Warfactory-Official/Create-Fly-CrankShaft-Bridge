package mov.movblock.bootstrap;

import static org.junit.jupiter.api.Assertions.assertEquals;

import net.fabricmc.loader.api.ModContainer;
import net.fabricmc.loader.impl.discovery.ModCandidateImpl;
import net.fabricmc.loader.impl.metadata.DependencyOverrides;
import net.fabricmc.loader.impl.metadata.LoaderModMetadata;
import net.fabricmc.loader.impl.metadata.ModMetadataParser;
import net.fabricmc.loader.impl.metadata.VersionOverrides;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.ByteArrayInputStream;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileSystems;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

class ModRootInstallerTest {
    @TempDir Path directory;

    @Test
    void classTweakersAndResourceRootsFollowReplacementJars() throws Exception {
        Path original = jar("original.jar", "original");
        Path replacement = jar("replacement.jar", "replacement");
        ModContainer container = container(original);
        assertEquals(
                "original",
                Files.readString(container.findPath("sample.classtweaker").orElseThrow()));
        try {
            new ModRootInstaller().install(List.of(container), Map.of(original, replacement));
            assertEquals(
                    "replacement",
                    Files.readString(container.findPath("sample.classtweaker").orElseThrow()));
            assertEquals(
                    List.of(replacement),
                    KnotClasspathInstaller.field(container.getClass(), "codeSourcePaths")
                            .get(container));
        } finally {
            for (Path root : container.getRootPaths()) {
                root.getFileSystem().close();
            }
            var uri = URI.create("jar:" + original.toUri());
            FileSystems.getFileSystem(uri).close();
        }
    }

    private ModContainer container(Path path) throws Exception {
        String json =
                "{\"schemaVersion\":1,\"id\":\"sample\",\"version\":\"1.0.0\",\"accessWidener\":\"sample.classtweaker\"}";
        var metadata =
                ModMetadataParser.parseMetadata(
                        new ByteArrayInputStream(json.getBytes(StandardCharsets.UTF_8)),
                        path.toString(),
                        List.of(),
                        new VersionOverrides(),
                        new DependencyOverrides(directory),
                        false);
        var factory =
                ModCandidateImpl.class.getDeclaredMethod(
                        "createPlain",
                        List.class,
                        LoaderModMetadata.class,
                        boolean.class,
                        Collection.class);
        factory.setAccessible(true);
        Object candidate = factory.invoke(null, List.of(path), metadata, false, List.of());
        return (ModContainer)
                Class.forName("net.fabricmc.loader.impl.ModContainerImpl")
                        .getConstructor(ModCandidateImpl.class)
                        .newInstance(candidate);
    }

    private Path jar(String name, String contents) throws Exception {
        Path path = directory.resolve(name).toAbsolutePath();
        try (ZipOutputStream stream = new ZipOutputStream(Files.newOutputStream(path))) {
            stream.putNextEntry(new ZipEntry("sample.classtweaker"));
            stream.write(contents.getBytes(StandardCharsets.UTF_8));
            stream.closeEntry();
        }
        return path;
    }
}
