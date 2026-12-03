package mov.movblock.bytecode;

import static mov.movblock.bytecode.Instructions.next;
import static mov.movblock.bytecode.Instructions.previous;

import org.objectweb.asm.Opcodes;
import org.objectweb.asm.Type;
import org.objectweb.asm.tree.AbstractInsnNode;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.FieldInsnNode;
import org.objectweb.asm.tree.InsnList;
import org.objectweb.asm.tree.InsnNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;
import org.objectweb.asm.tree.TypeInsnNode;
import org.objectweb.asm.tree.VarInsnNode;

import java.util.Arrays;
import java.util.Set;

/** Removes embedded renderer ownership while preserving Create's mixed lifecycle hooks. */
public final class EngineTakeover {
    public static final String MIXINS = "com/zurrtum/create/client/mixin/";
    public static final String VANILLIN = "com/zurrtum/create/client/vanillin/";
    private static final Set<String> RETIRED_MIXINS =
            Set.of(
                    "BlockEntityMixin",
                    "BlockEntityRenderDispatcherMixin",
                    "BlockEntityTypeMixin",
                    "CameraRenderStateMixin",
                    "ClientLevelDataMixin",
                    "EntityTypeMixin",
                    "FogRendererMixin",
                    "GlStateManagerMixin",
                    "LevelChunkMixin",
                    "LevelRenderStateMixin",
                    "LightingMixin",
                    "RenderSystemMixin",
                    "SectionCompilerMixin");
    private static final Set<String> RETAINED_IMPLEMENTATIONS =
            Set.of(
                    "FlwLibLinkImpl",
                    "FlwLibXplatImpl",
                    "mixin/ModelPartAccessor",
                    "mixin/PoseStackMixin",
                    "extension/PoseStackExtension",
                    "compat/IrisCompat",
                    "compat/OptifineCompat",
                    "compat/IrisCompat$Internals");
    private static final Set<String> NATIVE_TASK_IMPLEMENTATIONS =
            Set.of(
                    NamespaceRemapper.EMBEDDED + "impl/task/FlwTaskExecutor",
                    NamespaceRemapper.EMBEDDED + "impl/task/TaskExecutorImpl",
                    NamespaceRemapper.EMBEDDED + "impl/task/ParallelTaskExecutor");

    public static boolean nativeTaskImplementation(String name) {
        return NATIVE_TASK_IMPLEMENTATIONS.contains(name);
    }

    public static boolean retainedImplementation(String name) {
        return name.startsWith(NamespaceRemapper.EMBEDDED + "impl/")
                && RETAINED_IMPLEMENTATIONS.contains(
                        name.substring((NamespaceRemapper.EMBEDDED + "impl/").length()));
    }

    public static boolean retired(String name) {
        return name.startsWith(NamespaceRemapper.EMBEDDED + "backend/")
                || name.startsWith(NamespaceRemapper.EMBEDDED + "impl/")
                        && !retainedImplementation(name)
                        && !nativeTaskImplementation(name)
                || name.startsWith(VANILLIN)
                || name.startsWith(MIXINS)
                        && RETIRED_MIXINS.contains(name.substring(MIXINS.length()));
    }

    public static boolean retiredMixin(String binaryName) {
        return retired(binaryName.replace('.', '/'));
    }

