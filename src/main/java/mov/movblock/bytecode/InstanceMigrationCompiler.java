package mov.movblock.bytecode;

import org.objectweb.asm.tree.ClassNode;

import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.function.UnaryOperator;

/** Compiles field, object-mutation, layout, and seed changes as one migration. */
public final class InstanceMigrationCompiler {
    public static boolean requiresDefinitionRewrite(String name) {
        return TransformSpecializer.requiresDefinitionRewrite(name)
                || GuiRendererRegistrations.requiresDefinitionRewrite(name)
                || GuiTextureOwnership.requiresDefinitionRewrite(name)
                || ClientBehaviourRelocation.requiresDefinitionRewrite(name);
    }

    public Map<String, byte[]> compile(
            ClassIndex classes, NormalizedLayouts layouts, NamespaceRemapper names) {
        return prepare(classes, layouts, names).compileAll();
    }

    public Session prepare(ClassIndex classes, NormalizedLayouts layouts, NamespaceRemapper names) {
        return prepare(classes, layouts, names, Set.of());
    }

    public Session prepare(
            ClassIndex classes,
            NormalizedLayouts layouts,
            NamespaceRemapper names,
            Set<String> unprovenMixinTargets) {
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
                new ObjectMutationRewriter(
                        classes, layouts.storage().fields(), unprovenMixinTargets);
        NativeFieldRewriter fields =
                new NativeFieldRewriter(classes, scalar, layouts.storage().fields());
        TransformSpecializer transforms = new TransformSpecializer(classes);
        return new Session(
                classes,
                compiler,
                fields,
                names,
                input -> {
                    var rewritten = compiler.initialize(declarations.rewrite(input, layouts));
                    rewritten = trees.rewrite(rewritten, layouts.storage().fields());
                    rewritten = transforms.rewrite(rewritten);
                    return objects.rewrite(rewritten);
                });
    }

    public static final class Session {
        private final ClassIndex classes;
        private final MigrationCompiler compiler;
        private final NativeFieldRewriter fields;
        private final NamespaceRemapper names;
        private final UnaryOperator<ClassNode> rewrite;

        private Session(
                ClassIndex classes,
                MigrationCompiler compiler,
                NativeFieldRewriter fields,
                NamespaceRemapper names,
                UnaryOperator<ClassNode> rewrite) {
            this.classes = classes;
            this.compiler = compiler;
            this.fields = fields;
            this.names = names;
            this.rewrite = rewrite;
        }

        public ClassIndex classes() {
            return classes;
        }

        public NamespaceRemapper names() {
            return names;
        }

        public byte[] compile(String name) {
            return fields.encode(rewrite.apply(classes.classes().get(name)), names);
        }

        Map<String, byte[]> compileAll() {
            return compiler.compile(fields, rewrite);
        }
    }
}
