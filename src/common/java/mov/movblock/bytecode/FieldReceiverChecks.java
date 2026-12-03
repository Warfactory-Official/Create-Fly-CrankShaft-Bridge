package mov.movblock.bytecode;

import org.objectweb.asm.Opcodes;
import org.objectweb.asm.Type;
import org.objectweb.asm.tree.AnnotationNode;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.FieldInsnNode;
import org.objectweb.asm.tree.InsnList;
import org.objectweb.asm.tree.InsnNode;
import org.objectweb.asm.tree.LdcInsnNode;
import org.objectweb.asm.tree.MethodInsnNode;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.stream.Collectors;

/** Private final receiver fields are checked when assigned, preserving their lifetime invariant. */
final class FieldReceiverChecks {
    private final ClassIndex classes;
    private final ClassNode owner;
    private final boolean targetedByMixin;
    private final Map<FieldKey, List<String>> checks = new TreeMap<>();
    private final Map<FieldKey, Set<String>> operations = new TreeMap<>();

    FieldReceiverChecks(ClassIndex classes, ClassNode owner, Set<String> unprovenMixinTargets) {
        this.classes = classes;
        this.owner = owner;
        targetedByMixin =
                unprovenMixinTargets.stream()
                                .anyMatch(target -> classes.isSubclass(target, owner.name))
                        || classes.classes().values().stream()
                                .anyMatch(
                                        node ->
                                                MixinFieldGuard.targets(node).stream()
                                                                .anyMatch(
                                                                        target ->
                                                                                classes.isSubclass(
                                                                                        target,
                                                                                        owner.name))
                                                        && !constructorOperationsOnly(node));
    }

    private boolean constructorOperationsOnly(ClassNode mixin) {
        if (!mixin.fields.isEmpty() || !mixin.interfaces.isEmpty()) return false;
        boolean wrapped = false;
        for (var method : mixin.methods) {
            if (method.name.equals("<init>")) continue;
            List<AnnotationNode> annotations = new ArrayList<>();
            if (method.visibleAnnotations != null) annotations.addAll(method.visibleAnnotations);
            if (method.invisibleAnnotations != null)
                annotations.addAll(method.invisibleAnnotations);
            if (annotations.size() != 1) return false;
            AnnotationNode wrapper = annotations.getFirst();
            if (!wrapper.desc.equals(
                    "Lcom/llamalad7/mixinextras/injector/wrapoperation/WrapOperation;"))
                return false;
            Object selectors = value(wrapper, "method");
            if (!(selectors instanceof List<?> methods)
                    || methods.isEmpty()
                    || methods.stream()
                            .anyMatch(
                                    selector ->
                                            !(selector instanceof String name)
                                                    || !(name.equals("<init>")
                                                            || name.startsWith("<init>("))))
                return false;
            Object points = value(wrapper, "at");
            List<?> injections =
                    points instanceof List<?> list
                            ? list
                            : points == null ? List.of() : List.of(points);
            if (injections.isEmpty()) return false;
            for (Object point : injections) {
                if (!(point instanceof AnnotationNode at)
                        || !"INVOKE".equals(value(at, "value"))
                        || !constructorCall(value(at, "target"))) return false;
            }
            if (Arrays.stream(method.instructions.toArray())
                    .anyMatch(
                            instruction ->
                                    instruction.getOpcode() == Opcodes.PUTFIELD
                                            || instruction.getOpcode() == Opcodes.PUTSTATIC))
                return false;
            wrapped = true;
        }
        return wrapped;
    }

    private boolean constructorCall(Object target) {
        for (var method : owner.methods) {
            if (!method.name.equals("<init>")) continue;
            for (var instruction : method.instructions) {
                if (instruction instanceof MethodInsnNode call
                        && ('L' + call.owner + ';' + call.name + call.desc).equals(target))
                    return true;
            }
        }
        return false;
    }

    private static Object value(AnnotationNode annotation, String key) {
        if (annotation.values == null) return null;
        for (int i = 0; i < annotation.values.size(); i += 2) {
            if (annotation.values.get(i).equals(key)) return annotation.values.get(i + 1);
        }
        return null;
    }

    boolean hoist(
            MethodInsnNode call, List<String> types, MethodSources sources, String operation) {
        if (targetedByMixin) return false;
        var origins = sources.origins(sources.receiver(call));
        if (origins.size() != 1
                || !(origins.iterator().next() instanceof FieldInsnNode field)
                || field.getOpcode() != Opcodes.GETFIELD
                || !field.desc.equals('L' + call.owner + ';')) return false;
        FieldKey key = classes.resolveField(new FieldKey(field.owner, field.name, field.desc));
        if (!key.owner().equals(owner.name)) return false;
        var declaration = classes.findField(key.owner(), key.name(), key.descriptor());
        if ((declaration.access & (Opcodes.ACC_PRIVATE | Opcodes.ACC_FINAL | Opcodes.ACC_STATIC))
                != (Opcodes.ACC_PRIVATE | Opcodes.ACC_FINAL)) return false;
        boolean assigned = false;
        for (var method : owner.methods) {
            for (var instruction : method.instructions) {
                if (!(instruction instanceof FieldInsnNode store)
                        || store.getOpcode() != Opcodes.PUTFIELD
                        || !classes.resolveField(new FieldKey(store.owner, store.name, store.desc))
                                .equals(key)) continue;
                if (!method.name.equals("<init>")) return false;
                assigned = true;
            }
        }
        if (!assigned) return false;
        checks.merge(
                key, types, (before, after) -> before.stream().filter(after::contains).toList());
        operations.computeIfAbsent(key, _ -> new TreeSet<>()).add(operation);
        return true;
    }

    void install() {
        if (checks.isEmpty()) return;
        for (var method : owner.methods) {
            if (!method.name.equals("<init>")) continue;
            for (var instruction : method.instructions.toArray()) {
                if (!(instruction instanceof FieldInsnNode field)
                        || field.getOpcode() != Opcodes.PUTFIELD) continue;
                FieldKey key =
                        classes.resolveField(new FieldKey(field.owner, field.name, field.desc));
                List<String> types = checks.get(key);
                if (types == null) continue;
                if (types.isEmpty())
                    throw new IllegalArgumentException("No verified stored JOML receiver: " + key);
                InsnList code = new InsnList();
                code.add(new InsnNode(Opcodes.DUP));
                code.add(new LdcInsnNode(Type.getType(field.desc)));
                code.add(
                        new LdcInsnNode(
                                types.stream()
                                        .map(type -> 'L' + type + ';')
                                        .collect(Collectors.joining())));
                code.add(
                        new LdcInsnNode(
                                'L'
                                        + key.owner()
                                        + ';'
                                        + key.name()
                                        + ':'
                                        + key.descriptor()
                                        + '\n'
                                        + String.join("\n", operations.get(key))));
                code.add(
                        new MethodInsnNode(
                                Opcodes.INVOKESTATIC,
                                "mov/movblock/runtime/BorrowedArguments",
                                "requireStoredReceiver",
                                "(Ljava/lang/Object;Ljava/lang/Class;Ljava/lang/String;Ljava/lang/String;)V",
                                false));
                method.instructions.insertBefore(field, code);
            }
        }
    }
}
