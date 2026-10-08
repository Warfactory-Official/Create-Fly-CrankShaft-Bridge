package mov.movblock.bytecode;

import static org.junit.jupiter.api.Assertions.assertEquals;

import dev.engine_room.flywheel.api.instance.InstanceHandle;
import fixture.NativeHandle;
import org.junit.jupiter.api.Test;
import org.lwjgl.system.MemoryUtil;

import java.util.List;
import java.util.Map;
import java.util.function.LongConsumer;

class NativePointerLocalsTest {
    private static Fixture compile() throws Exception {
        ClassIndex classes =
                NativeAbiTest.index(
                        "fixture/PointerFixture",
                        "fixture/PointerConsumer",
                        "fixture/PointerConsumer$LazyValue",
                        "fixture/PointerConsumer$LazyObject");
        var names =
                new NamespaceRemapper(
                        Map.of(WriterAnalyzer.WRITER, "java/util/function/LongConsumer"));
        var loader =
                NativeAbiTest.loader(
                        new ScalarMigrationCompiler()
                                .compile(classes, new WriterAnalyzer(classes).discover(), names));
        Class<?> type = loader.loadClass("fixture.PointerFixture");
        return new Fixture(
                type,
                loader.loadClass("fixture.PointerConsumer"),
                (LongConsumer) type.getMethod("writer").invoke(null));
    }

    @Test
    void batchesFieldReadsWritesAndLocalAliasesWithOnePointerQuery() throws Exception {
        Fixture fixture = compile();
        long pointer = MemoryUtil.nmemAllocChecked(16);
        try {
            NativeHandle handle = new NativeHandle(0);
            Object instance = fixture.instance(handle, pointer);
            for (String method : List.of("batch", "alias")) {
                int before = handle.pointerQueries();
                fixture.consumer().getMethod(method, fixture.type()).invoke(null, instance);
                assertEquals(1, handle.pointerQueries() - before, method);
                assertEquals(4, MemoryUtil.memGetFloat(pointer));
                assertEquals(5, MemoryUtil.memGetFloat(pointer + 4));
                assertEquals(6, MemoryUtil.memGetFloat(pointer + 8));
            }
            int before = handle.pointerQueries();
            fixture.consumer().getMethod("readAndWrite", fixture.type()).invoke(null, instance);
            assertEquals(1, handle.pointerQueries() - before);
            assertEquals(5, MemoryUtil.memGetFloat(pointer));
            assertEquals(7, MemoryUtil.memGetFloat(pointer + 4));
            assertEquals(11, MemoryUtil.memGetFloat(pointer + 8));
        } finally {
            MemoryUtil.nmemFree(pointer);
        }
    }

    @Test
    void keepsDifferentAndReassignedInstanceArgumentsSeparate() throws Exception {
        Fixture fixture = compile();
        long first = MemoryUtil.nmemAllocChecked(16);
        long second = MemoryUtil.nmemAllocChecked(16);
        try {
            NativeHandle a = new NativeHandle(0);
            NativeHandle b = new NativeHandle(0);
            Object one = fixture.instance(a, first);
            Object two = fixture.instance(b, second);
            fixture.consumer()
                    .getMethod("distinct", fixture.type(), fixture.type())
                    .invoke(null, one, two);
            assertEquals(1, a.pointerQueries());
            assertEquals(1, b.pointerQueries());
            assertEquals(1, MemoryUtil.memGetFloat(first));
            assertEquals(3, MemoryUtil.memGetFloat(first + 4));
            assertEquals(2, MemoryUtil.memGetFloat(second));
            assertEquals(4, MemoryUtil.memGetFloat(second + 4));
            fixture.consumer()
                    .getMethod("reassign", fixture.type(), fixture.type())
                    .invoke(null, one, two);
            assertEquals(2, a.pointerQueries());
            assertEquals(2, b.pointerQueries());
            assertEquals(5, MemoryUtil.memGetFloat(first));
            assertEquals(3, MemoryUtil.memGetFloat(first + 4));
            assertEquals(6, MemoryUtil.memGetFloat(second + 4));
            assertEquals(7, MemoryUtil.memGetFloat(second + 8));
        } finally {
            MemoryUtil.nmemFree(second);
            MemoryUtil.nmemFree(first);
        }
    }

