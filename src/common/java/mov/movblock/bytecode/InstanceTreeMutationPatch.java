package mov.movblock.bytecode;

import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.AbstractInsnNode;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.FieldInsnNode;
import org.objectweb.asm.tree.FieldNode;
import org.objectweb.asm.tree.InsnList;
import org.objectweb.asm.tree.InsnNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;
import org.objectweb.asm.tree.VarInsnNode;

import java.util.List;
import java.util.Map;

/**
 * Keeps InstanceTree's nullable, borrowed pose cache and publishes it at the existing animation
 * commit point.
 */
public final class InstanceTreeMutationPatch {
    public static final String TREE = NamespaceRemapper.EMBEDDED + "lib/model/part/InstanceTree";
    public static final String INSTANCE =
            NamespaceRemapper.EMBEDDED + "lib/instance/TransformedInstance";
    public static final FieldKey ALIAS = new FieldKey(TREE, "poseMatrix", "Lorg/joml/Matrix4f;");
    private static final String CONSTRUCTOR =
            "(L"
                    + NamespaceRemapper.EMBEDDED
                    + "lib/model/part/ModelTree;L"
                    + INSTANCE
                    + ";[L"
                    + TREE
                    + ";)V";

    public static boolean allowsStore(
            String owner, MethodNode method, FieldInsnNode field, FieldInsnNode value) {
        return owner.equals(TREE)
                && method.name.equals("<init>")
                && method.desc.equals(CONSTRUCTOR)
                && field.getOpcode() == Opcodes.PUTFIELD
                && field.owner.equals(TREE)
                && field.name.equals(ALIAS.name())
                && field.desc.equals(ALIAS.descriptor())
                && value.owner.equals(INSTANCE)
                && value.name.equals("pose")
                && value.desc.equals(ALIAS.descriptor());
    }

    public ClassNode rewrite(ClassNode input, Map<FieldKey, NativeField> fields) {
        ClassNode output = new ClassNode(Opcodes.ASM9);
        input.accept(output);
        if (!output.name.equals(TREE)) {
            return output;
        }
        if (!fields.containsKey(new FieldKey(INSTANCE, "pose", "Lorg/joml/Matrix4f;"))) {
            throw new IllegalArgumentException("InstanceTree has no native pose plan");
        }
        for (var required : List.of(ALIAS, new FieldKey(TREE, "instance", 'L' + INSTANCE + ';'))) {
            FieldNode field =
                    output.fields.stream()
                            .filter(
                                    it ->
                                            it.name.equals(required.name())
                                                    && it.desc.equals(required.descriptor()))
                            .findFirst()
                            .orElseThrow();
            if ((field.access & (Opcodes.ACC_FINAL | Opcodes.ACC_STATIC)) != Opcodes.ACC_FINAL) {
                throw new IllegalArgumentException("InstanceTree cache shape changed");
            }
        }
        MethodNode constructor =
                output.methods.stream()
                        .filter(it -> it.name.equals("<init>") && it.desc.equals(CONSTRUCTOR))
                        .findFirst()
                        .orElseThrow();
        MethodSources sources = new MethodSources(TREE, constructor);
        int aliases = 0;
        for (AbstractInsnNode instruction : constructor.instructions) {
            if (!(instruction instanceof FieldInsnNode field)
                    || field.getOpcode() != Opcodes.PUTFIELD
                    || !field.name.equals(ALIAS.name())) {
                continue;
            }
            var frame = sources.before(field);
            var origin = sources.origin(frame.getStack(frame.getStackSize() - 1));
            if (origin instanceof FieldInsnNode value
                    && allowsStore(TREE, constructor, field, value)) {
                var receiver = sources.before(value);
                var instance = sources.origin(receiver.getStack(receiver.getStackSize() - 1));
                if (!(instance instanceof VarInsnNode load)
                        || load.getOpcode() != Opcodes.ALOAD
                        || load.var != 2) {
                    throw new IllegalArgumentException(
                            "InstanceTree pose cache is not borrowed from its instance parameter");
                }
                aliases++;
            }
        }
        if (aliases != 1) {
            throw new IllegalArgumentException(
                    "Unexpected InstanceTree pose alias count: " + aliases);
        }
        MethodNode animation =
                output.methods.stream()
                        .filter(
                                it ->
                                        it.name.equals("propagateAnimation")
                                                && it.desc.equals("(Lorg/joml/Matrix4fc;Z)V"))
                        .findFirst()
                        .orElseThrow();
        int commits = 0;
        for (AbstractInsnNode instruction : animation.instructions.toArray()) {
            if (!(instruction instanceof MethodInsnNode call)
                    || !call.owner.equals(INSTANCE)
                    || !call.name.equals("setChanged")
                    || !call.desc.equals("()V")) {
                continue;
            }
            InsnList publish = new InsnList();
            publish.add(new InsnNode(Opcodes.DUP));
            publish.add(new VarInsnNode(Opcodes.ALOAD, 0));
            publish.add(
                    new FieldInsnNode(Opcodes.GETFIELD, TREE, ALIAS.name(), ALIAS.descriptor()));
            publish.add(
                    new MethodInsnNode(
                            Opcodes.INVOKEVIRTUAL,
                            INSTANCE,
                            "setTransform",
                            "(Lorg/joml/Matrix4fc;)L" + INSTANCE + ';',
                            false));
            publish.add(new InsnNode(Opcodes.POP));
            animation.instructions.insertBefore(call, publish);
            commits++;
        }
        if (commits != 1) {
            throw new IllegalArgumentException(
                    "Unexpected InstanceTree animation commit count: " + commits);
        }
        animation.maxStack += 2;
        return output;
    }
}
