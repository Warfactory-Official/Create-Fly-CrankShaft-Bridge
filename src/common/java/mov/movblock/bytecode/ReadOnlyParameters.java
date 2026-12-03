package mov.movblock.bytecode;

import org.objectweb.asm.Opcodes;
import org.objectweb.asm.Type;
import org.objectweb.asm.tree.AbstractInsnNode;
import org.objectweb.asm.tree.FieldInsnNode;
import org.objectweb.asm.tree.InvokeDynamicInsnNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;
import org.objectweb.asm.tree.VarInsnNode;
import org.objectweb.asm.tree.analysis.SourceValue;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Proves that source helpers neither mutate nor export a borrowed JOML parameter. */
public final class ReadOnlyParameters {
    private final ClassIndex classes;
    private final Map<String, Boolean> results = new HashMap<>();
    private final Set<String> active = new HashSet<>();
    private final Map<String, List<String>> checkedReceivers = new HashMap<>();

    public ReadOnlyParameters(ClassIndex classes) {
        this.classes = classes;
    }

    public boolean verifiesReceiver(String actual, MethodInsnNode call, int... arguments) {
        if (!classes.isSubclass(actual, call.owner)) return false;
        for (int index : arguments) {
            if (!accepts(call, index, actual)) return false;
        }
        return arguments.length > 0;
    }

    boolean accepts(MethodInsnNode call, int argument) {
        return accepts(call, argument, null);
    }

    List<String> checkedReceiverTypes(MethodInsnNode call, int argument) {
        if (!classes.isNativeInstance(call.owner) || call.getOpcode() == Opcodes.INVOKESTATIC)
            return List.of();
        String key = call.owner + '.' + call.name + call.desc + ':' + argument;
        return checkedReceivers.computeIfAbsent(
                key,
                _ -> {
                    List<String> result = new ArrayList<>();
                    for (var node : classes.classes().values()) {
                        if ((node.access & (Opcodes.ACC_ABSTRACT | Opcodes.ACC_INTERFACE)) != 0
                                || !classes.isSubclass(node.name, call.owner)) continue;
                        if (!accepts(call, argument, node.name)) return List.of();
                        result.add(node.name);
                    }
                    return List.copyOf(result);
                });
    }

    private boolean accepts(MethodInsnNode call, int argument, String exactReceiver) {
        Type[] arguments = Type.getArgumentTypes(call.desc);
        if (!JomlOperations.readonlyType(arguments[argument])) {
            return false;
        }
        if (call.owner.startsWith("org/joml/")) {
            return true;
        }
        if (call.owner.equals(NamespaceRemapper.NATIVE + "lib/util/ExtraMemoryOps")
                || call.owner.equals(NamespaceRemapper.EMBEDDED + "lib/util/ExtraMemoryOps")) {
            return true;
        }
        String owner = exactReceiver == null ? call.owner : exactReceiver;
        MethodNode method = classes.findMethod(owner, call.name, call.desc);
        if (method == null || (method.access & (Opcodes.ACC_ABSTRACT | Opcodes.ACC_NATIVE)) != 0) {
            return false;
        }
        if (exactReceiver == null
                && call.getOpcode() != Opcodes.INVOKESTATIC
                && call.getOpcode() != Opcodes.INVOKESPECIAL
                && (method.access & (Opcodes.ACC_FINAL | Opcodes.ACC_PRIVATE)) == 0
                && (classes.classes().get(call.owner).access & Opcodes.ACC_FINAL) == 0) {
            return false;
        }
        String key =
                call.getOpcode()
                        + ":"
                        + owner
                        + '.'
                        + call.name
                        + call.desc
                        + ':'
                        + argument
                        + (exactReceiver == null ? ":dispatch" : ":exact");
        if (results.containsKey(key)) {
            return results.get(key);
        }
        if (!active.add(key)) {
            return false;
        }
        boolean safe;
        try {
            safe = prove(call, method, argument, exactReceiver);
        } finally {
            active.remove(key);
        }
        results.put(key, safe);
        return safe;
    }

