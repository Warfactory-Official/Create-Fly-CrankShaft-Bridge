package mov.movblock.bytecode;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.engine_room.flywheel.api.instance.InstanceHandle;
import fixture.NativeHandle;
import mov.movblock.runtime.BorrowedArguments;
import org.joml.Matrix4f;
import org.joml.Matrix4fc;
import org.joml.Vector3f;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.lwjgl.system.MemoryUtil;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.FieldInsnNode;
import org.objectweb.asm.tree.InsnNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;
import org.objectweb.asm.tree.VarInsnNode;

import java.lang.reflect.InvocationTargetException;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.LongConsumer;

class ReadOnlyParametersTest {
    @ParameterizedTest
    @ValueSource(strings = {"transformPosition", "transformDirection", "transformProject"})
    void readsOwnedPoseIntoADestinationWithoutPublishingOrChangingNativeStorage(String operation)
            throws Exception {
        ClassIndex classes = index();
        String owner = "fixture/CompositeFixture";
        MethodNode read =
                new MethodNode(
                        Opcodes.ACC_PUBLIC,
                        "readPose",
                        "(FFFLorg/joml/Vector3f;)Lorg/joml/Vector3f;",
                        null,
                        null);
        read.instructions.add(new VarInsnNode(Opcodes.ALOAD, 0));
        read.instructions.add(
                new FieldInsnNode(Opcodes.GETFIELD, owner, "pose", "Lorg/joml/Matrix4f;"));
        for (int argument = 1; argument <= 3; argument++)
            read.instructions.add(new VarInsnNode(Opcodes.FLOAD, argument));
        read.instructions.add(new VarInsnNode(Opcodes.ALOAD, 4));
        read.instructions.add(
                new MethodInsnNode(
                        Opcodes.INVOKEVIRTUAL, "org/joml/Matrix4f", operation, read.desc, false));
        read.instructions.add(new InsnNode(Opcodes.ARETURN));
        read.maxStack = 5;
        read.maxLocals = 5;
        classes.classes().get(owner).methods.add(read);
        Class<?> type =
                NativeAbiTest.loader(compile(classes)).loadClass("fixture.CompositeFixture");
        long pointer = MemoryUtil.nmemCallocChecked(1, 128);
        try {
            NativeHandle handle = new NativeHandle(0);
            Object instance = type.getConstructor(InstanceHandle.class).newInstance(handle);
            handle.move(pointer);
            ((LongConsumer) type.getMethod("writer").invoke(null)).accept(pointer);
            Matrix4f pose = new Matrix4f().translation(2, 3, 4);
            type.getMethod("setTransform", Matrix4fc.class).invoke(instance, pose);
            byte[] before = new byte[128];
            MemoryUtil.memByteBuffer(pointer, 128).get(before);
            int queries = handle.pointerQueries();
            Vector3f destination = new Vector3f();
            assertSame(
                    destination,
                    type.getMethod(
                                    "readPose",
                                    float.class,
                                    float.class,
                                    float.class,
                                    Vector3f.class)
                            .invoke(instance, 5f, 6f, 7f, destination));
            assertEquals(
                    operation.equals("transformDirection")
                            ? new Vector3f(5, 6, 7)
                            : new Vector3f(7, 9, 11),
                    destination);
            byte[] after = new byte[128];
            MemoryUtil.memByteBuffer(pointer, 128).get(after);
            assertArrayEquals(before, after);
            assertEquals(queries, handle.pointerQueries());
            assertEquals(pose, type.getField("pose").get(instance));
        } finally {
            MemoryUtil.nmemFree(pointer);
        }
    }