    @Test
    void refreshesPointersAfterCallbacksBranchesLoopsAndExceptionHandlers() throws Exception {
        Fixture fixture = compile();
        long first = MemoryUtil.nmemAllocChecked(16);
        long second = MemoryUtil.nmemAllocChecked(16);
        try {
            NativeHandle handle = new NativeHandle(0);
            Object instance = fixture.instance(handle, first);
            Runnable relocate =
                    () -> {
                        MemoryUtil.memCopy(first, second, 16);
                        handle.move(second);
                    };
            for (String method : List.of("callback", "branch", "handler")) {
                MemoryUtil.memSet(first, 0, 16);
                MemoryUtil.memSet(second, 0, 16);
                handle.move(first);
                int before = handle.pointerQueries();
                if (method.equals("branch")) {
                    fixture.consumer()
                            .getMethod(method, fixture.type(), boolean.class, Runnable.class)
                            .invoke(null, instance, true, relocate);
                } else {
                    Runnable action =
                            method.equals("handler")
                                    ? () -> {
                                        relocate.run();
                                        throw new IllegalStateException();
                                    }
                                    : relocate;
                    fixture.consumer()
                            .getMethod(method, fixture.type(), Runnable.class)
                            .invoke(null, instance, action);
                }
                assertEquals(2, handle.pointerQueries() - before, method);
                assertEquals(1, MemoryUtil.memGetFloat(first), method);
                assertEquals(0, MemoryUtil.memGetFloat(first + 4), method);
                assertEquals(
                        method.equals("handler") ? 3 : 2,
                        MemoryUtil.memGetFloat(second + 4),
                        method);
                assertEquals(
                        method.equals("handler") ? 4 : 3,
                        MemoryUtil.memGetFloat(second + 8),
                        method);
            }
            handle.move(first);
            boolean[] atFirst = {true};
            Runnable alternate =
                    () -> {
                        long source = atFirst[0] ? first : second;
                        long target = atFirst[0] ? second : first;
                        MemoryUtil.memCopy(source, target, 16);
                        handle.move(target);
                        atFirst[0] = !atFirst[0];
                    };
            int before = handle.pointerQueries();
            assertEquals(
                    3.0f,
                    fixture.consumer()
                            .getMethod("loop", fixture.type(), Runnable.class)
                            .invoke(null, instance, alternate));
            assertEquals(3, handle.pointerQueries() - before);
            assertEquals(2, MemoryUtil.memGetFloat(second));
            assertEquals(3, MemoryUtil.memGetFloat(second + 4));
        } finally {
            MemoryUtil.nmemFree(second);
            MemoryUtil.nmemFree(first);
        }
    }

    private record Fixture(Class<?> type, Class<?> consumer, LongConsumer seed) {
        Object instance(NativeHandle handle, long pointer) throws Exception {
            Object instance = type.getConstructor(InstanceHandle.class).newInstance(handle);
            handle.move(pointer);
            seed.accept(pointer);
            return instance;
        }
    }

    @Test
    void refreshesAcrossClassInitializersIncludingAllocationBeforeConstructorArguments()
            throws Exception {
        Fixture fixture = compile();
        long first = MemoryUtil.nmemAllocChecked(16);
        long second = MemoryUtil.nmemAllocChecked(16);
        try {
            NativeHandle handle = new NativeHandle(0);
            Object instance = fixture.instance(handle, first);
            Runnable relocate =
                    () -> {
                        MemoryUtil.memCopy(first, second, 16);
                        handle.move(second);
                    };
            fixture.consumer().getField("initializer").set(null, relocate);
            fixture.consumer()
                    .getMethod("classInitialization", fixture.type())
                    .invoke(null, instance);
            assertEquals(2, handle.pointerQueries());
            assertEquals(0, MemoryUtil.memGetFloat(first + 4));
            assertEquals(2, MemoryUtil.memGetFloat(second + 4));
            assertEquals(3, MemoryUtil.memGetFloat(second + 8));

            handle.move(first);
            Runnable moveAndChange =
                    () -> {
                        relocate.run();
                        MemoryUtil.memPutFloat(second, 10);
                        MemoryUtil.memPutFloat(second + 4, 20);
                    };
            fixture.consumer().getField("initializer").set(null, moveAndChange);
            int before = handle.pointerQueries();
            assertEquals(
                    30.0f,
                    fixture.consumer()
                            .getMethod("allocationInitialization", fixture.type())
                            .invoke(null, instance));
            assertEquals(2, handle.pointerQueries() - before);
            assertEquals(1, MemoryUtil.memGetFloat(first));
        } finally {
            MemoryUtil.nmemFree(second);
            MemoryUtil.nmemFree(first);
        }
    }
}
