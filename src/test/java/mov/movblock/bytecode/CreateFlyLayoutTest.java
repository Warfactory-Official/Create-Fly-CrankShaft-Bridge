package mov.movblock.bytecode;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.FieldInsnNode;
import org.objectweb.asm.tree.MethodInsnNode;

import java.nio.file.Path;
import java.util.Arrays;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.zip.ZipFile;

class CreateFlyLayoutTest {
    @Test
    @EnabledIfSystemProperty(named = "bridge.createJar", matches = ".+")
    void adaptsReleasedMaterialDefaultsToNativeReversedDepthComparisons() throws Exception {
        String sourceType = NamespaceRemapper.EMBEDDED + "api/material/DepthTest";
        String targetType = NamespaceRemapper.NATIVE + "api/material/DepthTest";
        ClassNode builder = new ClassNode();
        try (var jar = new ZipFile(System.getProperty("bridge.createJar"));
                var stream =
                        jar.getInputStream(
                                jar.getEntry(
                                        NamespaceRemapper.EMBEDDED
                                                + "lib/material/SimpleMaterial$Builder.class"))) {
            new ClassReader(stream).accept(builder, 0);
        }
        assertEquals("GEQUAL", defaultDepth(builder, sourceType));
        var migrated = new NamespaceRemapper(Map.of(sourceType, targetType)).remap(builder);
        assertEquals("LEQUAL", defaultDepth(migrated, targetType));
    }

    private static String defaultDepth(ClassNode builder, String type) {
        return builder.methods.stream()
                .filter(method -> method.name.equals("<init>") && method.desc.equals("()V"))
                .flatMap(method -> Arrays.stream(method.instructions.toArray()))
                .filter(
                        instruction ->
                                instruction instanceof FieldInsnNode field
                                        && field.owner.equals(type))
                .map(instruction -> ((FieldInsnNode) instruction).name)
                .findFirst()
                .orElseThrow();
    }

    @Test
    @EnabledIfSystemProperty(named = "bridge.createJar", matches = ".+")
    void rewritesEveryOriginalRegistryAndPreservesNamesAndRepresentations() throws Exception {
        ClassIndex classes = new ClassIndex();
        ClassInputs.read(classes, Path.of(System.getProperty("bridge.createJar")));
        var writers = new WriterAnalyzer(classes).discover();
        assertEquals(10, writers.size());
        assertTrue(writers.stream().allMatch(WriterPlan::convertible));
        var original = new LayoutAnalyzer().discover(classes, writers);
        var normalized = NormalizedLayouts.compile(classes, original);
        assertEquals(10, normalized.bindings().size());
        for (String owner : original.stream().map(LayoutBinding::owner).distinct().toList()) {
            var rewritten = new LayoutRewriter().rewrite(classes.classes().get(owner), normalized);
            for (var binding :
                    normalized.bindings().stream()
                            .filter(it -> it.owner().equals(owner))
                            .toList()) {
                var method =
                        rewritten.methods.stream()
                                .filter(
                                        it ->
                                                it.name.equals(binding.method())
                                                        && it.desc.equals(binding.descriptor()))
                                .findFirst()
                                .orElseThrow();
                var build = (MethodInsnNode) method.instructions.get(binding.layoutCall());
                assertEquals(
                        binding.elements(),
                        LayoutAnalyzer.elements(new MethodSources(owner, method), build));
                var old =
                        original.stream()
                                .filter(
                                        it ->
                                                it.writer()
                                                        .location()
                                                        .equals(binding.writer().location()))
                                .findFirst()
                                .orElseThrow();
                assertEquals(
                        old.elements().stream().map(it -> it.at(0)).collect(Collectors.toSet()),
                        binding.elements().stream()
                                .map(it -> it.at(0))
                                .collect(Collectors.toSet()));
            }
        }
        String base = "com/zurrtum/create/client/content/kinetics/base/RotatingInstance";
        assertEquals(
                48,
                normalized
                        .storage()
                        .fields()
                        .get(new FieldKey(base, "rotationAxisX", "B"))
                        .offset());
        String pivot = "com/zurrtum/create/client/content/kinetics/base/RotatingPivotInstance";
        assertEquals(
                52, normalized.storage().fields().get(new FieldKey(pivot, "pivotX", "F")).offset());
        String pose = NamespaceRemapper.EMBEDDED + "lib/instance/TransformedInstance";
        assertEquals(
                12,
                normalized
                        .storage()
                        .fields()
                        .get(new FieldKey(pose, "pose", "Lorg/joml/Matrix4f;"))
                        .offset());
        for (LayoutBinding binding : normalized.bindings()) {
            assertTrue(binding.byteSize() <= 256);
        }
        var tree = classes.classes().get(InstanceTreeMutationPatch.TREE);
        var patched = new InstanceTreeMutationPatch().rewrite(tree, normalized.storage().fields());
        var seeds = new SeedCompiler(new ConstructorSeeds(classes, normalized.writers()));
        var converted =
                new ObjectMutationRewriter(classes, normalized.storage().fields(), Set.of())
                        .rewrite(seeds.rewrite(patched, normalized.writers()));
        var animation =
                converted.methods.stream()
                        .filter(it -> it.name.equals("propagateAnimation"))
                        .findFirst()
                        .orElseThrow();
        assertTrue(
                Arrays.stream(animation.instructions.toArray())
                        .anyMatch(
                                it ->
                                        it instanceof MethodInsnNode call
                                                && call.owner.equals(
                                                        InstanceTreeMutationPatch.INSTANCE)
                                                && call.name.equals("setTransform")));
    }
}