    @Test
    void admitsAProvenLateSubclassAndCachesItsDispatchProof() throws Exception {
        ClassIndex classes = index();
        addNativeObserver(classes, false);
        String base = "fixture/BorrowedHelpers$NativeObserver";
        String late = "fixture/LateNativeObserver";
        addBorrow(classes, base, "read", "pose", false);
        Map<String, byte[]> output = new HashMap<>(compile(classes));
        classes.add(nativeSubclass(late, base), "late module");
        output.put(late, compile(classes).get(late));
        String unsafe = "fixture/BorrowedHelpers$MutatingNativeObserver";
        try (var stream = getClass().getResourceAsStream('/' + unsafe + ".class")) {
            byte[] bytes = stream.readAllBytes();
            output.put(unsafe, bytes);
            classes.add(bytes, "late unsafe module");
        }
        ClassLoader loader = NativeAbiTest.loader(output);
        ReadOnlyParameters proof = new ReadOnlyParameters(classes);
        int[] checks = {0};
        BorrowedArguments.installVerifier(
                (actual, declared, operation) -> {
                    if (actual.getClassLoader() != loader) return false;
                    checks[0]++;
                    return proof.verifiesReceiver(
                            actual.getName().replace('.', '/'),
                            new MethodInsnNode(
                                    Opcodes.INVOKEVIRTUAL,
                                    base,
                                    "read",
                                    "(Lorg/joml/Matrix4fc;)F",
                                    false),
                            0);
                });
        Class<?> instanceType = loader.loadClass("fixture.CompositeFixture");
        Class<?> readerType = loader.loadClass(base.replace('/', '.'));
        long pointer = MemoryUtil.nmemAllocChecked(128);
        try {
            NativeHandle handle = new NativeHandle(0);
            Object instance = instanceType.getConstructor(InstanceHandle.class).newInstance(handle);
            handle.move(pointer);
            ((LongConsumer) instanceType.getMethod("writer").invoke(null)).accept(pointer);
            Object reader =
                    loader.loadClass(late.replace('/', '.'))
                            .getConstructor(InstanceHandle.class)
                            .newInstance(handle);
            for (int index = 0; index < 2; index++)
                assertEquals(
                        1f, instanceType.getMethod("borrow", readerType).invoke(instance, reader));
            assertEquals(1, checks[0]);
            Object mutator =
                    loader.loadClass(unsafe.replace('/', '.'))
                            .getConstructor(InstanceHandle.class)
                            .newInstance(handle);
            for (int index = 0; index < 2; index++) {
                var failure =
                        assertThrows(
                                InvocationTargetException.class,
                                () ->
                                        instanceType
                                                .getMethod("borrow", readerType)
                                                .invoke(instance, mutator));
                assertInstanceOf(IllegalStateException.class, failure.getCause());
            }
            assertEquals(2, checks[0]);
            assertEquals(1f, MemoryUtil.memGetFloat(pointer));
        } finally {
            MemoryUtil.nmemFree(pointer);
        }
    }

    @Test
    void leavesUnusedOptionalClassesUnloadedAndChecksDefiningLoaderIdentity() throws Exception {
        ClassIndex classes = index();
        addNativeObserver(classes, false);
        String base = "fixture/BorrowedHelpers$NativeObserver",
                safeName = "fixture/SafeNativeObserver";
        ClassNode safe = nativeSubclass(safeName, base);
        classes.add(safe, "fixture");
        ClassNode optional = nativeSubclass("fixture/OptionalNativeObserver", base);
        optional.interfaces.add("fixture/UnavailableFeature");
        classes.add(optional, "fixture");
        addBorrow(classes, base, "read", "pose", false);
        Map<String, byte[]> output = new HashMap<>(compile(classes));
        String original = "fixture/BorrowedHelpers$MutatingNativeObserver";
        byte[] shadow;
        try (var stream = getClass().getResourceAsStream('/' + original + ".class")) {
            byte[] bytes = stream.readAllBytes();
            output.put(original, bytes);
            var node = new ClassNode();
            new ClassReader(bytes).accept(node, 0);
            var writer = new ClassWriter(0);
            new NamespaceRemapper(Map.of(original, safeName)).remap(node).accept(writer);
            shadow = writer.toByteArray();
        }
        ClassLoader loader = NativeAbiTest.loader(output);
        Class<?> type = loader.loadClass("fixture.CompositeFixture");
        Class<?> observerType = loader.loadClass(base.replace('/', '.'));
        ClassLoader otherLoader =
                new ClassLoader(loader) {
                    @Override
                    protected Class<?> loadClass(String name, boolean resolve)
                            throws ClassNotFoundException {
                        if (!name.equals(safeName.replace('/', '.')))
                            return super.loadClass(name, resolve);
                        Class<?> found = findLoadedClass(name);
                        if (found == null) found = defineClass(name, shadow, 0, shadow.length);
                        if (resolve) resolveClass(found);
                        return found;
                    }
                };
        long pointer = MemoryUtil.nmemAllocChecked(128);
        try {
            NativeHandle handle = new NativeHandle(0);
            Object instance = type.getConstructor(InstanceHandle.class).newInstance(handle);
            handle.move(pointer);
            ((LongConsumer) type.getMethod("writer").invoke(null)).accept(pointer);
            Object reader = observerType.getConstructor(InstanceHandle.class).newInstance(handle);
            assertEquals(1f, type.getMethod("borrow", observerType).invoke(instance, reader));
            Object shadowed =
                    otherLoader
                            .loadClass(safeName.replace('/', '.'))
                            .getConstructor(InstanceHandle.class)
                            .newInstance(handle);
            var failure =
                    assertThrows(
                            InvocationTargetException.class,
                            () ->
                                    type.getMethod("borrow", observerType)
                                            .invoke(instance, shadowed));
            assertInstanceOf(IllegalStateException.class, failure.getCause());
            assertEquals(1f, ((Matrix4f) type.getField("pose").get(instance)).m00());
            assertEquals(1f, MemoryUtil.memGetFloat(pointer));
        } finally {
            MemoryUtil.nmemFree(pointer);
        }
    }

