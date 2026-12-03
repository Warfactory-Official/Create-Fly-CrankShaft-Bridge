package mov.movblock.runtime.resource;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import mov.movblock.resources.DemandMigration;
import net.minecraft.resources.Identifier;
import net.minecraft.server.packs.PackLocationInfo;
import net.minecraft.server.packs.PackResources;
import net.minecraft.server.packs.PackType;
import net.minecraft.server.packs.metadata.MetadataSectionType;
import net.minecraft.server.packs.resources.IoSupplier;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

class BridgePackResourcesTest {
    @TempDir Path directory;

    @Test
    void transformsSelectedPackBytesAndKeepsEachContributionInItsOriginalPosition()
            throws Exception {
        String shader = "assets/create/shaders/core/glowing_shader.vsh";
        String shared = "assets/flywheel/flywheel/shared.vert";
        String privateAsset = "assets/flywheel/addon/unique.vert";
        String tag = "data/sd/tags/block/sails.json";
        String metadata = "{\"pack\":{\"pack_format\":1,\"min_format\":2,\"max_format\":2}}";
        var createFiles =
                Map.of(
                        "fabric.mod.json",
                        "{\"id\":\"create\"}",
                        shader,
                        "in ivec2 UV2;\n// base\n",
                        shared,
                        "embedded",
                        privateAsset,
                        "unique");
        var addonFiles =
                Map.of(
                        "fabric.mod.json",
                        "{\"id\":\"mr_create_saildestroying\"}",
                        "pack.mcmeta",
                        metadata,
                        tag,
                        "{\"values\":[\"minecraft:white_wool\",\"simulated:cloth\"]}");
        Path create = jar("create.jar", createFiles);
        Path addon = jar("addon.jar", addonFiles);
        Path target = jar("target.jar", Map.of(shared, "native"));
        try (var migration = new DemandMigration(List.of(create, addon), create, target, true)) {
            BridgeResources.install(() -> migration);
            var selectedCreate =
                    new Pack(
                            "create",
                            Map.of(
                                    shader,
                                    "in ivec2 UV2;\n// selected overlay\n",
                                    shared,
                                    "embedded",
                                    privateAsset,
                                    "unique"));
            var selectedAddon = new Pack("mr_create_saildestroying", addonFiles);
            var selectedNative = new Pack("crankshaft", Map.of(shared, "selected native overlay"));
            var user = new Pack("user", Map.of(shader, "user shader"));
            List<PackResources> packs =
                    BridgePackResources.wrap(
                            List.of(selectedCreate, selectedAddon, selectedNative, user));
            try {
                assertEquals(
                        List.of("create", "mr_create_saildestroying", "crankshaft", "user"),
                        packs.stream().map(PackResources::packId).toList());
                String migratedShader =
                        read(
                                packs.get(0),
                                PackType.CLIENT_RESOURCES,
                                "create",
                                "shaders/core/glowing_shader.vsh");
                assertTrue(migratedShader.contains("in ivec2 UV1;\nin ivec2 UV2;"));
                assertTrue(migratedShader.contains("selected overlay"));
                assertEquals(
                        "selected native overlay",
                        read(
                                packs.get(0),
                                PackType.CLIENT_RESOURCES,
                                "flywheel",
                                "flywheel/shared.vert"));
                assertEquals(
                        "unique",
                        read(
                                packs.get(0),
                                PackType.CLIENT_RESOURCES,
                                "flywheel",
                                "addon/unique.vert"));
                assertEquals(
                        "user shader",
                        read(
                                packs.get(3),
                                PackType.CLIENT_RESOURCES,
                                "create",
                                "shaders/core/glowing_shader.vsh"));
                String migratedTag =
                        read(packs.get(1), PackType.SERVER_DATA, "sd", "tags/block/sails.json");
                assertTrue(migratedTag.contains("\"required\":false"));
                assertTrue(migratedTag.contains("minecraft:white_wool"));
                assertFalse(migratedTag.contains("\"replace\":true"));
                List<String> listed = new ArrayList<>();
                packs.getFirst()
                        .listResources(
                                PackType.CLIENT_RESOURCES,
                                "flywheel",
                                "flywheel",
                                (id, stream) -> listed.add(id.toString()));
                assertEquals(List.of("flywheel:flywheel/shared.vert"), listed);
                try (var stream = packs.get(1).getRootResource("pack.mcmeta").get()) {
                    assertTrue(
                            new String(stream.readAllBytes(), StandardCharsets.UTF_8)
                                    .contains("\"pack_format\":2"));
                }
            } finally {
                packs.forEach(PackResources::close);
            }
        }
    }

    private static String read(PackResources pack, PackType type, String namespace, String path)
            throws Exception {
        try (var stream =
                pack.getResource(type, Identifier.fromNamespaceAndPath(namespace, path)).get()) {
            return new String(stream.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    private Path jar(String name, Map<String, String> files) throws Exception {
        Path path = directory.resolve(name);
        try (var jar = new ZipOutputStream(Files.newOutputStream(path))) {
            for (var entry : files.entrySet()) {
                jar.putNextEntry(new ZipEntry(entry.getKey()));
                jar.write(entry.getValue().getBytes(StandardCharsets.UTF_8));
                jar.closeEntry();
            }
        }
        return path.toAbsolutePath().normalize();
    }

    private record Pack(String id, Map<String, String> files) implements PackResources {
        @Override
        public IoSupplier<InputStream> getRootResource(String... path) {
            String content = files.get(String.join("/", path));
            return content == null
                    ? null
                    : () -> new ByteArrayInputStream(content.getBytes(StandardCharsets.UTF_8));
        }

        @Override
        public IoSupplier<InputStream> getResource(PackType type, Identifier location) {
            return getRootResource(
                    type.getDirectory(), location.getNamespace(), location.getPath());
        }

        @Override
        public void listResources(
                PackType type, String namespace, String directory, ResourceOutput output) {
            String namespaceRoot = type.getDirectory() + '/' + namespace + '/';
            files.forEach(
                    (path, _) -> {
                        if (path.startsWith(namespaceRoot + directory + '/'))
                            output.accept(
                                    Identifier.fromNamespaceAndPath(
                                            namespace, path.substring(namespaceRoot.length())),
                                    getRootResource(path));
                    });
        }

        @Override
        public Set<String> getNamespaces(PackType type) {
            return Set.of("create", "flywheel", "sd");
        }

        @Override
        public <T> T getMetadataSection(MetadataSectionType<T> type) {
            return null;
        }

        @Override
        public PackLocationInfo location() {
            return new PackLocationInfo(id, null, null, Optional.empty());
        }

        @Override
        public void close() {}
    }
}
