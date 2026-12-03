package mov.movblock.bytecode;

import org.objectweb.asm.ConstantDynamic;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.Type;
import org.objectweb.asm.tree.AbstractInsnNode;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.FieldInsnNode;
import org.objectweb.asm.tree.InsnList;
import org.objectweb.asm.tree.InsnNode;
import org.objectweb.asm.tree.InvokeDynamicInsnNode;
import org.objectweb.asm.tree.LdcInsnNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;
import org.objectweb.asm.tree.VarInsnNode;
import org.objectweb.asm.tree.analysis.Analyzer;
import org.objectweb.asm.tree.analysis.AnalyzerException;
import org.objectweb.asm.tree.analysis.Frame;
import org.objectweb.asm.tree.analysis.SourceInterpreter;
import org.objectweb.asm.tree.analysis.SourceValue;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Reuses native handle pointers within straight-line regions that cannot relocate storage. */
final class NativePointerLocals {
    private static final String HANDLE = NamespaceRemapper.NATIVE + "api/instance/InstanceHandle";
    private final ClassIndex hierarchy;
    private final Map<FieldKey, NativeField> storage;

    NativePointerLocals(ClassIndex hierarchy, Map<FieldKey, NativeField> storage) {
        this.hierarchy = hierarchy;
        this.storage = storage;
    }

    void rewrite(ClassNode node) {
        for (MethodNode method : node.methods) {
            Map<AbstractInsnNode, MethodInsnNode> queries = new IdentityHashMap<>();
            for (AbstractInsnNode instruction : method.instructions) {
                if (instruction instanceof MethodInsnNode handle
                        && handle.getOpcode() == Opcodes.INVOKEVIRTUAL
                        && handle.name.equals("handle")
                        && handle.desc.equals("()L" + HANDLE + ';')
                        && hierarchy.isNativeInstance(handle.owner)
                        && handle.getNext() instanceof MethodInsnNode pointer
                        && pointer.getOpcode() == Opcodes.INVOKEINTERFACE
                        && pointer.owner.equals(HANDLE)
                        && pointer.name.equals("slabPtr")
                        && pointer.desc.equals("()J")) {
                    queries.put(handle, pointer);
                }
            }
            if (queries.size() < 2) {
                continue;
            }
            rewrite(node.name, method, queries);
        }
    }

    private void rewrite(
            String owner, MethodNode method, Map<AbstractInsnNode, MethodInsnNode> queries) {
        AbstractInsnNode[] original = method.instructions.toArray();
        Frame<SourceValue>[] frames;
        try {
            frames = new Analyzer<>(new ReceiverSources()).analyzeAndComputeMaxs(owner, method);
        } catch (AnalyzerException exception) {
            throw new IllegalArgumentException(
                    "Cannot analyze native pointer lifetime in "
                            + owner
                            + '.'
                            + method.name
                            + method.desc,
                    exception);
        }
        MethodFlow flow = new MethodFlow(method);
        Map<SourceValue, List<Query>> live = new HashMap<>();
        List<List<Query>> groups = new ArrayList<>();
        for (int i = 0; i < original.length; i++) {
            AbstractInsnNode instruction = original[i];
            MethodInsnNode pointer = queries.get(instruction);
            if (pointer != null) {
                Frame<SourceValue> frame = frames[i];
                if (frame != null) {
                    SourceValue receiver = frame.getStack(frame.getStackSize() - 1);
                    if (receiver.insns.size() == 1) {
                        List<Query> group = live.get(receiver);
                        if (group == null) {
                            group = new ArrayList<>();
                            live.put(receiver, group);
                            groups.add(group);
                        }
                        group.add(new Query((MethodInsnNode) instruction, pointer));
                    }
                }
                i++; // The adjacent slabPtr call belongs to this query, not a relocation boundary.
            } else if (flow.boundary(instruction)
                    || instruction instanceof InvokeDynamicInsnNode
                    || instruction instanceof LdcInsnNode constant
                            && constant.cst instanceof ConstantDynamic
                    || instruction instanceof MethodInsnNode call
                            && !memoryAccess(call)
                            && !stableSpriteGetter(method, call)
                            && !ownedOperation(call, frames[i])
                    // Class initialization can invoke arbitrary code before a later field access.
                    || instruction.getOpcode() == Opcodes.GETSTATIC
                    || instruction.getOpcode() == Opcodes.NEW
                    || instruction.getOpcode() == Opcodes.PUTFIELD
                    || instruction.getOpcode() == Opcodes.PUTSTATIC
                    || instruction.getOpcode() >= Opcodes.IASTORE
                            && instruction.getOpcode() <= Opcodes.SASTORE
                    || instruction.getOpcode() == Opcodes.MONITORENTER
                    || instruction.getOpcode() == Opcodes.MONITOREXIT) {
                live.clear();
            }
        }
        for (List<Query> group : groups) {
            if (group.size() < 2) {
                continue;
            }
            int local = method.maxLocals;
            method.maxLocals += 2;
            InsnList capture = new InsnList();
            capture.add(new InsnNode(Opcodes.DUP2));
            capture.add(new VarInsnNode(Opcodes.LSTORE, local));
            method.instructions.insert(group.getFirst().pointer(), capture);
            for (int i = 1; i < group.size(); i++) {
                Query query = group.get(i);
                InsnList reuse = new InsnList();
                // Keep receiver evaluation and its side effects; only the address query is elided.
                reuse.add(new InsnNode(Opcodes.POP));
                reuse.add(new VarInsnNode(Opcodes.LLOAD, local));
                method.instructions.insertBefore(query.handle(), reuse);
                method.instructions.remove(query.handle());
                method.instructions.remove(query.pointer());
            }
        }
    }