    private static ClassNode nativeSubclass(String name, String base) {
        ClassNode node = new ClassNode();
        node.version = Opcodes.V25;
        node.access = Opcodes.ACC_PUBLIC;
        node.name = name;
        node.superName = base;
        MethodNode constructor =
                new MethodNode(
                        Opcodes.ACC_PUBLIC,
                        "<init>",
                        "(Ldev/engine_room/flywheel/api/instance/InstanceHandle;)V",
                        null,
                        null);
        constructor.instructions.add(new VarInsnNode(Opcodes.ALOAD, 0));
        constructor.instructions.add(new VarInsnNode(Opcodes.ALOAD, 1));
        constructor.instructions.add(
                new MethodInsnNode(Opcodes.INVOKESPECIAL, base, "<init>", constructor.desc, false));
        constructor.instructions.add(new InsnNode(Opcodes.RETURN));
        constructor.maxStack = 2;
        constructor.maxLocals = 2;
        node.methods.add(constructor);
        return node;
    }

    @Test
    void checksConcreteNativeReadersAndRejectsAnUnknownOverrideBeforeItCanMutate()
            throws Exception {
        for (String operation : List.of("read", "finalRead")) {
            ClassIndex classes = index();
            addNativeObserver(classes, false);
            addBorrow(classes, "fixture/BorrowedHelpers$NativeObserver", operation, "pose", false);
            MethodNode repeated =
                    new MethodNode(
                            Opcodes.ACC_PUBLIC,
                            "borrowAgain",
                            "(Lfixture/BorrowedHelpers$NativeObserver;)F",
                            null,
                            null);
            classes.classes().get("fixture/CompositeFixture").methods.getLast().accept(repeated);
            repeated.name = "borrowAgain";
            classes.classes().get("fixture/CompositeFixture").methods.add(repeated);
            Map<String, byte[]> output = new HashMap<>(compile(classes));
            String unknown = "fixture/BorrowedHelpers$MutatingNativeObserver";
            try (var stream = getClass().getResourceAsStream('/' + unknown + ".class")) {
                output.put(unknown, stream.readAllBytes());
            }
            ClassLoader loader = NativeAbiTest.loader(output);
            Class<?> type = loader.loadClass("fixture.CompositeFixture");
            Class<?> observerType = loader.loadClass("fixture.BorrowedHelpers$NativeObserver");
            long pointer = MemoryUtil.nmemAllocChecked(128);
            try {
                NativeHandle handle = new NativeHandle(0);
                Object instance = type.getConstructor(InstanceHandle.class).newInstance(handle);
                handle.move(pointer);
                ((LongConsumer) type.getMethod("writer").invoke(null)).accept(pointer);
                Object reader =
                        observerType.getConstructor(InstanceHandle.class).newInstance(handle);
                assertEquals(1f, type.getMethod("borrow", observerType).invoke(instance, reader));
                assertEquals(
                        1f, type.getMethod("borrowAgain", observerType).invoke(instance, reader));
                Object unsafe =
                        loader.loadClass(unknown.replace('/', '.'))
                                .getConstructor(InstanceHandle.class)
                                .newInstance(handle);
                var failure =
                        assertThrows(
                                InvocationTargetException.class,
                                () ->
                                        type.getMethod("borrow", observerType)
                                                .invoke(instance, unsafe));
                assertInstanceOf(IllegalStateException.class, failure.getCause());
                assertTrue(
                        failure.getCause()
                                .getMessage()
                                .contains("Unverified borrowed JOML receiver"));
                var repeatedFailure =
                        assertThrows(
                                InvocationTargetException.class,
                                () ->
                                        type.getMethod("borrowAgain", observerType)
                                                .invoke(instance, unsafe));
                assertInstanceOf(IllegalStateException.class, repeatedFailure.getCause());
                assertEquals(1f, ((Matrix4f) type.getField("pose").get(instance)).m00());
                assertEquals(1f, MemoryUtil.memGetFloat(pointer));
            } finally {
                MemoryUtil.nmemFree(pointer);
            }
        }
    }

    @Test
    void rejectsKnownMutatingOverridesAndDoesNotInferExactTypesThroughFactoryReturns()
            throws Exception {
        for (boolean includeOverride : List.of(true, false)) {
            ClassIndex classes = index();
            addNativeObserver(classes, includeOverride);
            addBorrow(
                    classes,
                    "fixture/BorrowedHelpers$NativeObserver",
                    includeOverride ? "read" : "viaOther",
                    "pose",
                    false);
            var failure = assertThrows(IllegalArgumentException.class, () -> compile(classes));
            assertTrue(failure.getMessage().contains("unverified argument"), failure.getMessage());
        }
    }

