package mov.movblock.bytecode;

import static mov.movblock.bytecode.Instructions.next;
import static mov.movblock.bytecode.Instructions.previous;

import org.objectweb.asm.Handle;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.Type;
import org.objectweb.asm.tree.AbstractInsnNode;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.InvokeDynamicInsnNode;
import org.objectweb.asm.tree.LdcInsnNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;
import org.objectweb.asm.tree.TypeInsnNode;
import org.objectweb.asm.tree.VarInsnNode;

import java.util.Arrays;
import java.util.HashSet;
import java.util.Set;

/** Keeps Recipe Viewer's renderer factories without allocating duplicate Create GUI renderers. */
public final class GuiRendererRegistrations {
    public static boolean requiresDefinitionRewrite(String name) {
        return name.equals(MIXIN) || name.equals(VIEWER);
    }

    public static final String VIEWER = "dev/chaevsfe/createreiviewer/client/PipRenderers";
    private static final String MIXIN = "com/zurrtum/create/client/mixin/GuiRendererMixin";
    private static final String RENDERERS = "com/zurrtum/create/client/foundation/gui/render/";
    private static final String REGISTRY =
            "net/fabricmc/fabric/api/client/rendering/v1/PictureInPictureRendererRegistry";
    private static final Set<String> DUPLICATES =
            Set.of(RENDERERS + "BasinBlazeBurnerRenderer", RENDERERS + "SandPaperRenderer");

    public ClassNode rewrite(ClassNode input, ClassIndex classes) {
        if (!input.name.equals(MIXIN) || !classes.classes().containsKey(VIEWER)) {
            return input;
        }
        verifyViewer(classes);
        ClassNode output = new ClassNode(Opcodes.ASM9);
        input.accept(output);
        MethodNode method =
                classes.findMethod(
                        MIXIN,
                        "addRenderer",
                        "(Lcom/llamalad7/mixinextras/injector/wrapoperation/Operation;)Lcom/google/common/collect/ImmutableMap$Builder;");
        MethodNode rewritten =
                output.methods.stream()
                        .filter(
                                candidate ->
                                        candidate.name.equals(method.name)
                                                && candidate.desc.equals(method.desc))
                        .findFirst()
                        .orElseThrow();
        Set<String> removed = new HashSet<>();
        for (AbstractInsnNode instruction : rewritten.instructions.toArray()) {
            if (!(instruction instanceof TypeInsnNode allocation)
                    || allocation.getOpcode() != Opcodes.NEW
                    || !DUPLICATES.contains(allocation.desc)) {
                continue;
            }
            AbstractInsnNode state = previous(allocation);
            AbstractInsnNode builder = previous(state);
            AbstractInsnNode duplicate = next(allocation);
            AbstractInsnNode constructor = next(duplicate);
            AbstractInsnNode put = next(constructor);
            AbstractInsnNode discard = next(put);
            String stateType =
                    allocation.desc.substring(0, allocation.desc.length() - "Renderer".length())
                            + "RenderState";
            if (!(builder instanceof VarInsnNode load)
                    || load.getOpcode() != Opcodes.ALOAD
                    || !(state instanceof LdcInsnNode literal)
                    || !Type.getObjectType(stateType).equals(literal.cst)
                    || duplicate.getOpcode() != Opcodes.DUP
                    || !(constructor instanceof MethodInsnNode init)
                    || !init.owner.equals(allocation.desc)
                    || !init.name.equals("<init>")
                    || !init.desc.equals("()V")
                    || !(put instanceof MethodInsnNode call)
                    || !call.owner.equals("com/google/common/collect/ImmutableMap$Builder")
                    || !call.name.equals("put")
                    || discard.getOpcode() != Opcodes.POP
                    || !removed.add(allocation.desc)) {
                throw new IllegalArgumentException(
                        "Unsupported duplicate GUI renderer registration: " + allocation.desc);
            }
            for (AbstractInsnNode node :
                    new AbstractInsnNode[] {
                        builder, state, allocation, duplicate, constructor, put, discard
                    }) {
                rewritten.instructions.remove(node);
            }
        }
        if (!removed.equals(DUPLICATES)) {
            throw new IllegalArgumentException(
                    "Missing Create GUI registrations superseded by Recipe Viewer: " + removed);
        }
        return output;
    }

    private static void verifyViewer(ClassIndex classes) {
        MethodNode register = classes.findMethod(VIEWER, "register", "()V");
        MethodSources sources = new MethodSources(VIEWER, register);
        Set<String> providers = new HashSet<>();
        for (AbstractInsnNode instruction : register.instructions) {
            if (!(instruction instanceof MethodInsnNode call)
                    || !call.owner.equals(REGISTRY)
                    || !call.name.equals("register")) {
                continue;
            }
            AbstractInsnNode factory = sources.origin(sources.argument(call, 0));
            if (!(factory instanceof InvokeDynamicInsnNode lambda)
                    || !(lambda.bsmArgs[1] instanceof Handle implementation)
                    || !implementation.getOwner().equals(VIEWER)) {
                throw new IllegalArgumentException("Unsupported Recipe Viewer GUI factory");
            }
            MethodNode body =
                    classes.findMethod(VIEWER, implementation.getName(), implementation.getDesc());
            AbstractInsnNode[] code =
                    Arrays.stream(body.instructions.toArray())
                            .filter(node -> node.getOpcode() >= 0)
                            .toArray(AbstractInsnNode[]::new);
            // Only factories replacing Create's duplicate registrations need this proof.
            if (Arrays.stream(code)
                    .noneMatch(
                            node ->
                                    node instanceof TypeInsnNode allocation
                                            && allocation.getOpcode() == Opcodes.NEW
                                            && DUPLICATES.contains(allocation.desc))) {
                continue;
            }
            if (code.length != 4
                    || !(code[0] instanceof TypeInsnNode allocation)
                    || allocation.getOpcode() != Opcodes.NEW
                    || !DUPLICATES.contains(allocation.desc)
                    || code[1].getOpcode() != Opcodes.DUP
                    || !(code[2] instanceof MethodInsnNode constructor)
                    || !constructor.owner.equals(allocation.desc)
                    || !constructor.name.equals("<init>")
                    || !constructor.desc.equals("()V")
                    || code[3].getOpcode() != Opcodes.ARETURN) {
                throw new IllegalArgumentException(
                        "Unsupported Recipe Viewer GUI factory body: " + implementation);
            }
            providers.add(allocation.desc);
        }
        if (!providers.equals(DUPLICATES)) {
            throw new IllegalArgumentException(
                    "Recipe Viewer does not replace both Create GUI renderers: " + providers);
        }
    }
}
