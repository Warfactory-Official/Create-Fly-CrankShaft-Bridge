package mov.movblock.bytecode;

import java.util.List;
import java.util.Map;

/** Exercises scalar-only fixtures through the production migration passes. */
public final class ScalarMigrationCompiler {
    public Map<String, byte[]> compile(
            ClassIndex classes, List<WriterPlan> writers, NamespaceRemapper names) {
        NativeStoragePlan storage = NativeStoragePlan.compile(writers);
        MigrationCompiler compiler =
                new MigrationCompiler(classes, writers, storage.fields(), names);
        NativeFieldRewriter fields =
                new NativeFieldRewriter(classes, storage.fields(), storage.fields());
        return BatchMigrationCompiler.compile(
                classes,
                names,
                name -> fields.encode(compiler.initialize(classes.classes().get(name)), names));
    }
}
