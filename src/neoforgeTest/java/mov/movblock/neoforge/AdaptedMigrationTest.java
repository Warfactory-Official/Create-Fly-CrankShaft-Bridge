package mov.movblock.neoforge;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.google.gson.stream.JsonReader;
import mov.movblock.bytecode.NamespaceRemapper;
import mov.movblock.resources.DemandMigration;
import mov.movblock.resources.MetadataJson;
import net.neoforged.fml.jarcontents.JarContents;
import net.neoforged.fml.loading.FMLPaths;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.junit.jupiter.api.io.TempDir;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.FieldInsnNode;
import org.objectweb.asm.tree.MethodInsnNode;

import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

class AdaptedMigrationTest {
    @TempDir Path directory;

    @Test
    @EnabledIfSystemProperty(named = "bridge.adaptedJar", matches = ".+")
    void replacesBundledRendererAndMigratesTheReleasedCorpus() throws Exception {
        MetadataJson.useReader(JsonReader.class);
        FMLPaths.loadAbsolutePaths(directory);
        Path create = Path.of(System.getProperty("bridge.adaptedJar")).toAbsolutePath().normalize();
        Path target =
                Path.of(System.getProperty("bridge.neoCrankshaftJar")).toAbsolutePath().normalize();
        try (JarContents original = JarContents.ofPath(create);
                NeoForgeInput input =
                        new NeoForgeInput(original, NeoForgeInput.parse(original), true)) {
            List<NeoForgeInput> inputs = new ArrayList<>(List.of(input));
            String addons = System.getProperty("bridge.adaptedAddonDirectory");
            if (addons != null) {
                try (var paths = java.nio.file.Files.list(Path.of(addons))) {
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
                assertTrue(
                        new String(input.read(NeoForgeInput.TOML), StandardCharsets.UTF_8)
                                .contains("crankshaft"));
                Map<?, ?> metadata =
                        (Map<?, ?>)
                                MetadataJson.read(
                                        new String(
                                                input.read(NeoForgeInput.JARJAR),
                                                StandardCharsets.UTF_8));
                assertEquals(3, ((List<?>) metadata.get("jars")).size());
                assertFalse(
                        input.exported.keySet().stream()
                                .anyMatch(name -> name.startsWith(NamespaceRemapper.NATIVE)));
                assertFalse(
                        input.exported.containsKey(
                                "META-INF/jarjar/flywheel-neoforge-26.2-1.0.6.jar"));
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
                                                                java.util.Arrays.stream(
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
                                                                java.util.Arrays.stream(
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