    public ClassNode rewrite(ClassNode input) {
        ClassNode output = new ClassNode(Opcodes.ASM9);
        input.accept(output);
        if (output.name.equals("com/zurrtum/create/client/Create")) {
            removeInitializer(output, NamespaceRemapper.EMBEDDED + "impl/Flywheel");
            removeInitializer(output, VANILLIN + "Vanillin");
        }
        if (!output.name.startsWith(MIXINS)) {
            return output;
        }
        String mixin = output.name.substring(MIXINS.length());
        if (mixin.equals("LevelExtractorMixin")) {
            MethodNode reload = method(output, "flywheel$reload");
            int dispatches = 0;
            for (AbstractInsnNode instruction : reload.instructions.toArray()) {
                if (instruction instanceof FieldInsnNode field
                        && field.getOpcode() == Opcodes.GETSTATIC
                        && field.owner.equals(NamespaceRemapper.EMBEDDED + "impl/FlwImplXplat")
                        && field.name.equals("INSTANCE")) {
                    reload.instructions.remove(field);
                } else if (instruction instanceof MethodInsnNode call
                        && call.owner.equals(NamespaceRemapper.EMBEDDED + "impl/FlwImplXplat")
                        && call.name.equals("dispatchReloadLevelRendererEvent")) {
                    InsnList replacement = new InsnList();
                    replacement.add(new InsnNode(Opcodes.POP));
                    replacement.add(
                            new MethodInsnNode(
                                    Opcodes.INVOKESTATIC,
                                    NamespaceRemapper.EMBEDDED
                                            + "lib/model/baked/ModelRenderHelper",
                                    "onReloadLevelRenderer",
                                    "()V",
                                    false));
                    reload.instructions.insertBefore(call, replacement);
                    reload.instructions.remove(call);
                    dispatches++;
                }
            }
            if (dispatches != 1) {
                throw new IllegalArgumentException(
                        "Unexpected LevelExtractor renderer reload dispatch count: " + dispatches);
            }
            reload.name = "createBridge$reloadModels";
        }
        if (!mixin.equals("PoseStackMixin")) {
            output.methods.removeIf(it -> it.name.startsWith("flywheel$"));
            output.fields.removeIf(
                    it -> it.name.startsWith("flywheel$") || engineDescriptor(it.desc));
            output.interfaces.removeIf(EngineTakeover::engineType);
            if (output.signature != null && output.signature.contains(NamespaceRemapper.EMBEDDED)) {
                output.signature = null;
            }
        }
        switch (mixin) {
            case "CameraMixin" -> removeMethod(output, "extractRenderState");
            case "ClientPacketListenerMixin" -> removeMethod(output, "addCommand");
            case "GameRendererMixin" -> removeMethod(output, "updateProjection");
            case "ClientLevelMixin" ->
                    removeStaticCall(
                            method(output, "addEntity"),
                            NamespaceRemapper.EMBEDDED
                                    + "impl/visualization/VisualizationEventHandler",
                            "onEntityJoinLevel");
            case "EntityCallbacksMixin" ->
                    removeStaticCall(
                            method(output, "onEntityLeaveLevel"),
                            NamespaceRemapper.EMBEDDED
                                    + "impl/visualization/VisualizationEventHandler",
                            "onEntityLeaveLevel");
            case "MinecraftMixin" -> {
                removeExecutorShutdown(output);
                removeStaticCall(
                        method(output, "tick"),
                        NamespaceRemapper.EMBEDDED + "impl/visualization/VisualizationEventHandler",
                        "onClientTick");
                removeStaticCall(
                        method(output, "endReload"),
                        NamespaceRemapper.EMBEDDED + "impl/BackendManagerImpl",
                        "onEndClientResourceReload");
                MethodNode register = method(output, "register");
                int reloaders = 0;
                for (AbstractInsnNode instruction : register.instructions.toArray()) {
                    if (instruction instanceof FieldInsnNode field
                            && field.getOpcode() == Opcodes.GETSTATIC
                            && field.owner.equals(
                                    NamespaceRemapper.EMBEDDED
                                            + "backend/compile/FlwProgramsReloader")) {
                        AbstractInsnNode receiver = previous(field);
                        AbstractInsnNode self = previous(receiver);
                        AbstractInsnNode call = next(field);
                        if (!(receiver instanceof FieldInsnNode resource)
                                || !resource.name.equals("resourceManager")
                                || !(self instanceof VarInsnNode load)
                                || load.getOpcode() != Opcodes.ALOAD
                                || load.var != 0
                                || !(call instanceof MethodInsnNode invoke)
                                || !invoke.name.equals("registerReloadListener")) {
                            throw new IllegalArgumentException(
                                    "Unexpected embedded shader reloader registration shape");
                        }
                        register.instructions.remove(self);
                        register.instructions.remove(receiver);
                        register.instructions.remove(field);
                        register.instructions.remove(call);
                        reloaders++;
                    }
                }
                if (reloaders != 1) {
                    throw new IllegalArgumentException(
                            "Unexpected embedded shader reloader count: " + reloaders);
                }
            }
            default -> {}
        }
        return output;
    }

