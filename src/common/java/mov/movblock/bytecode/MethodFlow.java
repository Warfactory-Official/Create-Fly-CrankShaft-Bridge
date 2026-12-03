package mov.movblock.bytecode;

import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.AbstractInsnNode;
import org.objectweb.asm.tree.FrameNode;
import org.objectweb.asm.tree.JumpInsnNode;
import org.objectweb.asm.tree.LabelNode;
import org.objectweb.asm.tree.LookupSwitchInsnNode;
import org.objectweb.asm.tree.MethodNode;
import org.objectweb.asm.tree.TableSwitchInsnNode;

import java.util.HashSet;
import java.util.Set;

/** Structural region boundaries shared by passes with independent effect policies. */
final class MethodFlow {
    private final Set<LabelNode> entries = new HashSet<>();

    MethodFlow(MethodNode method) {
        for (AbstractInsnNode instruction : method.instructions) {
            if (instruction instanceof JumpInsnNode jump) {
                entries.add(jump.label);
            } else if (instruction instanceof TableSwitchInsnNode branch) {
                entries.add(branch.dflt);
                entries.addAll(branch.labels);
            } else if (instruction instanceof LookupSwitchInsnNode branch) {
                entries.add(branch.dflt);
                entries.addAll(branch.labels);
            }
        }
        for (var block : method.tryCatchBlocks) {
            entries.add(block.start);
            entries.add(block.end);
            entries.add(block.handler);
        }
    }

    boolean boundary(AbstractInsnNode instruction) {
        int opcode = instruction.getOpcode();
        return instruction instanceof FrameNode
                || instruction instanceof LabelNode label && entries.contains(label)
                || instruction instanceof JumpInsnNode
                || instruction instanceof TableSwitchInsnNode
                || instruction instanceof LookupSwitchInsnNode
                || opcode >= Opcodes.IRETURN && opcode <= Opcodes.RETURN
                || opcode == Opcodes.ATHROW;
    }

    AbstractInsnNode nextExecutable(AbstractInsnNode instruction) {
        AbstractInsnNode next = instruction.getNext();
        while (next != null && next.getOpcode() < 0 && !boundary(next)) next = next.getNext();
        return next;
    }
}
