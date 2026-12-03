package mov.movblock.bytecode;

import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.FrameNode;
import org.objectweb.asm.tree.InsnNode;
import org.objectweb.asm.tree.JumpInsnNode;
import org.objectweb.asm.tree.LabelNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;
import org.objectweb.asm.tree.TypeInsnNode;
import org.objectweb.asm.tree.VarInsnNode;

import java.util.Map;
import java.util.Set;

/** Gives the addon menus ownership of the GPU resources allocated by their Ponder buttons. */
final class PonderMenuScreens {
    private static final String UI = "com/zurrtum/create/client/ponder/foundation/ui/";
    private static final String BUTTON = UI + "PonderButton";
    private static final Set<String> MENUS =
            Set.of(UI + "PonderIndexScreen", UI + "PonderTagIndexScreen");

    static void rewrite(ClassNode node, Map<String, String> variants) {
        if (!MENUS.contains(node.name)
                || !(node.name + "$Bridge$createpondergogglesmenu").equals(variants.get(node.name)))
            return;
        for (String name : new String[] {"removed", "clearWidgets"}) {
            if (node.methods.stream()
                    .anyMatch(method -> method.name.equals(name) && method.desc.equals("()V")))
                throw new IllegalArgumentException(
                        "Unexpected Ponder Menu lifecycle override: " + node.name + '.' + name);
            MethodNode method =
                    new MethodNode(
                            name.equals("removed") ? Opcodes.ACC_PUBLIC : Opcodes.ACC_PROTECTED,
                            name,
                            "()V",
                            null,
                            null);
            var code = method.instructions;
            code.add(new VarInsnNode(Opcodes.ALOAD, 0));
            code.add(
                    new MethodInsnNode(
                            Opcodes.INVOKEVIRTUAL,
                            node.name,
                            "children",
                            "()Ljava/util/List;",
                            false));
            code.add(
                    new MethodInsnNode(
                            Opcodes.INVOKEINTERFACE,
                            "java/util/List",
                            "iterator",
                            "()Ljava/util/Iterator;",
                            true));
            code.add(new VarInsnNode(Opcodes.ASTORE, 1));
            LabelNode loop = new LabelNode();
            LabelNode skip = new LabelNode();
            LabelNode done = new LabelNode();
            Object[] locals = {node.name, "java/util/Iterator"};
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
            code.add(new InsnNode(Opcodes.DUP));
            code.add(new TypeInsnNode(Opcodes.INSTANCEOF, BUTTON));
            code.add(new JumpInsnNode(Opcodes.IFEQ, skip));
            code.add(new TypeInsnNode(Opcodes.CHECKCAST, BUTTON));
            code.add(new MethodInsnNode(Opcodes.INVOKEVIRTUAL, BUTTON, "clear", "()V", false));
            code.add(new JumpInsnNode(Opcodes.GOTO, loop));
            code.add(skip);
            code.add(
                    new FrameNode(Opcodes.F_FULL, 2, locals, 1, new Object[] {"java/lang/Object"}));
            code.add(new InsnNode(Opcodes.POP));
            code.add(new JumpInsnNode(Opcodes.GOTO, loop));
            code.add(done);
            code.add(new FrameNode(Opcodes.F_FULL, 2, locals, 0, null));
            code.add(new VarInsnNode(Opcodes.ALOAD, 0));
            code.add(new MethodInsnNode(Opcodes.INVOKESPECIAL, node.superName, name, "()V", false));
            code.add(new InsnNode(Opcodes.RETURN));
            method.maxLocals = 2;
            method.maxStack = 2;
            node.methods.add(method);
        }
    }
}
