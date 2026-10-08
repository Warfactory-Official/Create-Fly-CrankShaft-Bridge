package mov.movblock.bytecode;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;

import dev.engine_room.flywheel.api.instance.InstanceHandle;
import fixture.NativeHandle;
import org.joml.Matrix4f;
import org.joml.Matrix4fc;
import org.junit.jupiter.api.Test;
import org.lwjgl.system.MemoryUtil;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.ClassNode;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.function.LongConsumer;

class PublicationCoalescingTest {
    @Test
    void publishesCompletedMutationsWhenAnIntermediateInstructionThrows() throws Exception {
        ClassIndex classes = NativeAbiTest.index("fixture/CompositeFixture");
        var writers = new WriterAnalyzer(classes).discover();
        var layout = new NormalizedLayouts(List.of(), writers, NativeStoragePlan.compile(writers));
        var names =
                new NamespaceRemapper(
                        Map.of(WriterAnalyzer.WRITER, "java/util/function/LongConsumer"));
        var compiled = new InstanceMigrationCompiler().compile(classes, layout, names);
        ClassNode emitted = new ClassNode();
        new ClassReader(compiled.get("fixture/CompositeFixture")).accept(emitted, 0);
        var separate =
                emitted.methods.stream()
                        .filter(method -> method.name.equals("separateStatements"))
                        .findFirst()
                        .orElseThrow();
        assertEquals(
                1,
                Arrays.stream(separate.instructions.toArray())
                        .filter(instruction -> instruction.getOpcode() == Opcodes.ASTORE)
                        .count());
        Class<?> type = NativeAbiTest.loader(compiled).loadClass("fixture.CompositeFixture");
        long pointer = MemoryUtil.nmemAllocChecked(128);
        try {
            Object[][] cases = {
                {
                    "divideBetweenMutations",
                    new Class<?>[] {int.class},
                    new Object[] {0},
                    ArithmeticException.class
                },
                {
                    "arrayBetweenMutations",
                    new Class<?>[] {float[].class, int.class},
                    new Object[] {null, 0},
                    NullPointerException.class
                },
                {
                    "arrayBetweenMutations",
                    new Class<?>[] {float[].class, int.class},
                    new Object[] {new float[0], 0},
                    ArrayIndexOutOfBoundsException.class
                },
                {
                    "castBetweenMutations",
                    new Class<?>[] {Object.class},
                    new Object[] {new Object()},
                    ClassCastException.class
                }
            };
            for (Object[] test : cases) {
                NativeHandle handle = new NativeHandle(0);
                Object instance = type.getConstructor(InstanceHandle.class).newInstance(handle);
                handle.move(pointer);
                ((LongConsumer) type.getMethod("writer").invoke(null)).accept(pointer);
                var method = type.getMethod((String) test[0], (Class<?>[]) test[1]);
                var failure =
                        assertThrows(
                                InvocationTargetException.class,
                                () -> method.invoke(instance, (Object[]) test[2]));
                assertInstanceOf((Class<?>) test[3], failure.getCause());
                assertMatrix(pointer, new Matrix4f().translate(1, 2, 3));
                assertEquals(
                        type.getField("pose").get(instance), new Matrix4f().translate(1, 2, 3));
            }
            NativeHandle handle = new NativeHandle(0);
            Object instance = type.getConstructor(InstanceHandle.class).newInstance(handle);
            handle.move(pointer);
            ((LongConsumer) type.getMethod("writer").invoke(null)).accept(pointer);
            boolean[] observed = {false};
            Runnable observer =
                    () -> {
                        assertMatrix(pointer, new Matrix4f().translate(1, 2, 3));
                        observed[0] = true;
                    };
            type.getMethod("caughtDivision", int.class, Runnable.class)
                    .invoke(instance, 0, observer);
            assertEquals(true, observed[0]);
            type.getMethod("divideBetweenMutations", int.class).invoke(instance, 1);
            assertMatrix(
                    pointer,
                    new Matrix4f().translate(1, 2, 3).translate(1, 2, 3).translate(4, 5, 6));
        } finally {
            MemoryUtil.nmemFree(pointer);
        }
    }

