package mov.movblock.resources;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.engine_room.flywheel.api.instance.InstanceHandle;
import fixture.NativeHandle;
import mov.movblock.bytecode.ClassIndex;
import mov.movblock.bytecode.NamespaceRemapper;
import org.junit.jupiter.api.Test;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.ConstantDynamic;
import org.objectweb.asm.Handle;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.Type;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.FieldNode;
import org.objectweb.asm.tree.InsnNode;
import org.objectweb.asm.tree.InvokeDynamicInsnNode;
import org.objectweb.asm.tree.LdcInsnNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;
import org.objectweb.asm.tree.VarInsnNode;

import java.util.List;
import java.util.Map;
import java.util.function.BooleanSupplier;

class NativeLinkageTest {
    private static final String API = NamespaceRemapper.NATIVE + "api/TestContract";
    private static final String CALLER = "fixture/LinkageConsumer";
    private static final Handle METAFACTORY =
            new Handle(
                    Opcodes.H_INVOKESTATIC,
                    "java/lang/invoke/LambdaMetafactory",
                    "metafactory",
                    "(Ljava/lang/invoke/MethodHandles$Lookup;Ljava/lang/String;Ljava/lang/invoke/MethodType;Ljava/lang/invoke/MethodType;Ljava/lang/invoke/MethodHandle;Ljava/lang/invoke/MethodType;)Ljava/lang/invoke/CallSite;",
                    false);
    private static final Handle CONSTANT_BOOTSTRAP =
            new Handle(
                    Opcodes.H_INVOKESTATIC,
                    "java/lang/invoke/ConstantBootstraps",
                    "explicitCast",
                    "(Ljava/lang/invoke/MethodHandles$Lookup;Ljava/lang/String;Ljava/lang/Class;Ljava/lang/Object;)Ljava/lang/Object;",
                    false);

    @Test
    void rejectsMissingMembersInLambdasHandlesAndNestedDynamicConstants() {
        Handle missing = new Handle(Opcodes.H_INVOKESTATIC, API, "missing", "()V", false);
        for (Object value :
                List.of(
                        missing,
                        new ConstantDynamic(
                                "inner", "Ljava/lang/Object;", CONSTANT_BOOTSTRAP, missing),
                        new ConstantDynamic(
                                "outer",
                                "Ljava/lang/Object;",
                                CONSTANT_BOOTSTRAP,
                                new ConstantDynamic(
                                        "inner",
                                        "Ljava/lang/Object;",
                                        CONSTANT_BOOTSTRAP,
                                        missing)))) {
            var failure =
                    assertThrows(
                            IllegalArgumentException.class,
                            () ->
                                    JarMigration.validateReferences(
                                            constant(value, "java/lang/Object"), target()));
            assertTrue(failure.getMessage().contains("missing method"), failure.getMessage());
        }
        ClassNode lambda = consumer("java/lang/Object");
        MethodNode make =
                new MethodNode(
                        Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC,
                        "make",
                        "()Ljava/lang/Runnable;",
                        null,
                        null);
        make.instructions.add(
                new InvokeDynamicInsnNode(
                        "run",
                        make.desc,
                        METAFACTORY,
                        Type.getMethodType("()V"),
                        missing,
                        Type.getMethodType("()V")));
        make.instructions.add(new InsnNode(Opcodes.ARETURN));
        lambda.methods.add(make);
        assertThrows(
                IllegalArgumentException.class,
                () -> JarMigration.validateReferences(encode(lambda), target()));
        ConstantDynamic missingBootstrap =
                new ConstantDynamic("value", "Ljava/lang/Object;", missing);
        assertThrows(
                IllegalArgumentException.class,
                () ->
                        JarMigration.validateReferences(
                                constant(missingBootstrap, "java/lang/Object"), target()));
        assertThrows(
                IllegalArgumentException.class,
                () ->
                        JarMigration.validateReferences(
                                constant(
                                        new Handle(Opcodes.H_GETSTATIC, API, "missing", "I", false),
                                        "java/lang/Object"),
                                target()));
    }

    @Test
    void rejectsWrongInvocationKindsAndInaccessibleMembers() {
        for (Handle handle :
                List.of(
                        new Handle(Opcodes.H_INVOKEVIRTUAL, API, "shared", "()V", false),
                        new Handle(Opcodes.H_INVOKESTATIC, API, "instance", "()V", false),
                        new Handle(Opcodes.H_INVOKESTATIC, API, "hidden", "()V", false),
                        new Handle(Opcodes.H_INVOKEINTERFACE, API, "instance", "()V", true),
                        new Handle(Opcodes.H_GETFIELD, API, "flag", "I", false),
                        new Handle(Opcodes.H_PUTSTATIC, API, "flag", "I", false),
                        new Handle(Opcodes.H_INVOKESPECIAL, API, "<init>", "()V", false))) {
            assertThrows(
                    IllegalArgumentException.class,
                    () ->
                            JarMigration.validateReferences(
                                    constant(handle, "java/lang/Object"), target()),
                    handle.toString());
        }
        ClassNode direct = consumer("java/lang/Object");
        MethodNode invoke =
                new MethodNode(
                        Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC, "invoke", "()V", null, null);
        invoke.instructions.add(
                new MethodInsnNode(Opcodes.INVOKESTATIC, API, "hidden", "()V", false));
        invoke.instructions.add(new InsnNode(Opcodes.RETURN));
        direct.methods.add(invoke);
        assertThrows(
                IllegalArgumentException.class,
                () -> JarMigration.validateReferences(encode(direct), target()));
    }

