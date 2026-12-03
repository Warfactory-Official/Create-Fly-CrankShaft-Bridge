package mov.movblock.bytecode;

import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.InsnList;
import org.objectweb.asm.tree.MethodInsnNode;

public final class NativePointerAccess {
    private NativePointerAccess() {}

    /** Consumes an instance reference and produces its current native pointer. */
    public static void emit(InsnList output, ClassIndex hierarchy, String owner) {
        if (hierarchy.isNativeInstance(owner)) {
            // AbstractInstance.slabPtr is protected; rewritten addon call sites must use the public
            // handle API.
            output.add(
                    new MethodInsnNode(
                            Opcodes.INVOKEVIRTUAL,
                            owner,
                            "handle",
                            "()L" + NamespaceRemapper.NATIVE + "api/instance/InstanceHandle;",
                            false));
            output.add(
                    new MethodInsnNode(
                            Opcodes.INVOKEINTERFACE,
                            NamespaceRemapper.NATIVE + "api/instance/InstanceHandle",
                            "slabPtr",
                            "()J",
                            true));
            return;
        }
        var accessor = hierarchy.findMethod(owner, "slabPtr", "()J");
        if (accessor != null
                && (accessor.access & (Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC))
                        == Opcodes.ACC_PUBLIC) {
            output.add(new MethodInsnNode(Opcodes.INVOKEVIRTUAL, owner, "slabPtr", "()J", false));
            return;
        }
        throw new IllegalArgumentException(
                "Instance has no public native pointer contract: " + owner);
    }
}