    private boolean prove(
            MethodInsnNode call, MethodNode method, int argument, String exactReceiver) {
        int local = (method.access & Opcodes.ACC_STATIC) == 0 ? 1 : 0;
        Type[] parameters = Type.getArgumentTypes(method.desc);
        for (int i = 0; i < argument; i++) {
            local += parameters[i].getSize();
        }
        MethodSources sources = new MethodSources(call.owner, method);
        for (AbstractInsnNode instruction : method.instructions) {
            if (instruction instanceof MethodInsnNode nested) {
                if (nested.getOpcode() != Opcodes.INVOKESTATIC
                        && parameter(sources, sources.receiver(nested), local)
                        && !JomlOperations.readonlyReceiver(nested)) {
                    return false;
                }
                Type[] nestedArguments = Type.getArgumentTypes(nested.desc);
                String nestedReceiver =
                        exactReceiver != null
                                        && (nested.getOpcode() == Opcodes.INVOKEVIRTUAL
                                                || nested.getOpcode() == Opcodes.INVOKEINTERFACE)
                                        && thisReceiver(sources, nested)
                                ? exactReceiver
                                : null;
                for (int i = 0; i < nestedArguments.length; i++) {
                    if (parameter(sources, sources.argument(nested, i), local)
                            && !accepts(nested, i, nestedReceiver)) {
                        return false;
                    }
                }
            } else if (instruction instanceof FieldInsnNode field
                            && (field.getOpcode() == Opcodes.PUTFIELD
                                    || field.getOpcode() == Opcodes.PUTSTATIC)
                    || instruction.getOpcode() == Opcodes.ARETURN
                    || instruction.getOpcode() == Opcodes.AASTORE) {
                var frame = sources.before(instruction);
                if (parameter(sources, frame.getStack(frame.getStackSize() - 1), local)
                        || instruction.getOpcode() == Opcodes.PUTFIELD
                                && parameter(
                                        sources, frame.getStack(frame.getStackSize() - 2), local)) {
                    return false;
                }
            } else if (instruction instanceof InvokeDynamicInsnNode lambda) {
                var frame = sources.before(lambda);
                int count = Type.getArgumentTypes(lambda.desc).length;
                for (int i = 0; i < count; i++) {
                    if (parameter(
                            sources, frame.getStack(frame.getStackSize() - count + i), local)) {
                        return false;
                    }
                }
            }
        }
        return true;
    }

    private static boolean thisReceiver(MethodSources sources, MethodInsnNode call) {
        var origins = sources.origins(sources.receiver(call));
        return origins.size() == 1
                && origins.iterator().next() instanceof VarInsnNode local
                && local.getOpcode() == Opcodes.ALOAD
                && local.var == 0
                && sources.before(local).getLocal(0).insns.isEmpty();
    }

    private static boolean parameter(MethodSources sources, SourceValue value, int local) {
        return parameter(sources, value, local, Collections.newSetFromMap(new IdentityHashMap<>()));
    }

    private static boolean parameter(
            MethodSources sources, SourceValue value, int local, Set<AbstractInsnNode> visited) {
        for (AbstractInsnNode origin : sources.origins(value)) {
            if (!visited.add(origin)) {
                continue;
            }
            if (origin instanceof VarInsnNode variable
                    && variable.getOpcode() == Opcodes.ALOAD
                    && variable.var == local) {
                return true;
            }
            if (origin instanceof MethodInsnNode call
                    && Type.getReturnType(call.desc).getSort() >= Type.ARRAY) {
                if (call.getOpcode() != Opcodes.INVOKESTATIC
                        && parameter(sources, sources.receiver(call), local, visited)) {
                    return true;
                }
                for (int i = 0; i < Type.getArgumentTypes(call.desc).length; i++) {
                    if (parameter(sources, sources.argument(call, i), local, visited)) {
                        return true;
                    }
                }
            }
        }
        return false;
    }
}
