package mov.movblock.audit;

import mov.movblock.bytecode.ClassIndex;
import mov.movblock.bytecode.ConstructorSeeds;
import mov.movblock.bytecode.EngineTakeover;
import mov.movblock.bytecode.FieldKey;
import mov.movblock.bytecode.InstanceTreeMutationPatch;
import mov.movblock.bytecode.LayoutAnalyzer;
import mov.movblock.bytecode.LayoutBinding;
import mov.movblock.bytecode.LayoutRewriter;
import mov.movblock.bytecode.MethodSources;
import mov.movblock.bytecode.MigrationPreparation;
import mov.movblock.bytecode.MixinFieldGuard;
import mov.movblock.bytecode.NamespaceRemapper;
import mov.movblock.bytecode.NativeField;
import mov.movblock.bytecode.NormalizedLayouts;
import mov.movblock.bytecode.ObjectMutationRewriter;
import mov.movblock.bytecode.SeedCompiler;
import mov.movblock.bytecode.WriterAnalyzer;
import mov.movblock.bytecode.WriterPlan;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.commons.ClassRemapper;
import org.objectweb.asm.commons.Remapper;
import org.objectweb.asm.tree.AbstractInsnNode;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.FieldInsnNode;
import org.objectweb.asm.tree.LdcInsnNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;

