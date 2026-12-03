package mov.movblock.bytecode;

import org.objectweb.asm.Handle;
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

import java.util.Arrays;

/** Adapts retained library services without initializing the embedded renderer. */
public final class PlatformAdapters {
    private final boolean adapted;
    private final ClassIndex original;

    public PlatformAdapters(boolean adapted, ClassIndex original) {
        this.adapted = adapted;
        this.original = original;
    }

    public ClassNode rewrite(ClassNode input) {
        ClassNode output = new ClassNode(Opcodes.ASM9);
        input.accept(output);
        if (adapted && output.name.equals("com/simibubi/create/CreateClient")) {
            registerLevelInvalidation(output);
            registerPartialModels(output);
        }
        if (output.name.equals(NamespaceRemapper.EMBEDDED + "impl/FlwLibLinkImpl")) {
            MethodNode logger =
                    output.methods.stream()
                            .filter(it -> it.name.equals("getLogger"))
                            .findFirst()
                            .orElseThrow();
            logger.instructions.clear();
            logger.instructions.add(new LdcInsnNode("Create Fly CrankShaft Bridge"));
            logger.instructions.add(
                    new MethodInsnNode(
                            Opcodes.INVOKESTATIC,
                            "org/slf4j/LoggerFactory",
                            "getLogger",
                            "(Ljava/lang/String;)Lorg/slf4j/Logger;",
                            false));
            logger.instructions.add(new InsnNode(Opcodes.ARETURN));
            logger.tryCatchBlocks.clear();
            logger.localVariables = null;
            logger.maxStack = 1;
        }
        if (output.name.equals(NamespaceRemapper.EMBEDDED + "impl/compat/IrisCompat")
                && (!adapted
                        || output.methods.stream()
                                .anyMatch(method -> method.name.equals("<clinit>")))) {
            MethodNode initialize =
                    output.methods.stream()
                            .filter(it -> it.name.equals("<clinit>"))
                            .findFirst()
                            .orElseThrow();
            initialize.instructions.clear();
            initialize.instructions.add(
                    new MethodInsnNode(
                            Opcodes.INVOKESTATIC,
                            adapted
                                    ? "net/neoforged/fml/ModList"
                                    : "net/fabricmc/loader/api/FabricLoader",
                            adapted ? "get" : "getInstance",
                            adapted
                                    ? "()Lnet/neoforged/fml/ModList;"
                                    : "()Lnet/fabricmc/loader/api/FabricLoader;",
                            !adapted));
            initialize.instructions.add(new LdcInsnNode("iris"));
            initialize.instructions.add(
                    new MethodInsnNode(
                            adapted ? Opcodes.INVOKEVIRTUAL : Opcodes.INVOKEINTERFACE,
                            adapted
                                    ? "net/neoforged/fml/ModList"
                                    : "net/fabricmc/loader/api/FabricLoader",
                            adapted ? "isLoaded" : "isModLoaded",
                            "(Ljava/lang/String;)Z",
                            !adapted));
            initialize.instructions.add(
                    new FieldInsnNode(Opcodes.PUTSTATIC, output.name, "ACTIVE", "Z"));
            initialize.instructions.add(new InsnNode(Opcodes.RETURN));
            initialize.tryCatchBlocks.clear();
            initialize.localVariables = null;
            initialize.maxStack = 2;
        }
        for (MethodNode method : output.methods) {
            if (method.instructions.size() == 0) {
                continue;
            }
            MethodSources sources = null;
            for (AbstractInsnNode instruction : method.instructions.toArray()) {
                if (instruction instanceof MethodInsnNode stop
                        && stop.getOpcode() == Opcodes.INVOKEVIRTUAL
                        && stop.owner.equals(
                                NamespaceRemapper.EMBEDDED + "impl/task/ParallelTaskExecutor")
                        && stop.name.equals("stopWorkers")
                        && stop.desc.equals("()V")) {
                    method.instructions.insertBefore(
                            stop,
                            new MethodInsnNode(
                                    Opcodes.INVOKEVIRTUAL,
                                    NamespaceRemapper.NATIVE + "impl/task/ForkJoinPoolTaskExecutor",
                                    "forkJoinPool",
                                    "()Ljava/util/concurrent/ForkJoinPool;",
                                    false));
                    method.instructions.set(
                            stop,
                            new MethodInsnNode(
                                    Opcodes.INVOKEVIRTUAL,
                                    "java/util/concurrent/ForkJoinPool",
                                    "shutdown",
                                    "()V",
                                    false));
                    continue;
                }
                if (adapted
                        && instruction instanceof FieldInsnNode field
                        && field.getOpcode() == Opcodes.GETSTATIC
                        && field.owner.equals(NamespaceRemapper.EMBEDDED + "impl/FlwImpl")
                        && field.name.equals("LOGGER")
                        && field.desc.equals("Lorg/slf4j/Logger;")) {
                    method.instructions.insertBefore(
                            field, new LdcInsnNode("Create CrankShaft Bridge"));
                    method.instructions.set(
                            field,
                            new MethodInsnNode(
                                    Opcodes.INVOKESTATIC,
                                    "org/slf4j/LoggerFactory",
                                    "getLogger",
                                    "(Ljava/lang/String;)Lorg/slf4j/Logger;",
                                    false));
                    method.maxStack = Math.max(method.maxStack, 1);
                    continue;
                }
                if (!(instruction instanceof MethodInsnNode call)
                        || !call.owner.equals(
                                NamespaceRemapper.EMBEDDED + "api/visual/DynamicVisual$Context")
                        || !call.name.equals("camera")
                        || !call.desc.equals(
                                "()Lnet/minecraft/client/renderer/state/level/CameraRenderState;")) {
                    continue;
                }
                if (sources == null) {
                    sources = new MethodSources(output.name, method);
                }
                int uses = 0;
                for (AbstractInsnNode candidate : method.instructions.toArray()) {
                    if (candidate instanceof FieldInsnNode field
                            && field.getOpcode() == Opcodes.GETFIELD
                            && field.owner.equals(
                                    "net/minecraft/client/renderer/state/level/CameraRenderState")) {
                        var frame = sources.before(field);
                        if (sources.origin(frame.getStack(frame.getStackSize() - 1)) != call) {
                            continue;
                        }
                        if (!field.name.equals("pos")
                                || !field.desc.equals("Lnet/minecraft/world/phys/Vec3;")) {
                            throw new IllegalArgumentException(
                                    "Frame camera state property requires adaptation: "
                                            + field.name);
                        }
                        method.instructions.set(
                                field,
                                new MethodInsnNode(
                                        Opcodes.INVOKEVIRTUAL,
                                        "net/minecraft/client/Camera",
                                        "position",
                                        "()Lnet/minecraft/world/phys/Vec3;",
                                        false));
                        uses++;
                    }
                }
                if (uses != 1 || Type.getArgumentTypes(method.desc).length != 1) {
                    throw new IllegalArgumentException(
                            "Frame camera state escapes its supported position expression at "
                                    + output.name
                                    + '.'
                                    + method.name);
                }
                call.desc = "()Lnet/minecraft/client/Camera;";
            }
        }
        return output;
    }

