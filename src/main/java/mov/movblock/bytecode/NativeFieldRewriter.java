package mov.movblock.bytecode;

import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.ConstantDynamic;
import org.objectweb.asm.Handle;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.Type;
import org.objectweb.asm.tree.AbstractInsnNode;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.FieldInsnNode;
import org.objectweb.asm.tree.InsnList;
import org.objectweb.asm.tree.InsnNode;
import org.objectweb.asm.tree.IntInsnNode;
import org.objectweb.asm.tree.InvokeDynamicInsnNode;
import org.objectweb.asm.tree.LdcInsnNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;
import org.objectweb.asm.tree.VarInsnNode;

import java.util.Map;

public final class NativeFieldRewriter {
    private final ClassIndex hierarchy;
    private final Map<FieldKey, NativeField> fields;
    private final Map<FieldKey, NativeField> storage;

    public NativeFieldRewriter(ClassIndex hierarchy, Map<FieldKey, NativeField> fields) {
        this(hierarchy, fields, fields);
    }

    public NativeFieldRewriter(
            ClassIndex hierarchy,
            Map<FieldKey, NativeField> fields,
            Map<FieldKey, NativeField> storage) {
        this.hierarchy = hierarchy;
        this.fields = Map.copyOf(fields);
        this.storage = Map.copyOf(storage);
    }

    public ClassNode rewrite(ClassNode input) {
        if (fields.values().stream().anyMatch(NativeField::composite)) {
            throw new IllegalArgumentException(
                    "Mutable object storage requires mutation/alias conversion before scalar field removal");
        }
        ClassNode output = new ClassNode(Opcodes.ASM9);
        input.accept(output);
        output.fields.removeIf(
                field -> {
                    boolean converted =
                            fields.containsKey(new FieldKey(output.name, field.name, field.desc));
                    if (converted && (field.access & Opcodes.ACC_STATIC) != 0) {
                        throw new IllegalArgumentException(
                                "Cannot convert static field: " + output.name + '.' + field.name);
                    }
                    return converted;
                });
        for (MethodNode method : output.methods) {
            for (AbstractInsnNode instruction : method.instructions.toArray()) {
                if (instruction instanceof LdcInsnNode literal) {
                    rejectFieldHandle(literal.cst);
                }
                if (instruction instanceof InvokeDynamicInsnNode lambda) {
                    rejectFieldHandle(lambda.bsm);
                    for (Object argument : lambda.bsmArgs) {
                        rejectFieldHandle(argument);
                    }
                }
                if (!(instruction instanceof FieldInsnNode access)) {
                    continue;
                }
                NativeField storage =
                        fields.get(
                                hierarchy.resolveField(
                                        new FieldKey(access.owner, access.name, access.desc)));
                if (storage == null) {
                    continue;
                }
                if (access.getOpcode() != Opcodes.GETFIELD
                        && access.getOpcode() != Opcodes.PUTFIELD) {
                    throw new IllegalArgumentException(
                            "Cannot convert static field at "
                                    + output.name
                                    + '.'
                                    + method.name
                                    + ": "
                                    + storage.key());
                }
                // Emit current-address queries first; the final pass reuses them within stable
                // regions.
                InsnList replacement = new InsnList();
                Type value = Type.getType(access.desc);
                int local = method.maxLocals;
                AbstractInsnNode immediate = access.getPrevious();
                boolean reloadValue =
                        access.getOpcode() == Opcodes.PUTFIELD && simpleValue(immediate, value);
                if (access.getOpcode() == Opcodes.PUTFIELD) {
                    if (reloadValue) {
                        method.instructions.remove(immediate);
                    } else {
                        method.maxLocals += value.getSize();
                        replacement.add(new VarInsnNode(value.getOpcode(Opcodes.ISTORE), local));
                    }
                }
                NativePointerAccess.emit(replacement, hierarchy, access.owner);
                if (storage.offset() != 0) {
                    replacement.add(new LdcInsnNode((long) storage.offset()));
                    replacement.add(new InsnNode(Opcodes.LADD));
                }
                if (storage.suffix().equals("Packed2x16")) {
                    int pointer = method.maxLocals;
                    method.maxLocals += 2;
                    replacement.add(new VarInsnNode(Opcodes.LSTORE, pointer));
                    replacement.add(new VarInsnNode(Opcodes.LLOAD, pointer));
                    if (access.getOpcode() == Opcodes.PUTFIELD) {
                        replacement.add(
                                reloadValue
                                        ? immediate.clone(null)
                                        : new VarInsnNode(Opcodes.ILOAD, local));
                        replacement.add(new InsnNode(Opcodes.I2S));
                        replacement.add(
                                new MethodInsnNode(
                                        Opcodes.INVOKESTATIC,
                                        "org/lwjgl/system/MemoryUtil",
                                        "memPutShort",
                                        "(JS)V",
                                        false));
                        replacement.add(new VarInsnNode(Opcodes.LLOAD, pointer));
                        replacement.add(new LdcInsnNode(2L));
                        replacement.add(new InsnNode(Opcodes.LADD));
                        replacement.add(
                                reloadValue
                                        ? immediate.clone(null)
                                        : new VarInsnNode(Opcodes.ILOAD, local));
                        replacement.add(new IntInsnNode(Opcodes.BIPUSH, 16));
                        replacement.add(new InsnNode(Opcodes.IUSHR));
                        replacement.add(new InsnNode(Opcodes.I2S));
                        replacement.add(
                                new MethodInsnNode(
                                        Opcodes.INVOKESTATIC,
                                        "org/lwjgl/system/MemoryUtil",
                                        "memPutShort",
                                        "(JS)V",
                                        false));
                    } else {
                        replacement.add(
                                new MethodInsnNode(
                                        Opcodes.INVOKESTATIC,
                                        "org/lwjgl/system/MemoryUtil",
                                        "memGetShort",
                                        "(J)S",
                                        false));
                        replacement.add(new LdcInsnNode(0xFFFF));
                        replacement.add(new InsnNode(Opcodes.IAND));
                        replacement.add(new VarInsnNode(Opcodes.LLOAD, pointer));
                        replacement.add(new LdcInsnNode(2L));
                        replacement.add(new InsnNode(Opcodes.LADD));
                        replacement.add(
                                new MethodInsnNode(
                                        Opcodes.INVOKESTATIC,
                                        "org/lwjgl/system/MemoryUtil",
                                        "memGetShort",
                                        "(J)S",
                                        false));
                        replacement.add(new IntInsnNode(Opcodes.BIPUSH, 16));
                        replacement.add(new InsnNode(Opcodes.ISHL));
                        replacement.add(new InsnNode(Opcodes.IOR));
                    }
                    method.instructions.insertBefore(access, replacement);
                    method.instructions.remove(access);
                    continue;
                }
                if (access.getOpcode() == Opcodes.PUTFIELD) {
                    replacement.add(
                            reloadValue
                                    ? immediate
                                    : new VarInsnNode(value.getOpcode(Opcodes.ILOAD), local));
                    replacement.add(
                            new MethodInsnNode(
                                    Opcodes.INVOKESTATIC,
                                    "org/lwjgl/system/MemoryUtil",
                                    "memPut" + storage.suffix(),
                                    "(J" + access.desc + ")V",
                                    false));
                } else {
                    replacement.add(
                            new MethodInsnNode(
                                    Opcodes.INVOKESTATIC,
                                    "org/lwjgl/system/MemoryUtil",
                                    "memGet" + storage.suffix(),
                                    "(J)" + access.desc,
                                    false));
                }
                method.instructions.insertBefore(access, replacement);
                method.instructions.remove(access);
            }
        }
        new NativePointerLocals(hierarchy, storage).rewrite(output);
        for (MethodNode method : output.methods) {
            for (AbstractInsnNode instruction : method.instructions.toArray()) {
                if (instruction.getOpcode() == Opcodes.POP
                        && instruction.getPrevious() instanceof VarInsnNode load
                        && load.getOpcode() == Opcodes.ALOAD) {
                    method.instructions.remove(load);
                    method.instructions.remove(instruction);
                }
            }
        }
        return output;
    }

