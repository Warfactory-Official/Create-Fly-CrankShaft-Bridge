package mov.movblock.bytecode;

import org.objectweb.asm.Opcodes;
import org.objectweb.asm.Type;
import org.objectweb.asm.tree.AbstractInsnNode;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.FieldInsnNode;
import org.objectweb.asm.tree.InsnNode;
import org.objectweb.asm.tree.LdcInsnNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;

/** Adapts retained library services without initializing the embedded renderer. */
public final class PlatformAdapters {
    public ClassNode rewrite(ClassNode input) {
        ClassNode output = new ClassNode(Opcodes.ASM9);
        input.accept(output);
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
        if (output.name.equals(NamespaceRemapper.EMBEDDED + "impl/compat/IrisCompat")) {
            MethodNode initialize =
                    output.methods.stream()
                            .filter(it -> it.name.equals("<clinit>"))
                            .findFirst()
                            .orElseThrow();
            initialize.instructions.clear();
            initialize.instructions.add(
                    new MethodInsnNode(
                            Opcodes.INVOKESTATIC,
                            "net/fabricmc/loader/api/FabricLoader",
                            "getInstance",
                            "()Lnet/fabricmc/loader/api/FabricLoader;",
                            true));
            initialize.instructions.add(new LdcInsnNode("iris"));
            initialize.instructions.add(
                    new MethodInsnNode(
                            Opcodes.INVOKEINTERFACE,
                            "net/fabricmc/loader/api/FabricLoader",
                            "isModLoaded",
                            "(Ljava/lang/String;)Z",
                            true));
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
}
