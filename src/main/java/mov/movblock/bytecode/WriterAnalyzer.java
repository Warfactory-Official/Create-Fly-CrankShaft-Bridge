package mov.movblock.bytecode;

import org.objectweb.asm.Handle;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.Type;
import org.objectweb.asm.tree.AbstractInsnNode;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.FieldInsnNode;
import org.objectweb.asm.tree.InvokeDynamicInsnNode;
import org.objectweb.asm.tree.JumpInsnNode;
import org.objectweb.asm.tree.LdcInsnNode;
import org.objectweb.asm.tree.LookupSwitchInsnNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;
import org.objectweb.asm.tree.TableSwitchInsnNode;
import org.objectweb.asm.tree.VarInsnNode;
import org.objectweb.asm.tree.analysis.Analyzer;
import org.objectweb.asm.tree.analysis.AnalyzerException;
import org.objectweb.asm.tree.analysis.Frame;
import org.objectweb.asm.tree.analysis.SourceInterpreter;
import org.objectweb.asm.tree.analysis.SourceValue;

import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

public final class WriterAnalyzer {
    public static final String WRITER = NamespaceRemapper.EMBEDDED + "api/instance/InstanceWriter";
    private final ClassIndex classes;

    public WriterAnalyzer(ClassIndex classes) {
        this.classes = classes;
    }

    public List<WriterPlan> discover() {
        Map<String, WriterPlan> writers = new TreeMap<>();
        for (ClassNode node : classes.classes().values()) {
            for (MethodNode method : node.methods) {
                for (AbstractInsnNode instruction : method.instructions) {
                    if (instruction instanceof InvokeDynamicInsnNode lambda
                            && Type.getReturnType(lambda.desc).equals(Type.getObjectType(WRITER))) {
                        if (!lambda.bsm.getOwner().equals("java/lang/invoke/LambdaMetafactory")
                                || lambda.bsmArgs.length != 3
                                || !(lambda.bsmArgs[1] instanceof Handle handle)) {
                            throw new IllegalArgumentException(
                                    "Unsupported writer bootstrap at "
                                            + node.name
                                            + '.'
                                            + method.name);
                        }
                        ClassNode implementation = classes.classes().get(handle.getOwner());
                        if (implementation == null) {
                            throw new IllegalArgumentException("Missing writer class: " + handle);
                        }
                        MethodNode body =
                                implementation.methods.stream()
                                        .filter(
                                                m ->
                                                        m.name.equals(handle.getName())
                                                                && m.desc.equals(handle.getDesc()))
                                        .findFirst()
                                        .orElseThrow();
                        String key = handle.getOwner() + '.' + handle.getName() + handle.getDesc();
                        writers.computeIfAbsent(key, ignored -> analyze(handle.getOwner(), body));
                    }
                }
            }
        }
        return List.copyOf(writers.values());
    }