    private static void registerLevelInvalidation(ClassNode output) {
        String event = "net/neoforged/neoforge/event/level/LevelEvent$Unload";
        String descriptor = "(L" + event + ";)V";
        String helper = "createBridge$invalidateLevel";
        MethodNode unload =
                new MethodNode(
                        Opcodes.ACC_PRIVATE | Opcodes.ACC_STATIC, helper, descriptor, null, null);
        unload.instructions.add(new VarInsnNode(Opcodes.ALOAD, 0));
        unload.instructions.add(
                new MethodInsnNode(
                        Opcodes.INVOKEVIRTUAL,
                        event,
                        "getLevel",
                        "()Lnet/minecraft/world/level/LevelAccessor;",
                        false));
        unload.instructions.add(
                new MethodInsnNode(
                        Opcodes.INVOKESTATIC,
                        NamespaceRemapper.EMBEDDED + "lib/util/LevelAttached",
                        "invalidateLevel",
                        "(Lnet/minecraft/world/level/LevelAccessor;)V",
                        false));
        unload.instructions.add(new InsnNode(Opcodes.RETURN));
        unload.maxStack = 1;
        unload.maxLocals = 1;
        output.methods.add(unload);
        MethodNode construct = clientConstructor(output);
        InsnList register = new InsnList();
        register.add(
                new FieldInsnNode(
                        Opcodes.GETSTATIC,
                        "net/neoforged/neoforge/common/NeoForge",
                        "EVENT_BUS",
                        "Lnet/neoforged/bus/api/IEventBus;"));
        register.add(listener(output.name, helper, descriptor));
        construct.instructions.insert(register);
        construct.maxStack = Math.max(construct.maxStack, 2);
    }