public final class MigrationAudit {
    public MigrationReport run(ClassIndex source, ClassIndex target) {
        source = new MigrationPreparation(false).prepare(source);
        NamespaceRemapper remapper = NamespaceRemapper.forMigration(source, target, false, false);
        var writers = new WriterAnalyzer(source).discover();
        Map<FieldKey, NativeField> fields = new TreeMap<>();
        TreeSet<FieldKey> ambiguousFields = new TreeSet<>();
        TreeSet<String> blockers = new TreeSet<>();
        TreeSet<String> layoutConflicts = new TreeSet<>();
        for (WriterPlan writer : writers) {
            for (String blocker : writer.blockers()) {
                blockers.add(writer.location() + ": " + blocker);
            }
            for (NativeField field : writer.fields().values()) {
                NativeField previous = fields.putIfAbsent(field.key(), field);
                if (previous != null && !previous.equals(field)) {
                    ambiguousFields.add(field.key());
                    layoutConflicts.add(
                            "Conflicting storage layouts for "
                                    + field.key()
                                    + ": "
                                    + previous
                                    + " and "
                                    + field);
                }
            }
        }
        ambiguousFields.forEach(fields::remove);
        List<LayoutBinding> normalized = List.of();
        int objectClasses = 0;
        try {
            var registered = new LayoutAnalyzer().discover(source, writers);
            var layouts = NormalizedLayouts.compile(source, registered);
            if (layouts.writers().size() != writers.size()) {
                throw new IllegalArgumentException(
                        "Some analyzed writers have no supported inline layout registration");
            }
            normalized = layouts.bindings();
            LayoutRewriter declarations = new LayoutRewriter();
            for (String owner : normalized.stream().map(LayoutBinding::owner).distinct().toList()) {
                var rewritten = declarations.rewrite(source.classes().get(owner), layouts);
                for (LayoutBinding binding :
                        normalized.stream().filter(it -> it.owner().equals(owner)).toList()) {
                    var method =
                            rewritten.methods.stream()
                                    .filter(
                                            it ->
                                                    it.name.equals(binding.method())
                                                            && it.desc.equals(binding.descriptor()))
                                    .findFirst()
                                    .orElseThrow();
                    var build = (MethodInsnNode) method.instructions.get(binding.layoutCall());
                    var actual = LayoutAnalyzer.elements(new MethodSources(owner, method), build);
                    if (!actual.equals(binding.elements())) {
                        throw new IllegalArgumentException(
                                "Rewritten layout differs from its native field plan: "
                                        + binding.location());
                    }
                }
            }
            ConstructorSeeds defaults = new ConstructorSeeds(source, layouts.writers());
            SeedCompiler seeds = new SeedCompiler(defaults);
            InstanceTreeMutationPatch trees = new InstanceTreeMutationPatch();
            ObjectMutationRewriter objects =
                    new ObjectMutationRewriter(source, layouts.storage().fields(), Set.of());
            MixinFieldGuard mixins = new MixinFieldGuard();
            for (ClassNode node : source.classes().values()) {
                if (remapper.externalDefinition(node.name)
                        || node.name.startsWith(NamespaceRemapper.EMBEDDED + "backend/")
                        || node.name.startsWith(NamespaceRemapper.EMBEDDED + "impl/")) {
                    continue;
                }
                try {
                    mixins.verify(node, source, layouts.storage().fields());
                    var seeded = defaults.defer(seeds.rewrite(node, layouts.writers()));
                    var rewritten =
                            objects.rewrite(trees.rewrite(seeded, layouts.storage().fields()));
                    if (rewritten.methods.stream().mapToInt(it -> it.instructions.size()).sum()
                            != seeded.methods.stream()
                                    .mapToInt(it -> it.instructions.size())
                                    .sum()) {
                        objectClasses++;
                    }
                } catch (IllegalArgumentException exception) {
                    blockers.add("Object mutation conversion: " + exception.getMessage());
                }
            }
            fields.clear();
            fields.putAll(layouts.storage().fields());
        } catch (IllegalArgumentException exception) {
            normalized = List.of();
            blockers.add("Layout normalization: " + exception.getMessage());
            blockers.addAll(layoutConflicts);
        }

        Map<String, String> consumers = new TreeMap<>();
        for (ClassNode node : source.classes().values()) {
            // Relocated helpers also consume engine APIs; include them in linkage and lifecycle
            // validation.
            if (remapper.externalDefinition(node.name)
                    || node.name.startsWith(NamespaceRemapper.EMBEDDED + "backend/")
                    || node.name.startsWith(NamespaceRemapper.EMBEDDED + "impl/")) {
                continue;
            }
            TreeSet<String> references = references(node);
            if (references.isEmpty()) {
                continue;
            }
            consumers.put(node.name, source.origin(node.name));
            for (String reference : references) {
                if (!remapper.types().containsKey(reference)) {
                    blockers.add(node.name + ": no native counterpart for " + reference);
                }
                if (reference.startsWith(NamespaceRemapper.EMBEDDED + "impl/")
                                && !EngineTakeover.retainedImplementation(reference)
                                && !EngineTakeover.nativeTaskImplementation(reference)
                        || reference.startsWith(NamespaceRemapper.EMBEDDED + "backend/")) {
                    blockers.add(
                            node.name
                                    + ": embedded engine/lifecycle reference needs explicit takeover: "
                                    + reference);
                }
            }
            for (MethodNode method : node.methods) {
                for (AbstractInsnNode instruction : method.instructions) {
                    String location = node.name + '.' + method.name + method.desc;
                    if (instruction instanceof MethodInsnNode call
                            && remapper.map(call.owner).startsWith(NamespaceRemapper.NATIVE)
                            && target.findMethod(
                                            remapper.map(call.owner),
                                            remapper.mapMethodName(
                                                    call.owner, call.name, call.desc),
                                            remapper.mapMethodDesc(call.desc))
                                    == null) {
                        blockers.add(
                                location
                                        + ": missing target method "
                                        + remapper.map(call.owner)
                                        + '.'
                                        + remapper.mapMethodName(call.owner, call.name, call.desc)
                                        + remapper.mapMethodDesc(call.desc));
                    } else if (instruction instanceof FieldInsnNode field
                            && remapper.map(field.owner).startsWith(NamespaceRemapper.NATIVE)
                            && target.findField(
                                            remapper.map(field.owner),
                                            field.name,
                                            remapper.mapDesc(field.desc))
                                    == null) {
                        FieldKey key =
                                source.resolveField(
                                        new FieldKey(field.owner, field.name, field.desc));
                        if (!fields.containsKey(key)) {
                            blockers.add(location + ": field needs conversion: " + key);
                        }
                    } else if (instruction instanceof LdcInsnNode literal
                            && literal.cst instanceof String string
                            && (string.contains(NamespaceRemapper.EMBEDDED)
                                    || string.contains(
                                            NamespaceRemapper.EMBEDDED.replace('/', '.')))
                            && remapper.mapText(string).equals(string)) {
                        blockers.add(location + ": unresolved class/selector string: " + string);
                    }
                }
            }
        }
        return new MigrationReport(
                source.classes().size(),
                consumers,
                remapper.types(),
                writers,
                fields,
                normalized,
                objectClasses,
                List.copyOf(blockers));
    }

    private static TreeSet<String> references(ClassNode node) {
        TreeSet<String> references = new TreeSet<>();
        node.accept(
                new ClassRemapper(
                        new ClassNode(Opcodes.ASM9),
                        new Remapper(Opcodes.ASM9) {
                            @Override
                            public String map(String name) {
                                if (name.startsWith(NamespaceRemapper.EMBEDDED)) {
                                    references.add(name);
                                }
                                return name;
                            }

                            @Override
                            public Object mapValue(Object value) {
                                if (value instanceof String string) {
                                    String name = string.replace('.', '/');
                                    if (name.startsWith(NamespaceRemapper.EMBEDDED)
                                            && !name.contains(" ")
                                            && !name.contains(";")) {
                                        references.add(name);
                                    }
                                }
                                return super.mapValue(value);
                            }
                        }));
        return references;
    }
}
