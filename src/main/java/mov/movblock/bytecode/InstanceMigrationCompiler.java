package mov.movblock.bytecode;

import java.util.Map;
import java.util.TreeMap;

/** Compiles field, object-mutation, layout, and seed changes as one migration. */
public final class InstanceMigrationCompiler {
    public Map<String, byte[]> compile(
            ClassIndex classes, NormalizedLayouts layouts, NamespaceRemapper names) {
        MigrationCompiler compiler =
                new MigrationCompiler(
                        classes, layouts.writers(), layouts.storage().fields(), names);
        Map<FieldKey, NativeField> scalar = new TreeMap<>();
        layouts.storage()
                .fields()
                .forEach(
                        (key, field) -> {
                            if (!field.composite()) {
                                scalar.put(key, field);
                            }
                        });
        LayoutRewriter declarations = new LayoutRewriter();
        InstanceTreeMutationPatch trees = new InstanceTreeMutationPatch();
        ObjectMutationRewriter objects =
                new ObjectMutationRewriter(classes, layouts.storage().fields());
        NativeFieldRewriter fields =
                new NativeFieldRewriter(classes, scalar, layouts.storage().fields());
        TransformSpecializer transforms = new TransformSpecializer(classes);
        return compiler.compile(
                fields,
                input -> {
                    var rewritten = compiler.initialize(declarations.rewrite(input, layouts));
                    rewritten = trees.rewrite(rewritten, layouts.storage().fields());
                    rewritten = transforms.rewrite(rewritten);
                    return objects.rewrite(rewritten);
                });
    }
}
