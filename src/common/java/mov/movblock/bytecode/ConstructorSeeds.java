package mov.movblock.bytecode;

import org.objectweb.asm.Opcodes;
import org.objectweb.asm.Type;
import org.objectweb.asm.tree.AbstractInsnNode;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.FieldInsnNode;
import org.objectweb.asm.tree.InsnList;
import org.objectweb.asm.tree.InsnNode;
import org.objectweb.asm.tree.IntInsnNode;
import org.objectweb.asm.tree.JumpInsnNode;
import org.objectweb.asm.tree.LdcInsnNode;
import org.objectweb.asm.tree.LookupSwitchInsnNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;
import org.objectweb.asm.tree.TableSwitchInsnNode;
import org.objectweb.asm.tree.TypeInsnNode;
import org.objectweb.asm.tree.VarInsnNode;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/**
 * Native instancers construct the Java object before assigning storage; defaults belong in the
 * seed.
 */
public final class ConstructorSeeds {
    private record Store(int offset, String suffix, AbstractInsnNode value) {
        Store(NativeField field, AbstractInsnNode value) {
            this(field.offset(), field.suffix(), value);
        }
    }

    private final ClassIndex classes;
    private final Map<FieldKey, NativeField> fields;
    private final Map<String, List<Store>> defaults = new TreeMap<>();

    public ConstructorSeeds(ClassIndex classes, List<WriterPlan> plans) {
        this.classes = classes;
        fields = NativeStoragePlan.compile(plans).fields();
        Map<String, List<Store>> constructors = new TreeMap<>();
        for (ClassNode node : classes.classes().values()) {
            if (classes.isNativeInstance(node.name)) {
                constructors.put(node.name, constructorDefaults(node));
            }
        }
        Set<String> seededClasses = new HashSet<>();
        for (WriterPlan plan : plans) {
            if (!classes.isNativeInstance(plan.instanceType())) {
                continue;
            }
            Deque<String> ancestors = new ArrayDeque<>();
            String owner = plan.instanceType();
            while (classes.classes().containsKey(owner)) {
                ancestors.push(owner);
                owner = classes.classes().get(owner).superName;
                if (owner == null) {
                    break;
                }
            }
            List<Store> stores = new ArrayList<>();
            for (String ancestor : ancestors) {
                seededClasses.add(ancestor);
                stores.addAll(constructors.getOrDefault(ancestor, List.of()));
            }
            defaults.put(plan.location(), List.copyOf(stores));
        }
        constructors.forEach(
                (owner, stores) -> {
                    if (!stores.isEmpty() && !seededClasses.contains(owner)) {
                        throw unsupported(
                                classes.classes().get(owner),
                                "no registered seed for constructor defaults");
                    }
                });
    }

    private List<Store> constructorDefaults(ClassNode node) {
        List<Store> stores = new ArrayList<>();
        int count = 0;
        for (MethodNode method : node.methods) {
            if (!method.name.equals("<init>")) {
                continue;
            }
            count++;
            MethodSources sources = new MethodSources(node.name, method);
            for (AbstractInsnNode instruction : method.instructions) {
                if (instruction instanceof JumpInsnNode
                        || instruction instanceof TableSwitchInsnNode
                        || instruction instanceof LookupSwitchInsnNode
                        || !method.tryCatchBlocks.isEmpty()) {
                    throw unsupported(node, "constructor control flow");
                }
                if (instruction instanceof FieldInsnNode access) {
                    NativeField field = storage(access);
                    if (field == null) {
                        continue;
                    }
                    var frame = sources.before(access);
                    if (access.getOpcode() != Opcodes.PUTFIELD
                            || !isThisReference(
                                    sources.origin(frame.getStack(frame.getStackSize() - 2)))) {
                        throw unsupported(
                                node, "native field access before allocation: " + field.key());
                    }
                    AbstractInsnNode value =
                            sources.origin(frame.getStack(frame.getStackSize() - 1));
                    if (field.composite()) {
                        if (!(value instanceof TypeInsnNode allocation)
                                || allocation.getOpcode() != Opcodes.NEW
                                || !field.key().descriptor().equals('L' + allocation.desc + ';')) {
                            throw unsupported(node, "borrowed object default: " + field.key());
                        }
                        MethodInsnNode initializer =
                                findJomlConstructor(method, sources, allocation);
                        if (!initializer.desc.equals("()V")) {
                            throw unsupported(node, "non-default JOML constructor: " + field.key());
                        }
                        for (int component : identityComponents(field.suffix())) {
                            stores.add(
                                    new Store(
                                            field.offset() + component * 4,
                                            "Float",
                                            new InsnNode(Opcodes.FCONST_1)));
                        }
                    } else {
                        if (!isSeedConstant(value)) {
                            throw unsupported(node, "non-constant default: " + field.key());
                        }
                        stores.add(new Store(field, value));
                    }
                } else if (instruction instanceof MethodInsnNode call
                        && call.getOpcode() != Opcodes.INVOKESTATIC
                        && !call.name.equals("<init>")
                        && isThisReference(sources.origin(sources.receiver(call)))) {
                    throw unsupported(node, "instance method before allocation: " + call.name);
                }
            }
        }
        if (count > 1 && !stores.isEmpty()) {
            throw unsupported(node, "multiple constructors with native defaults");
        }
        return List.copyOf(stores);
    }