    public WriterPlan analyze(String owner, MethodNode method) {
        List<String> blockers = new ArrayList<>();
        Map<FieldKey, NativeField> fields = new TreeMap<>();
        Type[] parameters = Type.getArgumentTypes(method.desc);
        String instance =
                parameters.length == 2 && parameters[1].getSort() == Type.OBJECT
                        ? parameters[1].getInternalName()
                        : "<unknown>";
        if ((method.access & Opcodes.ACC_STATIC) == 0
                || parameters.length != 2
                || !parameters[0].equals(Type.LONG_TYPE)
                || parameters[1].getSort() != Type.OBJECT
                || !Type.getReturnType(method.desc).equals(Type.VOID_TYPE)) {
            blockers.add(
                    "Writer must be a stateless static (long, Instance) -> void method; captured and instance writers need analysis");
            return new WriterPlan(owner, method.name, method.desc, instance, fields, 0, blockers);
        }

        Frame<SourceValue>[] frames;
        try {
            frames = new Analyzer<>(new SourceInterpreter()).analyze(owner, method);
        } catch (AnalyzerException exception) {
            throw new IllegalArgumentException(
                    "Cannot analyze writer " + owner + '.' + method.name, exception);
        }
        Map<AbstractInsnNode, Integer> indices = new IdentityHashMap<>();
        AbstractInsnNode[] instructions = method.instructions.toArray();
        for (int i = 0; i < instructions.length; i++) {
            indices.put(instructions[i], i);
        }
        int extent = 0;
        for (int i = 0; i < instructions.length; i++) {
            AbstractInsnNode instruction = instructions[i];
            if (instruction instanceof JumpInsnNode
                    || instruction instanceof TableSwitchInsnNode
                    || instruction instanceof LookupSwitchInsnNode
                    || !method.tryCatchBlocks.isEmpty()) {
                blockers.add("Control flow or exception handlers in writer at instruction " + i);
                continue;
            }
            if (instruction.getOpcode() >= 0
                    && !(instruction instanceof MethodInsnNode)
                    && instruction.getOpcode() != Opcodes.GETFIELD
                    && instruction.getOpcode() != Opcodes.LADD
                    && instruction.getOpcode() != Opcodes.LCONST_0
                    && instruction.getOpcode() != Opcodes.LCONST_1
                    && instruction.getOpcode() != Opcodes.RETURN
                    && !(instruction instanceof LdcInsnNode)
                    && !(instruction instanceof VarInsnNode load
                            && (load.getOpcode() == Opcodes.LLOAD && load.var == 0
                                    || load.getOpcode() == Opcodes.ALOAD && load.var == 2))) {
                blockers.add(
                        "Unsupported writer instruction "
                                + instruction.getOpcode()
                                + " at instruction "
                                + i);
                continue;
            }
            if (!(instruction instanceof MethodInsnNode call)) {
                continue;
            }
            Frame<SourceValue> frame = frames[i];
            if (frame == null) {
                blockers.add("Unreachable memory operation at instruction " + i);
                continue;
            }
            String descriptor =
                    Type.getArgumentTypes(call.desc).length == 2
                            ? Type.getArgumentTypes(call.desc)[1].getDescriptor()
                            : "";
            String suffix =
                    descriptor.length() == 1
                            ? switch (descriptor) {
                                case "B" -> "Byte";
                                case "S" -> "Short";
                                case "I" -> "Int";
                                case "J" -> "Long";
                                case "F" -> "Float";
                                case "D" -> "Double";
                                default -> "";
                            }
                            : "";
            boolean scalar =
                    call.getOpcode() == Opcodes.INVOKESTATIC
                            && call.owner.equals("org/lwjgl/system/MemoryUtil")
                            && !suffix.isEmpty()
                            && call.name.equals("memPut" + suffix)
                            && call.desc.equals("(J" + descriptor + ")V");
            boolean helper =
                    call.getOpcode() == Opcodes.INVOKESTATIC
                            && (call.owner.equals(
                                            NamespaceRemapper.EMBEDDED + "lib/util/ExtraMemoryOps")
                                    || call.owner.equals(
                                            NamespaceRemapper.NATIVE + "lib/util/ExtraMemoryOps"));
            if (helper) {
                suffix =
                        switch (call.name + call.desc) {
                            case "put2x16(JI)V" -> "Packed2x16";
                            case "putQuaternionf(JLorg/joml/Quaternionfc;)V" -> "Quaternionf";
                            case "putMatrix3f(JLorg/joml/Matrix3fc;)V" -> "Matrix3f";
                            case "putMatrix4f(JLorg/joml/Matrix4fc;)V" -> "Matrix4f";
                            case "putVector2f(JLorg/joml/Vector2fc;)V" -> "Vector2f";
                            case "putVector3f(JLorg/joml/Vector3fc;)V" -> "Vector3f";
                            case "putVector4f(JLorg/joml/Vector4fc;)V" -> "Vector4f";
                            default -> "";
                        };
            }
            if (!scalar && (!helper || suffix.isEmpty())) {
                blockers.add(
                        "Unsupported writer operation "
                                + call.owner
                                + '.'
                                + call.name
                                + call.desc
                                + " at instruction "
                                + i);
                continue;
            }
            try {
                int offset = address(frame.getStack(frame.getStackSize() - 2), frames, indices);
                FieldKey key =
                        classes.resolveField(
                                field(frame.getStack(frame.getStackSize() - 1), frames, indices));
                int bytes =
                        switch (suffix) {
                            case "Byte" -> 1;
                            case "Short" -> 2;
                            case "Int", "Float", "Packed2x16" -> 4;
                            case "Long", "Double", "Vector2f" -> 8;
                            case "Quaternionf", "Vector4f" -> 16;
                            case "Matrix3f" -> 36;
                            case "Matrix4f" -> 64;
                            case "Vector3f" -> 12;
                            default -> throw new AssertionError(suffix);
                        };
                NativeField storage = new NativeField(key, offset, suffix, bytes);
                NativeField previous = fields.putIfAbsent(key, storage);
                if (previous != null && !previous.equals(storage)) {
                    blockers.add("Field has multiple native representations: " + key);
                }
                for (NativeField other : fields.values()) {
                    if (!other.key().equals(key)
                            && offset < other.offset() + other.bytes()
                            && other.offset() < offset + bytes) {
                        blockers.add("Overlapping native fields: " + key + " and " + other.key());
                    }
                }
                extent = Math.max(extent, offset + bytes);
            } catch (IllegalArgumentException exception) {
                blockers.add(exception.getMessage() + " at instruction " + i);
            }
        }
        if (fields.isEmpty()) {
            blockers.add("No supported field stores found");
        }
        return new WriterPlan(
                owner,
                method.name,
                method.desc,
                instance,
                fields,
                extent,
                blockers.stream().distinct().toList());
    }