    private static boolean simpleValue(AbstractInsnNode instruction, Type value) {
        if (instruction instanceof VarInsnNode load) {
            return load.getOpcode() == value.getOpcode(Opcodes.ILOAD);
        }
        if (instruction instanceof LdcInsnNode constant) {
            return constant.cst instanceof Number;
        }
        int opcode = instruction.getOpcode();
        return opcode >= Opcodes.ICONST_M1 && opcode <= Opcodes.DCONST_1
                || instruction instanceof IntInsnNode
                        && (opcode == Opcodes.BIPUSH || opcode == Opcodes.SIPUSH);
    }

    private void rejectFieldHandle(Object value) {
        if (value instanceof ConstantDynamic dynamic) {
            rejectFieldHandle(dynamic.getBootstrapMethod());
            for (int i = 0; i < dynamic.getBootstrapMethodArgumentCount(); i++) {
                rejectFieldHandle(dynamic.getBootstrapMethodArgument(i));
            }
        } else if (value instanceof Handle handle
                && handle.getTag() >= Opcodes.H_GETFIELD
                && handle.getTag() <= Opcodes.H_PUTSTATIC
                && fields.containsKey(
                        hierarchy.resolveField(
                                new FieldKey(
                                        handle.getOwner(), handle.getName(), handle.getDesc())))) {
            throw new IllegalArgumentException(
                    "Native field method handle needs explicit conversion: " + handle);
        }
    }

    public byte[] encode(ClassNode input, NamespaceRemapper remapper) {
        ClassNode rewritten = remapper.remap(rewrite(input));
        // The replacements preserve the operand stack at existing frame boundaries and add only
        // temporary locals.
        ClassWriter writer = new ClassWriter(ClassWriter.COMPUTE_MAXS);
        rewritten.accept(writer);
        return writer.toByteArray();
    }
}
