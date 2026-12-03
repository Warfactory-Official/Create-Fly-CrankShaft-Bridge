package mov.movblock.bytecode;

import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.FieldInsnNode;
import org.objectweb.asm.tree.FrameNode;
import org.objectweb.asm.tree.InsnNode;
import org.objectweb.asm.tree.JumpInsnNode;
import org.objectweb.asm.tree.LabelNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;
import org.objectweb.asm.tree.TypeInsnNode;
import org.objectweb.asm.tree.VarInsnNode;

/** Retires Create's preview texture caches with their owning GUI renderers. */
final class GuiTextureOwnership {
    private static final String RENDER = "com/zurrtum/create/client/catnip/gui/render/";

    static boolean requiresDefinitionRewrite(String name) {
        return name.endsWith("Renderer")
                && (name.startsWith(RENDER)
                        || name.startsWith("com/zurrtum/create/client/foundation/gui/render/")
                        || name.startsWith("com/zurrtum/create/client/ponder/foundation/render/"));
    }

    static ClassNode rewrite(ClassNode input, ClassIndex classes) {
        if (!requiresDefinitionRewrite(input.name)) return input;
        if (!classes.isSubclass(
                input.name, "net/minecraft/client/gui/render/pip/PictureInPictureRenderer"))
            return input;
        var textures =
                input.fields.stream()
                        .filter(field -> field.name.equals("TEXTURES"))
                        .findFirst()
                        .orElse(null);
        if (textures == null) return input;
        boolean collection = textures.desc.equals("Ljava/util/Deque;");
        if ((textures.access & Opcodes.ACC_STATIC) == 0
                || !(textures.desc.equals("Ljava/util/Map;")
                        || textures.desc.equals("Lit/unimi/dsi/fastutil/ints/Int2ObjectMap;")
                        || collection)
                || textures.signature == null
                || !textures.signature.endsWith("L" + RENDER + "GpuTexture;>;")
                || input.methods.stream()
                        .anyMatch(
                                method -> method.name.equals("close") && method.desc.equals("()V")))
            throw new IllegalArgumentException("Unsupported GUI texture ownership: " + input.name);
        ClassNode output = new ClassNode(Opcodes.ASM9);
        input.accept(output);
        MethodNode close = new MethodNode(Opcodes.ACC_PUBLIC, "close", "()V", null, null);
        var code = close.instructions;
        code.add(new FieldInsnNode(Opcodes.GETSTATIC, output.name, textures.name, textures.desc));
        if (!collection)
            code.add(
                    new MethodInsnNode(
                            Opcodes.INVOKEINTERFACE,
                            "java/util/Map",
                            "values",
                            "()Ljava/util/Collection;",
                            true));
        code.add(
                new MethodInsnNode(
                        Opcodes.INVOKEINTERFACE,
                        "java/util/Collection",
                        "iterator",
                        "()Ljava/util/Iterator;",
                        true));
        code.add(new VarInsnNode(Opcodes.ASTORE, 1));
        LabelNode loop = new LabelNode();
        LabelNode done = new LabelNode();
        Object[] locals = {output.name, "java/util/Iterator"};
        code.add(loop);
        code.add(new FrameNode(Opcodes.F_FULL, 2, locals, 0, null));
        code.add(new VarInsnNode(Opcodes.ALOAD, 1));
        code.add(
                new MethodInsnNode(
                        Opcodes.INVOKEINTERFACE, "java/util/Iterator", "hasNext", "()Z", true));
        code.add(new JumpInsnNode(Opcodes.IFEQ, done));
        code.add(new VarInsnNode(Opcodes.ALOAD, 1));
        code.add(
                new MethodInsnNode(
                        Opcodes.INVOKEINTERFACE,
                        "java/util/Iterator",
                        "next",
                        "()Ljava/lang/Object;",
                        true));
        code.add(new TypeInsnNode(Opcodes.CHECKCAST, RENDER + "GpuTexture"));
        code.add(
                new MethodInsnNode(
                        Opcodes.INVOKEVIRTUAL, RENDER + "GpuTexture", "close", "()V", false));
        code.add(new JumpInsnNode(Opcodes.GOTO, loop));
        code.add(done);
        code.add(new FrameNode(Opcodes.F_FULL, 2, locals, 0, null));
        code.add(new FieldInsnNode(Opcodes.GETSTATIC, output.name, textures.name, textures.desc));
        code.add(
                new MethodInsnNode(
                        Opcodes.INVOKEINTERFACE,
                        collection ? "java/util/Collection" : "java/util/Map",
                        "clear",
                        "()V",
                        true));
        code.add(new VarInsnNode(Opcodes.ALOAD, 0));
        code.add(
                new MethodInsnNode(Opcodes.INVOKESPECIAL, output.superName, "close", "()V", false));
        code.add(new InsnNode(Opcodes.RETURN));
        close.maxLocals = 2;
        close.maxStack = 1;
        output.methods.add(close);
        return output;
    }
}
