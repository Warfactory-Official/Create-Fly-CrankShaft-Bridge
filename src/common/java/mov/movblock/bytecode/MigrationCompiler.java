package mov.movblock.bytecode;

import org.objectweb.asm.tree.ClassNode;

import java.util.List;
import java.util.Map;

/** Shared validation, constructor initialization, and emission for instance migration passes. */
final class MigrationCompiler {
    private final List<WriterPlan> writers;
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
        this.writers = writers;
        defaults = new ConstructorSeeds(classes, writers);
        seeds = new SeedCompiler(defaults);
    }

    ClassNode initialize(ClassNode input) {
        return defaults.defer(seeds.rewrite(input, writers));
    }
}
