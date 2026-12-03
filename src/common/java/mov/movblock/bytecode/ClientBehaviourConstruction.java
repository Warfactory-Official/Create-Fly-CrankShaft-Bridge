package mov.movblock.bytecode;

import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.AbstractInsnNode;
import org.objectweb.asm.tree.AnnotationNode;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.FieldInsnNode;
import org.objectweb.asm.tree.InvokeDynamicInsnNode;
import org.objectweb.asm.tree.JumpInsnNode;
import org.objectweb.asm.tree.LookupSwitchInsnNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;
import org.objectweb.asm.tree.TableSwitchInsnNode;
import org.objectweb.asm.tree.TypeInsnNode;
import org.objectweb.asm.tree.VarInsnNode;
import org.objectweb.asm.tree.analysis.SourceValue;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Rejects construction that reads external state, publishes itself, or has unproven dispatch. */
final class ClientBehaviourConstruction {
    private static final String BASE = "com/zurrtum/create/api/behaviour/BlockEntityBehaviour";
    private final ClassIndex classes;
    private final Set<String> proven = new HashSet<>();
    private final Set<String> visiting = new HashSet<>();
    private final Map<String, List<ClassNode>> mixins = new HashMap<>();
    private final Set<String> initializedClasses = new HashSet<>();

    ClientBehaviourConstruction(ClassIndex classes) {
        this.classes = classes;
        for (ClassNode node : classes.classes().values())
            for (String target : MixinFieldGuard.targets(node))
                mixins.computeIfAbsent(target, _ -> new ArrayList<>()).add(node);
    }

    void verify(String owner, String descriptor) {
        // SmartBlockEntity's constructor initializes the shared registry before level attachment.
        MethodNode smartConstructor =
                classes.findMethod(
                        "com/zurrtum/create/foundation/blockEntity/SmartBlockEntity",
                        "<init>",
                        "(Lnet/minecraft/world/level/block/entity/BlockEntityType;Lnet/minecraft/core/BlockPos;Lnet/minecraft/world/level/block/state/BlockState;)V");
        boolean registryInitialized = false;
        for (AbstractInsnNode instruction : smartConstructor.instructions) {
            if (instruction instanceof FieldInsnNode field
                    && field.getOpcode() == Opcodes.GETSTATIC
                    && field.owner.equals(BASE)
                    && field.name.equals("REGISTRY")) {
                registryInitialized = true;
                break;
            }
            if (instruction instanceof JumpInsnNode
                    || instruction instanceof TableSwitchInsnNode
                    || instruction instanceof LookupSwitchInsnNode
                    || instruction.getOpcode() == Opcodes.RETURN) break;
        }
        if (!registryInitialized)
            throw new IllegalArgumentException(
                    "Shared behaviour registry is not proven initialized before level attachment");
        verifyInitializers(owner);
        prove(owner, "<init>", descriptor, owner);
        String key = "()Lcom/zurrtum/create/foundation/blockEntity/behaviour/BehaviourType;";
        verifyUnmodified(classes.methodOwner(owner, "getType", key), "getType", key);
        for (String callback : new String[] {"unload", "destroy"}) {
            verifyUnmodified(classes.methodOwner(owner, callback, "()V"), callback, "()V");
            MethodNode method = classes.findMethod(owner, callback, "()V");
            if (!empty(method))
                throw new IllegalArgumentException(
                        "Early client behaviour has a stateful pre-tick callback: "
                                + owner
                                + '.'
                                + callback);
        }
        for (String[] callback :
                new String[][] {
                    {"read", "(Lnet/minecraft/world/level/storage/ValueInput;Z)V"},
                    {"write", "(Lnet/minecraft/world/level/storage/ValueOutput;Z)V"},
                    {
                        "onBehaviourAdded",
                        "(Lcom/zurrtum/create/foundation/blockEntity/behaviour/BehaviourType;Lcom/zurrtum/create/api/behaviour/BlockEntityBehaviour;)V"
                    }
                }) {
            verifyUnmodified(
                    classes.methodOwner(owner, callback[0], callback[1]), callback[0], callback[1]);
            if (!empty(classes.findMethod(owner, callback[0], callback[1]))) {
                throw new IllegalArgumentException(
                        "Early client behaviour has a stateful pre-tick callback: "
                                + owner
                                + '.'
                                + callback[0]);
            }
        }
    }

