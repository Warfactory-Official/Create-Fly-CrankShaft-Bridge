package mov.movblock.bytecode;

import org.objectweb.asm.ConstantDynamic;
import org.objectweb.asm.Handle;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.Type;
import org.objectweb.asm.tree.AbstractInsnNode;
import org.objectweb.asm.tree.FieldInsnNode;
import org.objectweb.asm.tree.InvokeDynamicInsnNode;
import org.objectweb.asm.tree.LdcInsnNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;
import org.objectweb.asm.tree.VarInsnNode;
import org.objectweb.asm.tree.analysis.SourceValue;

import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/** Resolves fixed client registration types through registry entries and closed private helpers. */
final class ClientRegistrationTypes {
    private static final Pattern ENTITY =
            Pattern.compile(
                    "^L[^<]+<(?:Lnet/minecraft/world/level/block/entity/BlockEntityType<)?L([^;]+);>(?:;>)?;$");

    private record Parameter(String owner, String name, String descriptor, int argument) {}

    private final ClassIndex classes;
    private final Map<Parameter, Set<FieldKey>> resolved = new HashMap<>();
    private final Set<Parameter> visiting = new HashSet<>();

    ClientRegistrationTypes(ClassIndex classes) {
        this.classes = classes;
    }

    static AbstractInsnNode origin(MethodSources sources, SourceValue value) {
        AbstractInsnNode origin = sources.origin(value);
        if (origin instanceof MethodInsnNode accessor
                && Type.getArgumentTypes(accessor.desc).length == 0
                && (Type.getReturnType(accessor.desc).getDescriptor().equals("Ljava/lang/Object;")
                        || Type.getReturnType(accessor.desc)
                                .getDescriptor()
                                .equals(
                                        "Lnet/minecraft/world/level/block/entity/BlockEntityType;")))
            return sources.origin(sources.receiver(accessor));
        return origin;
    }

    String entity(FieldKey field) {
        var declaration = classes.findField(field.owner(), field.name(), field.descriptor());
        var generic = ENTITY.matcher(declaration.signature == null ? "" : declaration.signature);
        return generic.matches() ? generic.group(1) : null;
    }

    Set<FieldKey> fields(
            String owner, MethodNode method, MethodSources sources, SourceValue value) {
        AbstractInsnNode origin = origin(sources, value);
        if (origin instanceof FieldInsnNode field && field.getOpcode() == Opcodes.GETSTATIC)
            return Set.of(classes.resolveField(new FieldKey(field.owner, field.name, field.desc)));
        if (!(origin instanceof VarInsnNode load)
                || load.getOpcode() != Opcodes.ALOAD
                || (method.access & (Opcodes.ACC_PRIVATE | Opcodes.ACC_STATIC))
                        != (Opcodes.ACC_PRIVATE | Opcodes.ACC_STATIC))
            throw unsupported(owner, method);
        int argument = -1;
        int slot = 0;
        Type[] arguments = Type.getArgumentTypes(method.desc);
        for (int i = 0; i < arguments.length; i++) {
            if (slot == load.var) argument = i;
            slot += arguments[i].getSize();
        }
        if (argument < 0) throw unsupported(owner, method);
        Parameter parameter = new Parameter(owner, method.name, method.desc, argument);
        if (resolved.containsKey(parameter)) return resolved.get(parameter);
        if (!visiting.add(parameter)) throw unsupported(owner, method);
        try {
            Set<FieldKey> result = new LinkedHashSet<>();
            for (var node : classes.classes().values()) {
                if (MixinFieldGuard.targets(node).contains(owner)) throw unsupported(owner, method);
                for (MethodNode caller : node.methods) {
                    MethodSources callerSources = null;
                    for (AbstractInsnNode instruction : caller.instructions) {
                        if (instruction instanceof InvokeDynamicInsnNode lambda) {
                            if (escapes(lambda.bsm, parameter)) throw unsupported(owner, method);
                            for (Object bootstrap : lambda.bsmArgs)
                                if (escapes(bootstrap, parameter)) throw unsupported(owner, method);
                        } else if (instruction instanceof LdcInsnNode constant
                                && escapes(constant.cst, parameter))
                            throw unsupported(owner, method);
                        if (!(instruction instanceof MethodInsnNode call)
                                || !call.owner.equals(owner)
                                || !call.name.equals(method.name)
                                || !call.desc.equals(method.desc)) continue;
                        if (call.getOpcode() != Opcodes.INVOKESTATIC)
                            throw unsupported(owner, method);
                        if (callerSources == null)
                            callerSources = new MethodSources(node.name, caller);
                        result.addAll(
                                fields(
                                        node.name,
                                        caller,
                                        callerSources,
                                        callerSources.argument(call, argument)));
                    }
                }
            }
            if (result.isEmpty()) throw unsupported(owner, method);
            Set<FieldKey> proof = Set.copyOf(result);
            resolved.put(parameter, proof);
            return proof;
        } finally {
            visiting.remove(parameter);
        }
    }

    private static boolean escapes(Object value, Parameter target) {
        if (value instanceof Handle handle)
            return handle.getOwner().equals(target.owner())
                    && handle.getName().equals(target.name())
                    && handle.getDesc().equals(target.descriptor());
        if (value instanceof ConstantDynamic dynamic) {
            if (escapes(dynamic.getBootstrapMethod(), target)) return true;
            for (int i = 0; i < dynamic.getBootstrapMethodArgumentCount(); i++)
                if (escapes(dynamic.getBootstrapMethodArgument(i), target)) return true;
        }
        return false;
    }

    private static IllegalArgumentException unsupported(String owner, MethodNode method) {
        return new IllegalArgumentException(
                "Unproven client registration type in " + owner + '.' + method.name + method.desc);
    }
}