    @Test
    void checksInheritedMembersWithoutInheritingConstructors() {
        ClassIndex target = target();
        String child = API + "Child", constants = API + "Constants";
        ClassNode contract = consumer(API);
        contract.name = child;
        contract.interfaces.add(constants);
        target.add(contract, "test");
        ClassNode shared = consumer("java/lang/Object");
        shared.name = constants;
        shared.access = Opcodes.ACC_PUBLIC | Opcodes.ACC_INTERFACE | Opcodes.ACC_ABSTRACT;
        shared.fields.add(
                new FieldNode(
                        Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC | Opcodes.ACC_FINAL,
                        "otherFlag",
                        "I",
                        null,
                        1));
        target.add(shared, "test");
        assertDoesNotThrow(
                () ->
                        JarMigration.validateReferences(
                                constant(
                                        new Handle(
                                                Opcodes.H_GETSTATIC,
                                                child,
                                                "otherFlag",
                                                "I",
                                                false),
                                        "java/lang/Object"),
                                target));
        assertThrows(
                IllegalArgumentException.class,
                () ->
                        JarMigration.validateReferences(
                                constant(
                                        new Handle(
                                                Opcodes.H_NEWINVOKESPECIAL,
                                                child,
                                                "<init>",
                                                "()V",
                                                false),
                                        "java/lang/Object"),
                                target));
        Handle protectedMethod =
                new Handle(Opcodes.H_INVOKEVIRTUAL, API, "protectedMethod", "()V", false);
        assertDoesNotThrow(
                () -> JarMigration.validateReferences(constant(protectedMethod, API), target));
        assertThrows(
                IllegalArgumentException.class,
                () ->
                        JarMigration.validateReferences(
                                constant(protectedMethod, "java/lang/Object"), target));
    }

    @Test
    void validatesAndExecutesAPublishedInterfaceMethodReference() throws Exception {
        String handleType = NamespaceRemapper.NATIVE + "api/instance/InstanceHandle";
        ClassIndex target = new ClassIndex();
        try (var stream = InstanceHandle.class.getResourceAsStream('/' + handleType + ".class")) {
            target.add(stream.readAllBytes(), "published");
        }
        ClassNode node = consumer("java/lang/Object");
        MethodNode make =
                new MethodNode(
                        Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC,
                        "make",
                        "(L" + handleType + ";)Ljava/util/function/BooleanSupplier;",
                        null,
                        null);
        make.instructions.add(new VarInsnNode(Opcodes.ALOAD, 0));
        make.instructions.add(
                new InvokeDynamicInsnNode(
                        "getAsBoolean",
                        make.desc,
                        METAFACTORY,
                        Type.getMethodType("()Z"),
                        new Handle(Opcodes.H_INVOKEINTERFACE, handleType, "isVisible", "()Z", true),
                        Type.getMethodType("()Z")));
        make.instructions.add(new InsnNode(Opcodes.ARETURN));
        node.methods.add(make);
        Map<String, byte[]> output = encode(node);
        JarMigration.validateReferences(output, target);
        ClassLoader loader =
                new ClassLoader(getClass().getClassLoader()) {
                    @Override
                    protected Class<?> findClass(String name) throws ClassNotFoundException {
                        byte[] bytes = output.get(name.replace('.', '/'));
                        if (bytes == null) return super.findClass(name);
                        return defineClass(name, bytes, 0, bytes.length);
                    }
                };
        NativeHandle handle = new NativeHandle(0);
        handle.setVisible(false);
        BooleanSupplier supplier =
                (BooleanSupplier)
                        loader.loadClass(CALLER.replace('/', '.'))
                                .getMethod("make", InstanceHandle.class)
                                .invoke(null, handle);
        assertFalse(supplier.getAsBoolean());
    }

    private static ClassIndex target() {
        ClassNode api = consumer("java/lang/Object");
        api.name = API;
        for (String name : List.of("shared", "instance", "hidden", "protectedMethod", "<init>")) {
            int access =
                    name.equals("hidden")
                            ? Opcodes.ACC_PRIVATE | Opcodes.ACC_STATIC
                            : name.equals("protectedMethod")
                                    ? Opcodes.ACC_PROTECTED
                                    : Opcodes.ACC_PUBLIC
                                            | (name.equals("shared") ? Opcodes.ACC_STATIC : 0);
            api.methods.add(new MethodNode(access, name, "()V", null, null));
        }
        api.fields.add(
                new FieldNode(
                        Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC | Opcodes.ACC_FINAL,
                        "flag",
                        "I",
                        null,
                        1));
        ClassIndex target = new ClassIndex();
        target.add(api, "test");
        return target;
    }

    private static Map<String, byte[]> constant(Object value, String parent) {
        ClassNode node = consumer(parent);
        MethodNode method =
                new MethodNode(
                        Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC,
                        "constant",
                        "()Ljava/lang/Object;",
                        null,
                        null);
        method.instructions.add(new LdcInsnNode(value));
        method.instructions.add(new InsnNode(Opcodes.ARETURN));
        node.methods.add(method);
        return encode(node);
    }

    private static ClassNode consumer(String parent) {
        ClassNode node = new ClassNode();
        node.version = Opcodes.V25;
        node.access = Opcodes.ACC_PUBLIC;
        node.name = CALLER;
        node.superName = parent;
        return node;
    }

    private static Map<String, byte[]> encode(ClassNode node) {
        ClassWriter writer = new ClassWriter(ClassWriter.COMPUTE_MAXS);
        node.accept(writer);
        return Map.of(node.name, writer.toByteArray());
    }
}