    private void verifyInitializers(String owner) {
        for (String ancestor = owner; ancestor != null && !ancestor.equals("java/lang/Object"); ) {
            if (!initializedClasses.add(ancestor)) return;
            verifyUnmodified(ancestor, "<clinit>", "()V");
            ClassNode node = classes.classes().get(ancestor);
            if (node == null)
                throw new IllegalArgumentException(
                        "Missing client behaviour ancestor: " + ancestor);
            MethodNode initializer =
                    ancestor.equals(BASE) ? null : classes.findMethod(ancestor, "<clinit>", "()V");
            if (initializer != null) prove(ancestor, "<clinit>", "()V", ancestor);
            ancestor = node.superName;
        }
    }

    private void verifyUnmodified(String owner, String name, String descriptor) {
        for (ClassNode mixin : mixins.getOrDefault(owner, List.of())) {
            if (!mixin.fields.isEmpty() || !mixin.interfaces.isEmpty())
                throw unsafe(owner + '.' + name, "Mixin adds state: " + mixin.name);
            for (MethodNode method : mixin.methods) {
                if (method.name.equals("<init>")) {
                    var code = ClientBehaviourRelocation.executable(method);
                    if (code.length == 3
                            && code[0] instanceof VarInsnNode load
                            && load.getOpcode() == Opcodes.ALOAD
                            && load.var == 0
                            && code[1] instanceof MethodInsnNode call
                            && call.getOpcode() == Opcodes.INVOKESPECIAL
                            && call.owner.equals("java/lang/Object")
                            && call.name.equals("<init>")
                            && call.desc.equals("()V")
                            && code[2].getOpcode() == Opcodes.RETURN) continue;
                    throw unsafe(owner + '.' + name, "Mixin constructor adds state: " + mixin.name);
                }
                List<AnnotationNode> annotations = new ArrayList<>();
                if (method.visibleAnnotations != null)
                    annotations.addAll(method.visibleAnnotations);
                if (method.invisibleAnnotations != null)
                    annotations.addAll(method.invisibleAnnotations);
                if (annotations.isEmpty())
                    throw unsafe(owner + '.' + name, "Unproven Mixin method: " + mixin.name);
                for (AnnotationNode annotation : annotations) {
                    if (!annotation.desc.startsWith("Lorg/spongepowered/asm/mixin/injection/")
                            && !annotation.desc.startsWith("Lcom/llamalad7/mixinextras/injector/"))
                        throw unsafe(
                                owner + '.' + name,
                                "Unproven Mixin annotation: " + annotation.desc);
                    Object selectors = null;
                    if (annotation.values != null)
                        for (int i = 0; i < annotation.values.size(); i += 2)
                            if (annotation.values.get(i).equals("method"))
                                selectors = annotation.values.get(i + 1);
                    if (!(selectors instanceof List<?> methods) || methods.isEmpty())
                        throw unsafe(owner + '.' + name, "Unproven Mixin selector: " + mixin.name);
                    for (Object selector : methods) {
                        if (!(selector instanceof String value))
                            throw unsafe(
                                    owner + '.' + name, "Unproven Mixin selector: " + mixin.name);
                        int arguments = value.indexOf('(');
                        String selectedName = arguments < 0 ? value : value.substring(0, arguments);
                        if (!selectedName.matches("[\\w$<>]+")
                                || value.indexOf('*') >= 0
                                || value.indexOf('?') >= 0
                                || value.indexOf('{') >= 0
                                || value.indexOf('}') >= 0)
                            throw unsafe(owner + '.' + name, "Unproven Mixin selector: " + value);
                        if (selectedName.equals(name)
                                && (arguments < 0 || value.substring(arguments).equals(descriptor)))
                            throw unsafe(
                                    owner + '.' + name,
                                    "Mixin modifies relocated method: " + mixin.name);
                    }
                }
            }
        }
    }

    private static boolean empty(MethodNode method) {
        if (method == null) return false;
        AbstractInsnNode[] code = ClientBehaviourRelocation.executable(method);
        return code.length == 1 && code[0].getOpcode() == Opcodes.RETURN;
    }