    @Test
    void publishesPrimitiveChainsOnceAndPreservesObserversAndRelocation() throws Exception {
        ClassIndex classes = NativeAbiTest.index("fixture/CompositeFixture");
        var writers = new WriterAnalyzer(classes).discover();
        var layout = new NormalizedLayouts(List.of(), writers, NativeStoragePlan.compile(writers));
        var names =
                new NamespaceRemapper(
                        Map.of(WriterAnalyzer.WRITER, "java/util/function/LongConsumer"));
        Class<?> type =
                NativeAbiTest.loader(
                                new InstanceMigrationCompiler().compile(classes, layout, names))
                        .loadClass("fixture.CompositeFixture");
        long first = MemoryUtil.nmemAllocChecked(128), second = MemoryUtil.nmemAllocChecked(128);
        try {
            NativeHandle handle = new NativeHandle(0);
            Object instance = type.getConstructor(InstanceHandle.class).newInstance(handle);
            handle.move(first);
            ((LongConsumer) type.getMethod("writer").invoke(null)).accept(first);
            type.getMethod("centered", float.class).invoke(instance, .3f);
            assertEquals(1, handle.pointerQueries());
            Matrix4f expected =
                    new Matrix4f()
                            .translate(.5f, .5f, .5f)
                            .rotateX(.3f)
                            .translate(-.5f, -.5f, -.5f);
            assertMatrix(first, expected);
            int before = handle.pointerQueries();
            Runnable observe =
                    () -> {
                        assertMatrix(first, new Matrix4f(expected).translate(1, 2, 3));
                        MemoryUtil.memCopy(first, second, 128);
                        handle.move(second);
                    };
            type.getMethod("observed", Runnable.class).invoke(instance, observe);
            assertEquals(2, handle.pointerQueries() - before);
            assertMatrix(
                    second,
                    new Matrix4f(expected).translate(1, 2, 3).translate(4, 5, 6).rotateX(.2f));
            Matrix4f snapshot = new Matrix4f((Matrix4f) type.getField("pose").get(instance));
            boolean[] observed = {false};
            Matrix4f identity = new Matrix4f();
            Matrix4fc observer =
                    (Matrix4fc)
                            Proxy.newProxyInstance(
                                    getClass().getClassLoader(),
                                    new Class<?>[] {Matrix4fc.class},
                                    (proxy, method, args) -> {
                                        if (!observed[0]) {
                                            observed[0] = true;
                                            assertMatrix(
                                                    second,
                                                    new Matrix4f(snapshot).translate(1, 2, 3));
                                            MemoryUtil.memCopy(second, first, 128);
                                            handle.move(first);
                                        }
                                        return method.invoke(identity, args);
                                    });
            before = handle.pointerQueries();
            type.getMethod("borrowedObserver", Matrix4fc.class).invoke(instance, observer);
            assertEquals(2, handle.pointerQueries() - before);
            assertMatrix(
                    first,
                    new Matrix4f(snapshot).translate(1, 2, 3).mul(identity).translate(4, 5, 6));
            before = handle.pointerQueries();
            type.getMethod("resetObjects").invoke(instance);
            assertEquals(
                    1,
                    handle.pointerQueries() - before,
                    "Different owned fields share the address");
            assertMatrix(first, new Matrix4f());
            assertEquals(1, MemoryUtil.memGetFloat(first + 76));
            before = handle.pointerQueries();
            type.getMethod("separateStatements", float.class).invoke(instance, .3f);
            assertEquals(
                    1,
                    handle.pointerQueries() - before,
                    "Separate loads of the same field coalesce");
            assertMatrix(first, expected);
            NativeHandle otherHandle = new NativeHandle(0);
            Object other = type.getConstructor(InstanceHandle.class).newInstance(otherHandle);
            otherHandle.move(second);
            ((LongConsumer) type.getMethod("writer").invoke(null)).accept(second);
            before = handle.pointerQueries();
            type.getMethod("distinctOwners", type, type).invoke(null, instance, other);
            assertEquals(1, handle.pointerQueries() - before);
            assertEquals(1, otherHandle.pointerQueries());
            assertMatrix(first, new Matrix4f(expected).translate(1, 2, 3).rotateX(.2f));
            assertMatrix(second, new Matrix4f().translate(4, 5, 6));
        } finally {
            MemoryUtil.nmemFree(second);
            MemoryUtil.nmemFree(first);
        }
    }

    private static void assertMatrix(long pointer, Matrix4f matrix) {
        float[] values = matrix.get(new float[16]);
        for (int i = 0; i < 16; i++)
            assertEquals(values[i], MemoryUtil.memGetFloat(pointer + i * 4L));
    }
}
