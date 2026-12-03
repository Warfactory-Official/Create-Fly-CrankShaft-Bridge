package mov.movblock.resources;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import mov.movblock.bytecode.NamespaceRemapper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import java.util.zip.ZipOutputStream;

class ResourceMigrationTest {
    private static final String SHADERS = "assets/flywheel/flywheel/";
    private final String source = NamespaceRemapper.EMBEDDED + "lib/model/baked/PartialModel";
    private final String target = NamespaceRemapper.ADAPTERS + "lib/model/baked/PartialModel";
    private final JarResources migration =
            new JarResources(
                    new NamespaceRemapper(Map.of(source, target)),
                    Set.of(SHADERS + "instance/transformed.vert"),
                    Map.of("create.client.mixins.json", ResourceMigration.Kind.MIXIN),
                    Map.of());

    @Test
    void discoversMixinRefmapAndTweakerResourcesFromDeclarations(@TempDir Path directory)
            throws Exception {
        String config =
                "{\"package\":\"com.zurrtum.create.client.mixin\",\"client\":[\"BlockEntityMixin\",\"CameraMixin\"],\"refmap\":\"mapping.data\"}";
        Map<String, String> entries =
                Map.of(
                        "fabric.mod.json",
                        "{\"mixins\":[\"renderer.json\",{\"config\":\"client.cfg\",\"environment\":\"client\"}],\"accessWidener\":\"access.rules\"}",
                        "renderer.json",
                        config,
                        "client.cfg",
                        config,
                        "mapping.data",
                        "{\"mappings\":{\"" + source + "\":\"L" + source + ";\"}}",
                        "access.rules",
                        "accessWidener v2 named\naccessible class " + source + "\n",
                        "unrelated.mixins.json",
                        config);
        try (ZipFile jar = jar(directory, entries)) {
            JarResources declared =
                    JarResources.forJar(
                            new NamespaceRemapper(Map.of(source, target)), Set.of(), jar);
            for (String path : List.of("renderer.json", "client.cfg")) {
                Map<?, ?> rewritten =
                        (Map<?, ?>) MetadataJson.read(rewrite(declared, path, config));
                assertEquals(List.of("CameraMixin"), rewritten.get("client"));
            }
            assertTrue(
                    rewrite(declared, "mapping.data", entries.get("mapping.data"))
                            .contains(target));
            assertEquals(
                    "accessWidener v2 named\naccessible class " + target + "\n\n",
                    rewrite(declared, "access.rules", entries.get("access.rules")));
            byte[] unrelated = config.getBytes(StandardCharsets.UTF_8);
            assertSame(unrelated, declared.rewrite("unrelated.mixins.json", unrelated));
        }
    }

    @Test
    void rejectsMissingOrConflictingDeclaredResources(@TempDir Path directory) throws Exception {
        for (Map<String, String> entries :
                List.of(
                        Map.of("fabric.mod.json", "{\"mixins\":[\"missing.json\"]}"),
                        Map.of(
                                "fabric.mod.json",
                                "{\"mixins\":[\"renderer.json\"],\"accessWidener\":\"renderer.json\"}",
                                "renderer.json",
                                "{}"))) {
            try (ZipFile jar = jar(directory, entries)) {
                assertThrows(
                        IllegalArgumentException.class,
                        () -> JarResources.forJar(new NamespaceRemapper(Map.of()), Set.of(), jar));
            }
        }
    }

    @Test
    void missingOptionalRefmapDoesNotPreventResourceMigration(@TempDir Path directory)
            throws Exception {
        try (ZipFile jar =
                jar(
                        directory,
                        Map.of(
                                "fabric.mod.json",
                                "{\"mixins\":[\"renderer.json\"]}",
                                "renderer.json",
                                "{\"refmap\":\"missing.data\"}"))) {
            JarResources.forJar(new NamespaceRemapper(Map.of()), Set.of(), jar);
        }
    }

    private static String rewrite(JarResources migration, String path, String content) {
        return new String(
                migration.rewrite(path, content.getBytes(StandardCharsets.UTF_8)),
                StandardCharsets.UTF_8);
    }

    private static ZipFile jar(Path directory, Map<String, String> entries) throws Exception {
        Path path = Files.createTempFile(directory, "resources-", ".jar");
        try (ZipOutputStream zip = new ZipOutputStream(Files.newOutputStream(path))) {
            for (var entry : entries.entrySet()) {
                zip.putNextEntry(new ZipEntry(entry.getKey()));
                zip.write(entry.getValue().getBytes(StandardCharsets.UTF_8));
                zip.closeEntry();
            }
        }
        return new ZipFile(path.toFile());
    }