    private static AbstractInsnNode producer(SourceValue value) {
        if (value.insns.size() != 1) {
            throw new IllegalArgumentException("Merged or unknown writer operand");
        }
        return value.insns.iterator().next();
    }

    private static int address(
            SourceValue value,
            Frame<SourceValue>[] frames,
            Map<AbstractInsnNode, Integer> indices) {
        AbstractInsnNode instruction = producer(value);
        if (instruction instanceof VarInsnNode load
                && load.getOpcode() == Opcodes.LLOAD
                && load.var == 0) {
            return 0;
        }
        if (instruction.getOpcode() == Opcodes.LADD) {
            Frame<SourceValue> frame = frames[indices.get(instruction)];
            return Math.addExact(
                    address(frame.getStack(frame.getStackSize() - 2), frames, indices),
                    Math.toIntExact(constant(frame.getStack(frame.getStackSize() - 1))));
        }
        throw new IllegalArgumentException(
                "Memory destination is not the writer pointer plus a constant offset");
    }

    private static long constant(SourceValue value) {
        AbstractInsnNode instruction = producer(value);
        if (instruction instanceof LdcInsnNode literal && literal.cst instanceof Long number) {
            return number;
        }
        if (instruction.getOpcode() == Opcodes.LCONST_0) {
            return 0;
        }
        if (instruction.getOpcode() == Opcodes.LCONST_1) {
            return 1;
        }
        throw new IllegalArgumentException("Nonconstant native field offset");
    }

    private static FieldKey field(
            SourceValue value,
            Frame<SourceValue>[] frames,
            Map<AbstractInsnNode, Integer> indices) {
        AbstractInsnNode instruction = producer(value);
        if (instruction instanceof FieldInsnNode field && field.getOpcode() == Opcodes.GETFIELD) {
            Frame<SourceValue> frame = frames[indices.get(instruction)];
            AbstractInsnNode receiver = producer(frame.getStack(frame.getStackSize() - 1));
            if (receiver instanceof VarInsnNode load
                    && load.getOpcode() == Opcodes.ALOAD
                    && load.var == 2) {
                return new FieldKey(field.owner, field.name, field.desc);
            }
        }
        throw new IllegalArgumentException(
                "Writer value is not a direct field of its instance parameter");
    }
}
