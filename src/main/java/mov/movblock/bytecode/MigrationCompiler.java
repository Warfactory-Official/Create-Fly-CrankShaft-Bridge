package mov.movblock.bytecode;

import org.objectweb.asm.tree.ClassNode;

import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.function.UnaryOperator;

/** Shared validation, constructor initialization, and emission for instance migration passes. */
final class MigrationCompiler {
    private final ClassIndex classes;
    private final List<WriterPlan> writers;
    private final NamespaceRemapper names;
    private final ConstructorSeeds defaults;
    private final SeedCompiler seeds;

    MigrationCompiler(
            ClassIndex classes,
            List<WriterPlan> writers,
            Map<FieldKey, NativeField> storage,
            NamespaceRemapper names) {
        if (!names.map(WriterAnalyzer.WRITER).equals("java/util/function/LongConsumer")) {
            throw new IllegalArgumentException(
                    "Converted writer signatures must map to LongConsumer");
        }
        MixinFieldGuard mixins = new MixinFieldGuard();
        classes.classes().values().forEach(node -> mixins.verify(node, classes, storage));
        this.classes = classes;
        this.writers = writers;
        this.names = names;
        defaults = new ConstructorSeeds(classes, writers);
        seeds = new SeedCompiler(defaults);
    }

    ClassNode initialize(ClassNode input) {
        return defaults.defer(seeds.rewrite(input, writers));
    }

    Map<String, byte[]> compile(NativeFieldRewriter fields, UnaryOperator<ClassNode> prepare) {
        Map<String, byte[]> result = new TreeMap<>();
        for (var entry : classes.classes().entrySet()) {
            if (names.externalDefinition(entry.getKey())) {
                continue;
            }
            byte[] bytes = fields.encode(prepare.apply(entry.getValue()), names);
            String mapped = names.map(entry.getKey());
            if (result.putIfAbsent(mapped, bytes) != null) {
                throw new IllegalArgumentException("Two source classes map to " + mapped);
            }
        }
        return Collections.unmodifiableMap(result);
    }
}