    @Test
    void preservesEntityVertexLocationsForTheGlowingShaderOnVulkan() {
        String path = "assets/create/shaders/core/glowing_shader.vsh";
        String source = "in vec2 UV0;\r\nin ivec2 UV2;\r\nin vec3 Normal;\r\n";
        String result =
                new String(
                        migration.rewrite(path, source.getBytes(StandardCharsets.UTF_8)),
                        StandardCharsets.UTF_8);
        assertTrue(result.contains("in ivec2 UV1;\nin ivec2 UV2;"));
        assertTrue(result.indexOf("UV1") < result.indexOf("UV2"));
        assertTrue(result.indexOf("UV2") < result.indexOf("Normal"));
        assertThrows(
                IllegalArgumentException.class,
                () -> migration.rewrite(path, "in vec3 Normal;".getBytes(StandardCharsets.UTF_8)));
    }

    @Test
    void shiftsExplicitVertexInputsWithoutChangingShaderOutputLocations() {
        String source =
                """
                layout(location = 0) in vec3 Position;
                layout(location = 1) in vec4 Color;
                layout(location = 2) in vec2 UV0;
                layout(location = 3) in ivec2 UV2;
                layout(location = 4) in vec3 Normal;

                layout(location = 0) out float sphericalVertexDistance;
                layout(location = 1) out float cylindricalVertexDistance;
                layout(location = 2) out vec4 vertexColor;
                layout(location = 3) out vec4 lightMapColor;
                layout(location = 4) out vec2 texCoord0;
                layout(location = 5) out vec4 normal;
                """;
        String expected =
                """
                layout(location = 0) in vec3 Position;
                layout(location = 1) in vec4 Color;
                layout(location = 2) in vec2 UV0;
                layout(location = 3) in ivec2 UV1;
                layout(location = 4) in ivec2 UV2;
                layout(location = 5) in vec3 Normal;

                layout(location = 0) out float sphericalVertexDistance;
                layout(location = 1) out float cylindricalVertexDistance;
                layout(location = 2) out vec4 vertexColor;
                layout(location = 3) out vec4 lightMapColor;
                layout(location = 4) out vec2 texCoord0;
                layout(location = 5) out vec4 normal;
                """;
        assertEquals(expected, rewrite(migration, ResourceMigration.GLOWING_VERTEX_SHADER, source));
        String unsupported =
                source.replace(
                        "layout(location = 4) in vec3 Normal;",
                        "layout(location = 5) in vec3 Normal;");
        assertThrows(
                IllegalArgumentException.class,
                () -> rewrite(migration, ResourceMigration.GLOWING_VERTEX_SHADER, unsupported));
    }

    @Test
    void removesRetiredMixinsAndRelocatesDescriptors() {
        String json =
                "{\"package\":\"com.zurrtum.create.client.mixin\",\"client\":[\"BlockEntityMixin\",\"CameraMixin\",\"PoseStackMixin\"],\"custom\":\"L"
                        + source
                        + ";\"}";
        var result =
                (Map<?, ?>)
                        MetadataJson.read(
                                new String(
                                        migration.rewrite(
                                                "create.client.mixins.json",
                                                json.getBytes(StandardCharsets.UTF_8)),
                                        StandardCharsets.UTF_8));
        assertEquals(List.of("CameraMixin", "PoseStackMixin"), result.get("client"));
        assertEquals('L' + target + ';', result.get("custom"));
        assertNull(migration.destination(SHADERS + "instance/transformed.vert"));
        assertNull(migration.destination("assets/vanillin/flywheel/instance/glyph.vert"));
    }

    @Test
    void retainsPrivateFlywheelShaderAndTextureIdentifiersWhenUsingNativeResourceUtil() {
        String shader = SHADERS + "addon/custom.vert";
        String texture = "assets/flywheel/textures/addon/custom.png";
        assertEquals(shader, migration.destination(shader));
        assertEquals(texture, migration.destination(texture));
        byte[] custom = "#include \"flywheel:util/matrix.glsl\"\n".getBytes(StandardCharsets.UTF_8);
        assertSame(custom, migration.rewrite(shader, custom));
    }

    @Test
    void remapsServiceInterfacesAndEveryProviderAndLeavesBinaryAssetsIntact() {
        String file = "META-INF/services/" + source.replace('/', '.');
        assertEquals("META-INF/services/" + target.replace('/', '.'), migration.destination(file));
        String content = source.replace('/', '.') + " # first\n" + source.replace('/', '.') + "\n";
        String rewritten =
                new String(
                        migration.rewrite(file, content.getBytes(StandardCharsets.UTF_8)),
                        StandardCharsets.UTF_8);
        assertEquals(
                2,
                rewritten
                        .lines()
                        .filter(line -> line.startsWith(target.replace('/', '.')))
                        .count());
        byte[] png = {(byte) 0x89, 0x50, 0x4e, 0x47};
        assertSame(png, migration.rewrite("assets/create/image.png", png));
    }

    @Test
    void jsonRoundTripPreservesEscapesNumbersNullAndUnicodeAndRejectsDuplicates() {
        String json =
                "{\"text\":\"line\\n\\\"quote\\\"\\t中文\",\"number\":1.25e2,\"list\":[null,true,false]}";
        Object original = MetadataJson.read(json);
        assertEquals(original, MetadataJson.read(MetadataJson.write(original)));
        assertThrows(
                IllegalArgumentException.class, () -> MetadataJson.read("{\"x\":null,\"x\":2}"));
    }
}
