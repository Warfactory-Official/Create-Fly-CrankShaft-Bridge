package mov.movblock.bytecode;

import org.objectweb.asm.tree.AbstractInsnNode;

/** Opcode traversal for structural patterns; labels and frames are skipped unconditionally. */
final class Instructions {
    private Instructions() {}

    static AbstractInsnNode next(AbstractInsnNode node) {
        do {
            node = node.getNext();
        } while (node != null && node.getOpcode() < 0);
        return node;
    }

    static AbstractInsnNode previous(AbstractInsnNode node) {
        do {
            node = node.getPrevious();
        } while (node != null && node.getOpcode() < 0);
        return node;
    }
}