    private static MethodInsnNode findJomlConstructor(
            MethodNode method, MethodSources sources, TypeInsnNode allocation) {
        return Arrays.stream(method.instructions.toArray())
                .filter(
                        it ->
                                it instanceof MethodInsnNode call
                                        && call.name.equals("<init>")
                                        && call.owner.equals(allocation.desc)
                                        && sources.origin(sources.receiver(call)) == allocation)
                .map(it -> (MethodInsnNode) it)
                .findFirst()
                .orElseThrow();
    }

    private NativeField storage(FieldInsnNode access) {
        return fields.get(
                classes.resolveField(new FieldKey(access.owner, access.name, access.desc)));
    }

    private boolean isSeedConstant(AbstractInsnNode value) {
        int opcode = value.getOpcode();
        if (opcode >= Opcodes.ICONST_M1 && opcode <= Opcodes.DCONST_1
                || opcode == Opcodes.BIPUSH
                || opcode == Opcodes.SIPUSH
                || value instanceof LdcInsnNode constant && constant.cst instanceof Number) {
            return true;
        }
        if (value instanceof FieldInsnNode field && opcode == Opcodes.GETSTATIC) {
            if (field.owner.equals("net/minecraft/client/renderer/texture/OverlayTexture")
                    && field.name.equals("NO_OVERLAY")
                    && field.desc.equals("I")) {
                return true;
            }
            ClassNode owner = classes.classes().get(field.owner);
            return owner != null
                    && owner.fields.stream()
                            .anyMatch(
                                    it ->
                                            it.name.equals(field.name)
                                                    && it.desc.equals(field.desc)
                                                    && (it.access
                                                                    & (Opcodes.ACC_STATIC
                                                                            | Opcodes.ACC_FINAL))
                                                            == (Opcodes.ACC_STATIC
                                                                    | Opcodes.ACC_FINAL)
                                                    && Type.getType(it.desc).getSort()
                                                            >= Type.BOOLEAN
                                                    && Type.getType(it.desc).getSort()
                                                            <= Type.DOUBLE);
        }
        return false;
    }

    private static boolean isThisReference(AbstractInsnNode origin) {
        return origin instanceof VarInsnNode load
                && load.getOpcode() == Opcodes.ALOAD
                && load.var == 0;
    }

    private static int[] identityComponents(String suffix) {
        // The seed clears all bytes first; default JOML constructors only need these unit
        // components.
        return switch (suffix) {
            case "Matrix4f" -> new int[] {0, 5, 10, 15};
            case "Matrix3f" -> new int[] {0, 4, 8};
            case "Quaternionf", "Vector4f" -> new int[] {3};
            case "Vector2f", "Vector3f" -> new int[0];
            default -> throw new IllegalArgumentException("Unsupported JOML default: " + suffix);
        };
    }

    public ClassNode defer(ClassNode input) {
        ClassNode output = new ClassNode(Opcodes.ASM9);
        input.accept(output);
        if (!classes.isNativeInstance(output.name)) {
            return output;
        }
        for (MethodNode method : output.methods) {
            if (!method.name.equals("<init>")) {
                continue;
            }
            for (AbstractInsnNode instruction : method.instructions.toArray()) {
                if (!(instruction instanceof FieldInsnNode access)
                        || access.getOpcode() != Opcodes.PUTFIELD) {
                    continue;
                }
                NativeField field = storage(access);
                if (field == null || field.composite()) {
                    continue;
                }
                InsnList discard = new InsnList();
                discard.add(
                        new InsnNode(
                                Type.getType(access.desc).getSize() == 2
                                        ? Opcodes.POP2
                                        : Opcodes.POP));
                discard.add(new InsnNode(Opcodes.POP));
                method.instructions.insertBefore(access, discard);
                method.instructions.remove(access);
            }
        }
        return output;
    }

    public void emit(InsnList code, WriterPlan plan) {
        for (Store store : defaults.getOrDefault(plan.location(), List.of())) {
            if (store.suffix().equals("Packed2x16")) {
                for (int half = 0; half < 2; half++) {
                    emitPointer(code, store.offset() + half * 2);
                    code.add(store.value().clone(new HashMap<>()));
                    if (half == 1) {
                        code.add(new IntInsnNode(Opcodes.BIPUSH, 16));
                        code.add(new InsnNode(Opcodes.IUSHR));
                    }
                    code.add(new InsnNode(Opcodes.I2S));
                    code.add(
                            new MethodInsnNode(
                                    Opcodes.INVOKESTATIC,
                                    "org/lwjgl/system/MemoryUtil",
                                    "memPutShort",
                                    "(JS)V",
                                    false));
                }
            } else {
                emitPointer(code, store.offset());
                code.add(store.value().clone(new HashMap<>()));
                String descriptor =
                        switch (store.suffix()) {
                            case "Byte" -> "B";
                            case "Short" -> "S";
                            case "Int" -> "I";
                            case "Long" -> "J";
                            case "Float" -> "F";
                            case "Double" -> "D";
                            default ->
                                    throw new IllegalArgumentException(
                                            "Unsupported seed store: " + store);
                        };
                code.add(
                        new MethodInsnNode(
                                Opcodes.INVOKESTATIC,
                                "org/lwjgl/system/MemoryUtil",
                                "memPut" + store.suffix(),
                                "(J" + descriptor + ")V",
                                false));
            }
        }
    }

    private static void emitPointer(InsnList code, int offset) {
        code.add(new VarInsnNode(Opcodes.LLOAD, 0));
        if (offset != 0) {
            code.add(new LdcInsnNode((long) offset));
            code.add(new InsnNode(Opcodes.LADD));
        }
    }

    private static IllegalArgumentException unsupported(ClassNode owner, String reason) {
        return new IllegalArgumentException(
                "Unsupported native constructor in " + owner.name + ": " + reason);
    }
}
