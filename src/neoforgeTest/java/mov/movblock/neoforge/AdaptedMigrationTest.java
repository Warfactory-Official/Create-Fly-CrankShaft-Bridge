package mov.movblock.neoforge;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import mov.movblock.bytecode.NamespaceRemapper;
import mov.movblock.resources.DemandMigration;
import mov.movblock.resources.GsonJsonReader;
import mov.movblock.resources.MetadataJson;
import net.neoforged.accesstransformer.api.AccessTransformerEngine;
import net.neoforged.fml.jarcontents.JarContents;
import net.neoforged.fml.loading.FMLPaths;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.junit.jupiter.api.io.TempDir;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.Type;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.FieldInsnNode;
import org.objectweb.asm.tree.MethodInsnNode;

import java.io.StringReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import java.util.zip.ZipOutputStream;

class AdaptedMigrationTest {
    @TempDir Path directory;

    @Test
    @EnabledIfSystemProperty(named = "bridge.adaptedJar", matches = ".+")
    void replacesBundledRendererAndMigratesTheReleasedCorpus() throws Exception {
        MetadataJson.useReader(GsonJsonReader::new);
        FMLPaths.loadAbsolutePaths(directory);
        Path create = Path.of(System.getProperty("bridge.adaptedJar")).toAbsolutePath().normalize();
        Path target =
                Path.of(System.getProperty("bridge.neoCrankshaftJar")).toAbsolutePath().normalize();
        Path enginePath = directory.resolve("isolated-flywheel.jar");
        Path accessPath = directory.resolve("access-fixture.jar");
        String accessRule =
                "public-f dev.engine_room.create_flywheel.lib.model.baked.PartialModel\n";
        try (var jar = new ZipOutputStream(Files.newOutputStream(accessPath))) {
            jar.putNextEntry(new ZipEntry(NeoForgeInput.TOML));
            jar.write(
                    "[[mods]]\nmodId='access_fixture'\nversion='1'\n"
                            .getBytes(StandardCharsets.UTF_8));
            jar.closeEntry();
            jar.putNextEntry(new ZipEntry("META-INF/accesstransformer.cfg"));
            jar.write(accessRule.getBytes(StandardCharsets.UTF_8));
            jar.closeEntry();
        }
        try (var jar = new ZipFile(create.toFile())) {
            Map<?, ?> metadata;
            try (var stream = jar.getInputStream(jar.getEntry(NeoForgeInput.JARJAR))) {
                metadata =
                        (Map<?, ?>)
                                MetadataJson.read(
                                        new String(stream.readAllBytes(), StandardCharsets.UTF_8));
            }
            String embedded =
                    ((List<Map<?, ?>>) metadata.get("jars"))
                            .stream()
                                    .filter(
                                            entry ->
                                                    ((Map<?, ?>) entry.get("identifier"))
                                                            .get("group")
                                                            .equals(
                                                                    "dev.engine-room.create_flywheel"))
                                    .map(entry -> (String) entry.get("path"))
                                    .findFirst()
                                    .orElseThrow();
            try (var stream = jar.getInputStream(jar.getEntry(embedded))) {
                Files.copy(stream, enginePath);
            }
        }
        try (JarContents original = JarContents.ofPath(create);
                JarContents engine = JarContents.ofPath(enginePath);
                JarContents accessContents = JarContents.ofPath(accessPath);
                NeoForgeInput input =
                        new NeoForgeInput(original, NeoForgeInput.parse(original), true)) {
            input.attachEngine(engine);
            List<NeoForgeInput> inputs = new ArrayList<>(List.of(input));
            var accessInput =
                    new NeoForgeInput(accessContents, NeoForgeInput.parse(accessContents), false);
            inputs.add(accessInput);
            String addons = System.getProperty("bridge.adaptedAddonDirectory");
            if (addons != null) {
                try (var paths = Files.list(Path.of(addons))) {
                    for (Path path :
                            paths.filter(file -> file.toString().endsWith(".jar"))
                                    .sorted()
                                    .toList()) {
                        JarContents contents = JarContents.ofPath(path);
                        inputs.add(
                                new NeoForgeInput(contents, NeoForgeInput.parse(contents), false));
                    }
                }
            }
            try (DemandMigration migration = new DemandMigration(inputs, create, target)) {
                var access = AccessTransformerEngine.newEngine();
                access.loadAT(new StringReader(accessRule), "original fixture");
                MigratedAccessTransformerProcessor.register(access, migration, accessInput);
                var adaptedHelper = new ClassNode();
                adaptedHelper.name = NamespaceRemapper.ADAPTERS + "lib/model/baked/PartialModel";
                adaptedHelper.access = Opcodes.ACC_PRIVATE | Opcodes.ACC_FINAL;
                assertTrue(access.transform(adaptedHelper, Type.getObjectType(adaptedHelper.name)));
                assertTrue((adaptedHelper.access & Opcodes.ACC_PUBLIC) != 0);
                assertFalse((adaptedHelper.access & Opcodes.ACC_FINAL) != 0);
                assertTrue(
                        new String(input.read(NeoForgeInput.TOML), StandardCharsets.UTF_8)
                                .contains("crankshaft"));
                Map<?, ?> metadata =
                        (Map<?, ?>)
                                MetadataJson.read(
                                        new String(
                                                input.read(NeoForgeInput.JARJAR),
                                                StandardCharsets.UTF_8));
                assertArrayEquals(
                        original.readFile(NeoForgeInput.JARJAR), input.read(NeoForgeInput.JARJAR));
                assertEquals(4, ((List<?>) metadata.get("jars")).size());
                assertFalse(
                        input.exported.keySet().stream()
                                .anyMatch(name -> name.startsWith(NamespaceRemapper.NATIVE)));
                var source = migration.sources().get(create);
                List<String> failures = new ArrayList<>();
                int classes = 0;
                for (NeoForgeInput module : inputs) {
                    source = migration.source(module.path());
                    for (String name : module.exported.keySet().stream().sorted().toList()) {
                        if (!name.endsWith(".class")) continue;
                        try (var stream = source.open(name)) {
                            byte[] bytes = stream.readAllBytes();
                            ClassNode node = new ClassNode();
                            new ClassReader(bytes).accept(node, 0);
                            assertEquals(name.substring(0, name.length() - 6), node.name);
                            if (name.equals(
                                    NamespaceRemapper.ADAPTERS
                                            + "lib/material/SimpleMaterial$Builder.class")) {
                                assertTrue(
                                        node.methods.stream()
                                                .flatMap(
                                                        method ->
                                                                Arrays.stream(
                                                                        method.instructions
                                                                                .toArray()))
                                                .anyMatch(
                                                        instruction ->
                                                                instruction
                                                                                instanceof
                                                                                FieldInsnNode field
                                                                        && field.owner.equals(
                                                                                NamespaceRemapper
                                                                                                .NATIVE
                                                                                        + "api/material/DepthTest")
                                                                        && field.name.equals(
                                                                                "LEQUAL")));
                            }
                            if (name.equals(
                                    "com/simibubi/create/content/kinetics/base/RotatingInstance.class")) {
                                assertFalse(
                                        node.fields.stream()
                                                .anyMatch(
                                                        field ->
                                                                field.name.equals(
                                                                        "rotationAxisX")));
                                assertTrue(
                                        node.methods.stream()
                                                .flatMap(
                                                        method ->
                                                                Arrays.stream(
                                                                        method.instructions
                                                                                .toArray()))
                                                .anyMatch(
                                                        instruction ->
                                                                instruction
                                                                                instanceof
                                                                                MethodInsnNode call
                                                                        && call.name.equals(
                                                                                "slabPtr")));
                            }
                            classes++;
                        } catch (RuntimeException exception) {
                            Throwable cause = exception;
                            while (cause.getCause() != null) cause = cause.getCause();
                            failures.add(name + ": " + cause);
                            if (failures.size() >= 25) break;
                        }
                    }
                }
                System.out.println("Adapted emitted classes: " + classes);
                assertTrue(failures.isEmpty(), String.join("\n", failures));
                try (var stream =
                        migration
                                .source(create)
                                .open("create_crankshaft_bridge.adapted.mixins.json")) {
                    assertTrue(
                            new String(stream.readAllBytes(), StandardCharsets.UTF_8)
                                    .contains("mov.movblock.compat.flywheel.impl.mixin"));
                }
            }
        }
    }
}