    private void addNativeObserver(ClassIndex classes, boolean includeOverride) throws Exception {
        for (String name :
                includeOverride
                        ? List.of(
                                "fixture/BorrowedHelpers$NativeObserver",
                                "fixture/BorrowedHelpers$MutatingNativeObserver")
                        : List.of("fixture/BorrowedHelpers$NativeObserver")) {
            try (var stream = getClass().getResourceAsStream('/' + name + ".class")) {
                classes.add(stream.readAllBytes(), "fixture");
            }
        }
    }

    @Test
    void rejectsComponentMutationAndUnresolvedVirtualDispatch() throws Exception {
        for (boolean component : List.of(true, false)) {
            ClassIndex classes = index();
            addBorrow(
                    classes,
                    component ? "fixture/BorrowedHelpers" : "fixture/BorrowedHelpers$Observer",
                    component ? "mutateComponent" : "read",
                    component ? "rotation" : "pose",
                    component);
            var failure = assertThrows(IllegalArgumentException.class, () -> compile(classes));
            assertTrue(failure.getMessage().contains("unverified argument"), failure.getMessage());
        }
    }

    @Test
    void acceptsProvenStaticFinalMethodAndFinalClassReaders() throws Exception {
        for (String[] reader :
                List.of(
                        new String[] {"fixture/BorrowedHelpers", "read"},
                        new String[] {"fixture/BorrowedHelpers$Observer", "finalRead"},
                        new String[] {"fixture/BorrowedHelpers$FinalObserver", "read"})) {
            ClassIndex classes = index();
            boolean isStatic = reader[0].equals("fixture/BorrowedHelpers");
            addBorrow(classes, reader[0], reader[1], "pose", isStatic);
            ClassLoader loader = NativeAbiTest.loader(compile(classes));
            Class<?> type = loader.loadClass("fixture.CompositeFixture");
            long pointer = MemoryUtil.nmemAllocChecked(128);
            try {
                NativeHandle handle = new NativeHandle(0);
                Object instance = type.getConstructor(InstanceHandle.class).newInstance(handle);
                handle.move(pointer);
                ((LongConsumer) type.getMethod("writer").invoke(null)).accept(pointer);
                Object value;
                if (isStatic) value = type.getMethod("borrow").invoke(instance);
                else {
                    Class<?> helper = loader.loadClass(reader[0].replace('/', '.'));
                    value =
                            type.getMethod("borrow", helper)
                                    .invoke(instance, helper.getConstructor().newInstance());
                }
                assertEquals(1f, value);
                assertEquals(1f, MemoryUtil.memGetFloat(pointer));
            } finally {
                MemoryUtil.nmemFree(pointer);
            }
        }
    }

    private static ClassIndex index() throws Exception {
        return NativeAbiTest.index(
                "fixture/CompositeFixture",
                "fixture/BorrowedHelpers",
                "fixture/BorrowedHelpers$Observer",
                "fixture/BorrowedHelpers$FinalObserver");
    }

    private static Map<String, byte[]> compile(ClassIndex classes) {
        var writers = new WriterAnalyzer(classes).discover();
        var layouts = new NormalizedLayouts(List.of(), writers, NativeStoragePlan.compile(writers));
        return BatchMigrationCompiler.compile(
                classes,
                layouts,
                new NamespaceRemapper(
                        Map.of(WriterAnalyzer.WRITER, "java/util/function/LongConsumer")));
    }

    private static void addBorrow(
            ClassIndex classes, String helper, String name, String field, boolean isStatic) {
        String owner = "fixture/CompositeFixture";
        String value = field.equals("pose") ? "Matrix4f" : "Quaternionf";
        MethodNode method =
                new MethodNode(
                        Opcodes.ACC_PUBLIC,
                        "borrow",
                        isStatic ? "()F" : "(L" + helper + ";)F",
                        null,
                        null);
        if (!isStatic) method.instructions.add(new VarInsnNode(Opcodes.ALOAD, 1));
        method.instructions.add(new VarInsnNode(Opcodes.ALOAD, 0));
        method.instructions.add(
                new FieldInsnNode(Opcodes.GETFIELD, owner, field, "Lorg/joml/" + value + ';'));
        method.instructions.add(
                new MethodInsnNode(
                        isStatic ? Opcodes.INVOKESTATIC : Opcodes.INVOKEVIRTUAL,
                        helper,
                        name,
                        "(Lorg/joml/" + value + "c;)F",
                        false));
        method.instructions.add(new InsnNode(Opcodes.FRETURN));
        method.maxLocals = isStatic ? 1 : 2;
        method.maxStack = 2;
        classes.classes().get(owner).methods.add(method);
    }
}