    private void registerPartialModels(ClassNode output) {
        String handler = NamespaceRemapper.EMBEDDED + "lib/model/baked/PartialModelEventHandler";
        String descriptor =
                "(Lnet/neoforged/neoforge/client/event/ModelEvent$RegisterStandalone;)V";
        var method = original.findMethod(handler, "onRegisterStandalone", descriptor);
        var callback = new Handle(Opcodes.H_INVOKESTATIC, handler, method.name, method.desc, false);
        MethodNode construct = clientConstructor(output);
        for (var instruction : construct.instructions) {
            if (instruction instanceof InvokeDynamicInsnNode lambda) {
                for (Object argument : lambda.bsmArgs) {
                    if (callback.equals(argument)) return;
                }
            }
        }
        MethodInsnNode initialize =
                Arrays.stream(construct.instructions.toArray())
                        .filter(
                                instruction ->
                                        instruction instanceof MethodInsnNode call
                                                && call.getOpcode() == Opcodes.INVOKESTATIC
                                                && call.owner.equals(
                                                        "com/simibubi/create/AllPartialModels")
                                                && call.name.equals("init")
                                                && call.desc.equals("()V"))
                        .map(MethodInsnNode.class::cast)
                        .findFirst()
                        .orElseThrow();
        InsnList register = new InsnList();
        register.add(new VarInsnNode(Opcodes.ALOAD, 0));
        register.add(listener(handler, method.name, method.desc));
        construct.instructions.insert(initialize, register);
        construct.maxStack = Math.max(construct.maxStack, 2);
    }

    private static MethodNode clientConstructor(ClassNode output) {
        return output.methods.stream()
                .filter(
                        method ->
                                method.name.equals("onCtorClient")
                                        && method.desc.equals(
                                                "(Lnet/neoforged/bus/api/IEventBus;)V"))
                .findFirst()
                .orElseThrow();
    }

    private static InsnList listener(String owner, String method, String descriptor) {
        InsnList register = new InsnList();
        register.add(
                new InvokeDynamicInsnNode(
                        "accept",
                        "()Ljava/util/function/Consumer;",
                        new Handle(
                                Opcodes.H_INVOKESTATIC,
                                "java/lang/invoke/LambdaMetafactory",
                                "metafactory",
                                "(Ljava/lang/invoke/MethodHandles$Lookup;Ljava/lang/String;Ljava/lang/invoke/MethodType;Ljava/lang/invoke/MethodType;Ljava/lang/invoke/MethodHandle;Ljava/lang/invoke/MethodType;)Ljava/lang/invoke/CallSite;",
                                false),
                        Type.getMethodType("(Ljava/lang/Object;)V"),
                        new Handle(Opcodes.H_INVOKESTATIC, owner, method, descriptor, false),
                        Type.getMethodType(descriptor)));
        register.add(
                new MethodInsnNode(
                        Opcodes.INVOKEINTERFACE,
                        "net/neoforged/bus/api/IEventBus",
                        "addListener",
                        "(Ljava/util/function/Consumer;)V",
                        true));
        return register;
    }
}