    private static void removeExecutorShutdown(ClassNode node) {
        // The embedded executor is never started; CrankShaft owns its replacement.
        node.methods.removeIf(
                method -> {
                    if (!method.name.equals("onStopping")) return false;
                    var instructions =
                            Arrays.stream(method.instructions.toArray())
                                    .filter(instruction -> instruction.getOpcode() >= 0)
                                    .toList();
                    String executor = NamespaceRemapper.EMBEDDED + "impl/task/TaskExecutorImpl";
                    if (!method.desc.equals(
                                    "(Lorg/spongepowered/asm/mixin/injection/callback/CallbackInfo;)V")
                            || instructions.size() != 3
                            || !(instructions.get(0) instanceof MethodInsnNode get)
                            || get.getOpcode() != Opcodes.INVOKESTATIC
                            || !get.owner.equals(
                                    NamespaceRemapper.EMBEDDED + "impl/task/FlwTaskExecutor")
                            || !get.name.equals("get")
                            || !get.desc.equals("()L" + executor + ";")
                            || !(instructions.get(1) instanceof MethodInsnNode shutdown)
                            || shutdown.getOpcode() != Opcodes.INVOKEINTERFACE
                            || !shutdown.owner.equals(executor)
                            || !shutdown.name.equals("shutdown")
                            || !shutdown.desc.equals("()V")
                            || instructions.get(2).getOpcode() != Opcodes.RETURN) {
                        throw new IllegalArgumentException(
                                "Unsupported embedded executor shutdown hook: "
                                        + node.name
                                        + '.'
                                        + method.name
                                        + method.desc);
                    }
                    return true;
                });
    }

    private static void removeInitializer(ClassNode node, String initializer) {
        int count = 0;
        for (MethodNode method : node.methods) {
            for (AbstractInsnNode instruction : method.instructions.toArray()) {
                if (!(instruction instanceof TypeInsnNode allocation)
                        || allocation.getOpcode() != Opcodes.NEW
                        || !allocation.desc.equals(initializer)) {
                    continue;
                }
                AbstractInsnNode duplicate = next(allocation);
                AbstractInsnNode constructor = next(duplicate);
                AbstractInsnNode invoke = next(constructor);
                if (duplicate.getOpcode() != Opcodes.DUP
                        || !(constructor instanceof MethodInsnNode init)
                        || !init.owner.equals(initializer)
                        || !init.name.equals("<init>")
                        || !init.desc.equals("()V")
                        || !(invoke instanceof MethodInsnNode call)
                        || !call.owner.equals(initializer)
                        || !call.name.equals("onInitializeClient")
                        || !call.desc.equals("()V")) {
                    throw new IllegalArgumentException(
                            "Unexpected embedded initializer shape: " + initializer);
                }
                method.instructions.remove(allocation);
                method.instructions.remove(duplicate);
                method.instructions.remove(constructor);
                method.instructions.remove(invoke);
                count++;
            }
        }
        if (count != 1) {
            throw new IllegalArgumentException(
                    "Unexpected embedded initializer count for " + initializer + ": " + count);
        }
    }

    private static void removeStaticCall(MethodNode method, String owner, String name) {
        int count = 0;
        for (AbstractInsnNode instruction : method.instructions.toArray()) {
            if (!(instruction instanceof MethodInsnNode call)
                    || !call.owner.equals(owner)
                    || !call.name.equals(name)) {
                continue;
            }
            if (call.getOpcode() != Opcodes.INVOKESTATIC
                    || !Type.getReturnType(call.desc).equals(Type.VOID_TYPE)) {
                throw new IllegalArgumentException(
                        "Embedded lifecycle call is not static void: " + owner + '.' + name);
            }
            InsnList consume = new InsnList();
            Type[] arguments = Type.getArgumentTypes(call.desc);
            for (int i = arguments.length - 1; i >= 0; i--) {
                consume.add(new InsnNode(arguments[i].getSize() == 2 ? Opcodes.POP2 : Opcodes.POP));
            }
            method.instructions.insertBefore(call, consume);
            method.instructions.remove(call);
            count++;
        }
        if (count != 1) {
            throw new IllegalArgumentException(
                    "Unexpected embedded lifecycle call count: "
                            + owner
                            + '.'
                            + name
                            + ": "
                            + count);
        }
    }

    private static MethodNode method(ClassNode node, String name) {
        var methods = node.methods.stream().filter(it -> it.name.equals(name)).toList();
        if (methods.size() != 1) {
            throw new IllegalArgumentException("Expected one " + node.name + '.' + name);
        }
        return methods.getFirst();
    }

    private static void removeMethod(ClassNode node, String name) {
        node.methods.remove(method(node, name));
    }

    private static boolean engineType(String name) {
        return name.startsWith(NamespaceRemapper.EMBEDDED + "impl/")
                || name.startsWith(NamespaceRemapper.EMBEDDED + "backend/");
    }

    private static boolean engineDescriptor(String descriptor) {
        return descriptor.startsWith("L")
                && engineType(descriptor.substring(1, descriptor.length() - 1));
    }
}