    private static boolean stableSpriteGetter(MethodNode method, MethodInsnNode call) {
        if (!method.name.equals("createBridge$stableSpriteShift")) return false;
        return call.owner.equals("com/zurrtum/create/client/catnip/render/SpriteShiftEntry")
                        && (call.name.equals("getOriginal") || call.name.equals("getTarget"))
                || call.owner.equals("net/minecraft/client/renderer/texture/TextureAtlasSprite")
                        && Set.of("getU0", "getU1", "getV0", "getV1").contains(call.name);
    }

    private boolean ownedOperation(MethodInsnNode call, Frame<SourceValue> frame) {
        if (frame == null) return false;
        Type[] arguments = Type.getArgumentTypes(call.desc);
        if (call.getOpcode() == Opcodes.INVOKESTATIC
                && call.owner.equals(NamespaceRemapper.NATIVE + "lib/util/ExtraMemoryOps")
                && Set.of(
                                "putMatrix4f",
                                "putMatrix3f",
                                "putQuaternionf",
                                "putVector2f",
                                "putVector3f",
                                "putVector4f")
                        .contains(call.name)
                && arguments.length == 2) {
            return owned(frame.getStack(frame.getStackSize() - 1));
        }
        if (JomlOperations.primitiveTransform(call))
            return owned(frame.getStack(frame.getStackSize() - arguments.length));
        return call.getOpcode() != Opcodes.INVOKESTATIC
                && JomlOperations.inPlace(call)
                && Arrays.stream(arguments).allMatch(type -> type.getSort() < Type.ARRAY)
                && owned(frame.getStack(frame.getStackSize() - arguments.length - 1));
    }

    private boolean owned(SourceValue value) {
        if (value.insns.size() != 1) return false;
        AbstractInsnNode origin = value.insns.iterator().next();
        if (!(origin instanceof FieldInsnNode field) || field.getOpcode() != Opcodes.GETFIELD)
            return false;
        NativeField nativeField =
                storage.get(
                        hierarchy.resolveField(new FieldKey(field.owner, field.name, field.desc)));
        return nativeField != null && nativeField.composite();
    }

    private static boolean memoryAccess(MethodInsnNode call) {
        return call.getOpcode() == Opcodes.INVOKESTATIC
                && call.owner.equals("org/lwjgl/system/MemoryUtil")
                && (call.name.startsWith("memGet") || call.name.startsWith("memPut"))
                && Arrays.stream(Type.getArgumentTypes(call.desc))
                        .allMatch(type -> type.getSort() < Type.ARRAY);
    }

    private record Query(MethodInsnNode handle, MethodInsnNode pointer) {}

    private static final class ReceiverSources extends SourceInterpreter {
        ReceiverSources() {
            super(Opcodes.ASM9);
        }

        @Override
        public SourceValue newParameterValue(boolean instanceMethod, int local, Type type) {
            // Distinct parameter origins keep two instance arguments separate, even at joins.
            return new SourceValue(type.getSize(), new VarInsnNode(Opcodes.ALOAD, local));
        }

        @Override
        public SourceValue copyOperation(AbstractInsnNode instruction, SourceValue value) {
            return value;
        }

        @Override
        public SourceValue unaryOperation(AbstractInsnNode instruction, SourceValue value) {
            return instruction.getOpcode() == Opcodes.CHECKCAST
                    ? value
                    : super.unaryOperation(instruction, value);
        }
    }
}
