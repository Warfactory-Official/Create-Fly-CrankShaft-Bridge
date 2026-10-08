package mov.movblock.bytecode;

import org.objectweb.asm.ConstantDynamic;
import org.objectweb.asm.Handle;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.FieldInsnNode;
import org.objectweb.asm.tree.MethodInsnNode;

/** Validates native member contracts without loading or initializing mod classes. */
public final class NativeLinkage {
    private final ClassIndex target;
    private final ClassIndex hierarchy = new ClassIndex();

    public NativeLinkage(ClassIndex target, ClassIndex emitted) {
        this.target = target;
        target.classes().values().forEach(node -> hierarchy.add(node, "target"));
        emitted.classes().values().forEach(node -> hierarchy.add(node, "emitted"));
    }

    public void verify(String caller, MethodInsnNode call) {
        if (!call.owner.startsWith(NamespaceRemapper.NATIVE)) return;
        var method = target.findMethod(call.owner, call.name, call.desc);
        if (method == null)
            throw failure(caller, call.owner, call.name, call.desc, "missing method");
        boolean ownerInterface = (target.lookup(call.owner).access & Opcodes.ACC_INTERFACE) != 0;
        if (call.itf != ownerInterface
                || call.getOpcode() == Opcodes.INVOKEINTERFACE && !ownerInterface
                || call.getOpcode() == Opcodes.INVOKEVIRTUAL && ownerInterface
                || ((method.access & Opcodes.ACC_STATIC) != 0)
                        != (call.getOpcode() == Opcodes.INVOKESTATIC)
                || call.name.equals("<init>") && call.getOpcode() != Opcodes.INVOKESPECIAL) {
            throw failure(caller, call.owner, call.name, call.desc, "invocation kind differs");
        }
        access(
                caller,
                call.owner,
                target.methodOwner(call.owner, call.name, call.desc),
                method.access,
                call.name,
                call.desc);
    }

    public void verify(String caller, FieldInsnNode field) {
        if (!field.owner.startsWith(NamespaceRemapper.NATIVE)) return;
        var member = target.findField(field.owner, field.name, field.desc);
        if (member == null)
            throw failure(caller, field.owner, field.name, field.desc, "missing field");
        boolean staticAccess =
                field.getOpcode() == Opcodes.GETSTATIC || field.getOpcode() == Opcodes.PUTSTATIC;
        if (((member.access & Opcodes.ACC_STATIC) != 0) != staticAccess) {
            throw failure(caller, field.owner, field.name, field.desc, "field access kind differs");
        }
        String declaring =
                target.resolveField(new FieldKey(field.owner, field.name, field.desc)).owner();
        access(caller, field.owner, declaring, member.access, field.name, field.desc);
        if ((member.access & Opcodes.ACC_FINAL) != 0
                && (field.getOpcode() == Opcodes.PUTFIELD || field.getOpcode() == Opcodes.PUTSTATIC)
                && !caller.equals(declaring)) {
            throw failure(caller, field.owner, field.name, field.desc, "write to final field");
        }
    }

    public void verify(String caller, Object value) {
        if (value instanceof ConstantDynamic dynamic) {
            verify(caller, dynamic.getBootstrapMethod());
            for (int i = 0; i < dynamic.getBootstrapMethodArgumentCount(); i++) {
                verify(caller, dynamic.getBootstrapMethodArgument(i));
            }
        } else if (value instanceof Handle handle) {
            int opcode =
                    switch (handle.getTag()) {
                        case Opcodes.H_GETFIELD -> Opcodes.GETFIELD;
                        case Opcodes.H_GETSTATIC -> Opcodes.GETSTATIC;
                        case Opcodes.H_PUTFIELD -> Opcodes.PUTFIELD;
                        case Opcodes.H_PUTSTATIC -> Opcodes.PUTSTATIC;
                        case Opcodes.H_INVOKEVIRTUAL -> Opcodes.INVOKEVIRTUAL;
                        case Opcodes.H_INVOKESTATIC -> Opcodes.INVOKESTATIC;
                        case Opcodes.H_INVOKESPECIAL, Opcodes.H_NEWINVOKESPECIAL ->
                                Opcodes.INVOKESPECIAL;
                        case Opcodes.H_INVOKEINTERFACE -> Opcodes.INVOKEINTERFACE;
                        default ->
                                throw new IllegalArgumentException(
                                        "Unsupported method handle: " + handle);
                    };
            if (handle.getTag() <= Opcodes.H_PUTSTATIC) {
                verify(
                        caller,
                        new FieldInsnNode(
                                opcode, handle.getOwner(), handle.getName(), handle.getDesc()));
            } else {
                if (handle.getOwner().startsWith(NamespaceRemapper.NATIVE)
                        && (handle.getTag() == Opcodes.H_NEWINVOKESPECIAL)
                                != handle.getName().equals("<init>")) {
                    throw failure(
                            caller,
                            handle.getOwner(),
                            handle.getName(),
                            handle.getDesc(),
                            "constructor handle kind differs");
                }
                verify(
                        caller,
                        new MethodInsnNode(
                                opcode,
                                handle.getOwner(),
                                handle.getName(),
                                handle.getDesc(),
                                handle.isInterface()));
            }
        }
    }

    private void access(
            String caller,
            String owner,
            String declaring,
            int flags,
            String name,
            String descriptor) {
        boolean samePackage = packageName(caller).equals(packageName(declaring));
        if ((target.lookup(owner).access & Opcodes.ACC_PUBLIC) == 0
                        && !packageName(caller).equals(packageName(owner))
                || (flags & Opcodes.ACC_PUBLIC) == 0
                        && !(caller.equals(declaring)
                                || (flags & Opcodes.ACC_PRIVATE) == 0
                                        && (samePackage
                                                || (flags & Opcodes.ACC_PROTECTED) != 0
                                                        && hierarchy.isSubclass(
                                                                caller, declaring)))) {
            throw failure(caller, owner, name, descriptor, "member is not accessible");
        }
    }

    private static String packageName(String type) {
        return type.substring(0, type.lastIndexOf('/') + 1);
    }

    private static IllegalArgumentException failure(
            String caller, String owner, String name, String descriptor, String reason) {
        return new IllegalArgumentException(
                "Invalid native reference in "
                        + caller
                        + ": "
                        + owner
                        + '.'
                        + name
                        + descriptor
                        + " ("
                        + reason
                        + ')');
    }
}
