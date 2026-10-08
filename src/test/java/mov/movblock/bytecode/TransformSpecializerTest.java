package mov.movblock.bytecode;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;

import dev.engine_room.flywheel.api.instance.InstanceHandle;
import fixture.NativeHandle;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Vec3i;
import org.junit.jupiter.api.Test;
import org.lwjgl.system.MemoryUtil;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.FieldInsnNode;

import java.util.List;
import java.util.Map;
import java.util.function.LongConsumer;

class TransformSpecializerTest {
    @Test
    void specializesProvenCoordinatesAndPreservesObservingCustomGetters() throws Exception {
        Class<?> type = loader(index()).loadClass("fixture.CoordinateFixture");
        long first = MemoryUtil.nmemAllocChecked(16), second = MemoryUtil.nmemAllocChecked(16);
        try {
            NativeHandle handle = new NativeHandle(0);
            Object instance = type.getConstructor(InstanceHandle.class).newInstance(handle);
            handle.move(first);
            ((LongConsumer) type.getMethod("writer").invoke(null)).accept(first);
            for (Vec3i value :
                    List.of(
                            new Vec3i(2, 3, 4),
                            new BlockPos(2, 3, 4),
                            new BlockPos.MutableBlockPos(2, 3, 4))) {
                int before = handle.pointerQueries();
                assertSame(
                        instance, type.getMethod("position", Vec3i.class).invoke(instance, value));
                assertEquals(1, handle.pointerQueries() - before);
                coordinates(first, 2, 3, 4);
            }
            Vec3i observing =
                    new Vec3i(7, 8, 9) {
                        @Override
                        public int getY() {
                            assertEquals(7f, MemoryUtil.memGetFloat(first));
                            MemoryUtil.memCopy(first, second, 16);
                            handle.move(second);
                            return super.getY();
                        }
                    };
            int before = handle.pointerQueries();
            type.getMethod("position", Vec3i.class).invoke(instance, observing);
            assertEquals(3, handle.pointerQueries() - before);
            coordinates(first, 7, 3, 4);
            coordinates(second, 7, 8, 9);
        } finally {
            MemoryUtil.nmemFree(second);
            MemoryUtil.nmemFree(first);
        }
    }

    @Test
    void preservesUnrelatedAndCustomInstancePositionMethods() throws Exception {
        for (boolean missingOverload : List.of(false, true)) {
            ClassIndex classes = index();
            if (missingOverload)
                classes.classes()
                        .get("fixture/CustomCoordinateFixture")
                        .methods
                        .removeIf(
                                method ->
                                        method.name.equals("position")
                                                && method.desc.equals(
                                                        "(FFF)Lfixture/CustomCoordinateFixture;"));
            ClassLoader loader = loader(classes);
            Class<?> unrelated = loader.loadClass("fixture.UnrelatedPositionFixture");
            Object object = unrelated.getConstructor().newInstance();
            unrelated.getMethod("position", Vec3i.class).invoke(object, new Vec3i(2, 3, 4));
            assertEquals(1, unrelated.getField("effect").getInt(object));
            Class<?> type = loader.loadClass("fixture.CustomCoordinateFixture");
            long pointer = MemoryUtil.nmemAllocChecked(16);
            try {
                NativeHandle handle = new NativeHandle(0);
                Object instance = type.getConstructor(InstanceHandle.class).newInstance(handle);
                handle.move(pointer);
                ((LongConsumer) type.getMethod("writer").invoke(null)).accept(pointer);
                type.getMethod("position", Vec3i.class).invoke(instance, new Vec3i(2, 3, 4));
                coordinates(pointer, 100, 0, 0);
            } finally {
                MemoryUtil.nmemFree(pointer);
            }
        }
    }

    @Test
    void retainsCoordinateBodyWhenTheFloatOverloadStoresDifferentFields() throws Exception {
        ClassIndex classes = index();
        var node = classes.classes().get("fixture/CoordinateFixture");
        var overload =
                node.methods.stream()
                        .filter(method -> method.desc.equals("(FFF)Lfixture/CoordinateFixture;"))
                        .findFirst()
                        .orElseThrow();
        for (var instruction : overload.instructions) {
            if (instruction instanceof FieldInsnNode field
                    && field.getOpcode() == Opcodes.PUTFIELD
                    && field.name.equals("x")) field.name = "z";
        }
        Class<?> type = loader(classes).loadClass("fixture.CoordinateFixture");
        long pointer = MemoryUtil.nmemAllocChecked(16);
        try {
            NativeHandle handle = new NativeHandle(0);
            Object instance = type.getConstructor(InstanceHandle.class).newInstance(handle);
            handle.move(pointer);
            ((LongConsumer) type.getMethod("writer").invoke(null)).accept(pointer);
            type.getMethod("position", Vec3i.class).invoke(instance, new Vec3i(2, 3, 4));
            coordinates(pointer, 2, 3, 4);
        } finally {
            MemoryUtil.nmemFree(pointer);
        }
    }

    private static ClassIndex index() throws Exception {
        return NativeAbiTest.index(
                "fixture/CoordinateFixture",
                "fixture/CustomCoordinateFixture",
                "fixture/UnrelatedPositionFixture");
    }

    private static ClassLoader loader(ClassIndex classes) {
        var writers = new WriterAnalyzer(classes).discover();
        var layout = new NormalizedLayouts(List.of(), writers, NativeStoragePlan.compile(writers));
        return NativeAbiTest.loader(
                new InstanceMigrationCompiler()
                        .compile(
                                classes,
                                layout,
                                new NamespaceRemapper(
                                        Map.of(
                                                WriterAnalyzer.WRITER,
                                                "java/util/function/LongConsumer"))));
    }

    private static void coordinates(long pointer, float x, float y, float z) {
        assertEquals(x, MemoryUtil.memGetFloat(pointer));
        assertEquals(y, MemoryUtil.memGetFloat(pointer + 4));
        assertEquals(z, MemoryUtil.memGetFloat(pointer + 8));
    }
}