    private void prove(String owner, String name, String descriptor, String concrete) {
        if (owner.equals("java/lang/Object") && name.equals("<init>") && descriptor.equals("()V"))
            return;
        String id = owner + '.' + name + descriptor + " on " + concrete;
        if (proven.contains(id)) return;
        if (!visiting.add(id))
            throw new IllegalArgumentException("Recursive client behaviour construction: " + id);
        try {
            String declaring = classes.methodOwner(owner, name, descriptor);
            verifyUnmodified(declaring, name, descriptor);
            MethodNode method =
                    declaring == null ? null : classes.findMethod(declaring, name, descriptor);
            if (method == null
                    || (method.access
                                    & (Opcodes.ACC_ABSTRACT
                                            | Opcodes.ACC_NATIVE
                                            | Opcodes.ACC_SYNCHRONIZED))
                            != 0) {
                throw unsafe(id, "unresolved method");
            }
            MethodSources sources = new MethodSources(declaring, method);
            boolean instance = (method.access & Opcodes.ACC_STATIC) == 0;
            for (AbstractInsnNode instruction : method.instructions) {
                if (instruction instanceof FieldInsnNode field) {
                    var frame = sources.before(field);
                    switch (field.getOpcode()) {
                        case Opcodes.GETFIELD -> {
                            if (!instance
                                    || !self(sources, frame.getStack(frame.getStackSize() - 1)))
                                throw unsafe(
                                        id,
                                        "external field read " + field.owner + '.' + field.name);
                        }
                        case Opcodes.PUTFIELD -> {
                            if (!instance
                                    || !self(sources, frame.getStack(frame.getStackSize() - 2)))
                                throw unsafe(id, "external field write");
                        }
                        case Opcodes.GETSTATIC -> {
                            var declaration =
                                    classes.findField(field.owner, field.name, field.desc);
                            if (declaration == null || declaration.value == null)
                                throw unsafe(
                                        id,
                                        "external static state " + field.owner + '.' + field.name);
                            verifyInitializers(field.owner);
                        }
                        case Opcodes.PUTSTATIC -> {
                            if (!name.equals("<clinit>") || !field.owner.equals(declaring))
                                throw unsafe(id, "static publication");
                        }
                        default -> throw unsafe(id, "unsupported field access");
                    }
                } else if (instruction instanceof MethodInsnNode call) {
                    String target = call.owner;
                    String dispatch = target;
                    if (call.getOpcode() == Opcodes.INVOKESTATIC) verifyInitializers(target);
                    if (call.getOpcode() != Opcodes.INVOKESTATIC) {
                        AbstractInsnNode receiver = sources.origin(sources.receiver(call));
                        if (instance && self(sources, sources.receiver(call))) {
                            dispatch = concrete;
                            if (!call.name.equals("<init>")
                                    && call.getOpcode() != Opcodes.INVOKESPECIAL) target = concrete;
                        } else if (receiver instanceof TypeInsnNode allocation
                                && allocation.getOpcode() == Opcodes.NEW
                                && call.name.equals("<init>")) {
                            dispatch = allocation.desc;
                            verifyInitializers(dispatch);
                        } else throw unsafe(id, "external call " + call.owner + '.' + call.name);
                    }
                    prove(target, call.name, call.desc, dispatch);
                } else if (instruction instanceof InvokeDynamicInsnNode
                        || instruction.getOpcode() == Opcodes.MONITORENTER
                        || instruction.getOpcode() == Opcodes.MONITOREXIT
                        || instruction.getOpcode() >= Opcodes.IASTORE
                                && instruction.getOpcode() <= Opcodes.SASTORE
                        || instruction.getOpcode() >= Opcodes.IALOAD
                                && instruction.getOpcode() <= Opcodes.SALOAD) {
                    throw unsafe(id, "unproven publication or synchronization");
                }
            }
            proven.add(id);
        } finally {
            visiting.remove(id);
        }
    }

    private static boolean self(MethodSources sources, SourceValue value) {
        AbstractInsnNode origin = sources.origin(value);
        return origin instanceof VarInsnNode load
                && load.getOpcode() == Opcodes.ALOAD
                && load.var == 0;
    }

    private static IllegalArgumentException unsafe(String method, String reason) {
        return new IllegalArgumentException(
                "Cannot relocate client behaviour construction " + method + ": " + reason);
    }
}
