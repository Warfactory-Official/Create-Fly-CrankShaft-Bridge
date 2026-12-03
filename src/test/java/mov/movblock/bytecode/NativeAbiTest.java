package mov.movblock.bytecode;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.engine_room.flywheel.api.instance.InstanceHandle;
import dev.engine_room.flywheel.lib.instance.AbstractInstance;
import fixture.NativeHandle;
import org.joml.Matrix4f;
import org.joml.Matrix4fc;
import org.joml.Quaternionf;
import org.junit.jupiter.api.Test;
import org.lwjgl.system.MemoryUtil;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.Type;
import org.objectweb.asm.tree.AbstractInsnNode;
import org.objectweb.asm.tree.AnnotationNode;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.FieldInsnNode;
import org.objectweb.asm.tree.InsnNode;
import org.objectweb.asm.tree.MethodNode;
import org.objectweb.asm.tree.VarInsnNode;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.LongConsumer;

class NativeAbiTest {
    static ClassIndex index(String... fixtures) throws Exception {
        ClassIndex index = new ClassIndex();
        for (String name : fixtures) {
            try (var stream = NativeAbiTest.class.getResourceAsStream('/' + name + ".class")) {
                index.add(stream.readAllBytes(), name);
            }
        }
        String base = NamespaceRemapper.NATIVE + "lib/instance/AbstractInstance";
        try (var stream = NativeAbiTest.class.getResourceAsStream('/' + base + ".class")) {
            index.add(stream.readAllBytes(), "published:" + base);
        }
        return index;
    }

    static ClassLoader loader(Map<String, byte[]> compiled) {
        return new ClassLoader(NativeAbiTest.class.getClassLoader()) {
            @Override
            protected Class<?> loadClass(String name, boolean resolve)
                    throws ClassNotFoundException {
                if (!name.startsWith("fixture.")) {
                    return super.loadClass(name, resolve);
                }
                byte[] bytes = compiled.get(name.replace('.', '/'));
                if (bytes == null) {
                    return super.loadClass(name, resolve);
                }
                synchronized (getClassLoadingLock(name)) {
                    Class<?> type = findLoadedClass(name);
                    if (type == null) {
                        type = defineClass(name, bytes, 0, bytes.length);
                    }
                    if (resolve) {
                        resolveClass(type);
                    }
                    return type;
                }
            }
        };
    }

    @Test
    void externalConsumersUseThePublishedPublicHandleApi() throws Exception {
        ClassIndex index = index("fixture/PublishedInstanceFixture", "fixture/PublishedConsumer");
        var plans = new WriterAnalyzer(index).discover();
        var names =
                new NamespaceRemapper(
                        Map.of(WriterAnalyzer.WRITER, "java/util/function/LongConsumer"));
        ClassLoader loader = loader(new ScalarMigrationCompiler().compile(index, plans, names));
        Class<?> instanceType = loader.loadClass("fixture.PublishedInstanceFixture");
        assertSame(AbstractInstance.class, instanceType.getSuperclass());
        Class<?> consumer = loader.loadClass("fixture.PublishedConsumer");
        long first = MemoryUtil.nmemAllocChecked(16);
        long second = MemoryUtil.nmemAllocChecked(16);
        try {
            NativeHandle handle = new NativeHandle(0);
            Object instance = instanceType.getConstructor(InstanceHandle.class).newInstance(handle);
            handle.move(first);
            ((LongConsumer) instanceType.getMethod("writer").invoke(null)).accept(first);
            assertEquals(2.0f, consumer.getMethod("read", instanceType).invoke(null, instance));
            handle.move(second);
            consumer.getMethod("set", instanceType, float.class).invoke(null, instance, 7.0f);
            assertEquals(7.0f, MemoryUtil.memGetFloat(second));
            assertEquals(2.0f, MemoryUtil.memGetFloat(first));
        } finally {
            MemoryUtil.nmemFree(second);
            MemoryUtil.nmemFree(first);
        }
    }

    @Test
    void matricesAndQuaternionsWriteAtMutationsAndFollowTheCurrentHandle() throws Exception {
        ClassIndex index = index("fixture/CompositeFixture");
        List<WriterPlan> plans = new WriterAnalyzer(index).discover();
        assertTrue(plans.getFirst().convertible(), plans.getFirst().blockers().toString());
        var layout = new NormalizedLayouts(List.of(), plans, NativeStoragePlan.compile(plans));
        var names =
                new NamespaceRemapper(
                        Map.of(WriterAnalyzer.WRITER, "java/util/function/LongConsumer"));
        Class<?> type =
                loader(BatchMigrationCompiler.compile(index, layout, names))
                        .loadClass("fixture.CompositeFixture");
        long first = MemoryUtil.nmemAllocChecked(128);
        long second = MemoryUtil.nmemAllocChecked(128);
        try {
            LongConsumer seed = (LongConsumer) type.getMethod("writer").invoke(null);
            NativeHandle handle = new NativeHandle(0);
            Object instance = type.getConstructor(InstanceHandle.class).newInstance(handle);
            handle.move(first);
            seed.accept(first);
            assertMatrix(first, new Matrix4f());
            assertEquals(1.0f, MemoryUtil.memGetFloat(first + 76));
            assertEquals(0.25f, MemoryUtil.memGetFloat(first + 80));
            type.getMethod("change", float.class).invoke(instance, 4.0f);
            Matrix4f expected = new Matrix4f().translate(4, 2, 3).rotateZ(0.3f);
            assertMatrix(first, expected);
            Quaternionf rotation = new Quaternionf().rotationX(0.5f).normalize();
            assertEquals(rotation.x, MemoryUtil.memGetFloat(first + 64));
            assertEquals(rotation.w, MemoryUtil.memGetFloat(first + 76));
            assertEquals(4.25f, MemoryUtil.memGetFloat(first + 80));
            assertEquals(expected, type.getMethod("copy").invoke(instance));
            type.getMethod("setQuaternionComponents").invoke(instance);
            assertEquals(0.75f, MemoryUtil.memGetFloat(first + 64));
            assertEquals(0.25f, MemoryUtil.memGetFloat(first + 76));
            MemoryUtil.memCopy(first, second, 128);
            handle.move(second);
            type.getMethod("branch", boolean.class).invoke(instance, true);
            assertMatrix(second, new Matrix4f(expected).scale(2, 3, 4));
            assertMatrix(first, expected);
            type.getMethod("branch", boolean.class).invoke(instance, false);
            assertMatrix(second, new Matrix4f());
            Matrix4f borrowed = (Matrix4f) type.getField("pose").get(instance);
            borrowed.translate(5, 6, 7);
            assertMatrix(second, new Matrix4f());
            type.getMethod("setTransform", Matrix4fc.class).invoke(instance, borrowed);
            assertMatrix(second, new Matrix4f().translate(5, 6, 7));
            Matrix4f orientation = new Matrix4f().rotateXYZ(.2f, .4f, .6f).scale(2, 3, 4);
            type.getMethod("orientationFrom", Matrix4fc.class).invoke(instance, orientation);
            Quaternionf quaternion = new Quaternionf().setFromUnnormalized(orientation);
            assertEquals(quaternion.x, MemoryUtil.memGetFloat(second + 64));
            assertEquals(quaternion.y, MemoryUtil.memGetFloat(second + 68));
            assertEquals(quaternion.z, MemoryUtil.memGetFloat(second + 72));
            assertEquals(quaternion.w, MemoryUtil.memGetFloat(second + 76));
            assertEquals(.75f, MemoryUtil.memGetFloat(first + 64));
        } finally {
            MemoryUtil.nmemFree(second);
            MemoryUtil.nmemFree(first);
        }
    }

    @Test
    void rejectsConstructorDefaultsThatDependOnFactoryArguments() throws Exception {
        ClassIndex index = index("fixture/PublishedInstanceFixture");
        ClassNode node = index.classes().get("fixture/PublishedInstanceFixture");
        MethodNode constructor =
                node.methods.stream()
                        .filter(method -> method.name.equals("<init>"))
                        .findFirst()
                        .orElseThrow();
        constructor.desc = "(Ldev/engine_room/flywheel/api/instance/InstanceHandle;F)V";
        constructor.maxLocals = 3;
        for (AbstractInsnNode instruction : constructor.instructions.toArray()) {
            if (instruction.getOpcode() == Opcodes.FCONST_2) {
                constructor.instructions.set(instruction, new VarInsnNode(Opcodes.FLOAD, 2));
            }
        }
        var plans = new WriterAnalyzer(index).discover();
        var failure =
                assertThrows(
                        IllegalArgumentException.class, () -> new ConstructorSeeds(index, plans));
        assertTrue(failure.getMessage().contains("non-constant default"));
    }

    @Test
    void rejectsReturningOwnedMatrixAliases() throws Exception {
        ClassIndex index = index("fixture/CompositeFixture");
        var plans = new WriterAnalyzer(index).discover();
        ClassNode source = new ClassNode();
        index.classes().get("fixture/CompositeFixture").accept(source);
        MethodNode escape =
                new MethodNode(Opcodes.ACC_PUBLIC, "escape", "()Lorg/joml/Matrix4f;", null, null);
        escape.instructions.add(new VarInsnNode(Opcodes.ALOAD, 0));
        escape.instructions.add(
                new FieldInsnNode(Opcodes.GETFIELD, source.name, "pose", "Lorg/joml/Matrix4f;"));
        escape.instructions.add(new InsnNode(Opcodes.ARETURN));
        escape.maxStack = 1;
        escape.maxLocals = 1;
        source.methods.add(escape);
        var failure =
                assertThrows(
                        IllegalArgumentException.class,
                        () ->
                                new ObjectMutationRewriter(
                                                index, plans.getFirst().fields(), Set.of())
                                        .rewrite(source));
        assertTrue(failure.getMessage().contains("alias escapes"), failure.getMessage());
    }

    private static void assertMatrix(long pointer, Matrix4f expected) {
        float[] values = expected.get(new float[16]);
        for (int i = 0; i < values.length; i++) {
            assertEquals(
                    values[i], MemoryUtil.memGetFloat(pointer + i * 4L), "matrix component " + i);
        }
    }

    @Test
    void rejectsMixinsThatWouldGenerateUnconvertedNativeFieldAccess() throws Exception {
        ClassIndex index = index("fixture/CompositeFixture");
        var plan = new WriterAnalyzer(index).discover().getFirst();
        ClassNode mixin = new ClassNode();
        mixin.name = "addon/PoseAccessor";
        var target = new AnnotationNode("Lorg/spongepowered/asm/mixin/Mixin;");
        target.values =
                new ArrayList<>(
                        List.of("value", List.of(Type.getObjectType("fixture/CompositeFixture"))));
        mixin.invisibleAnnotations = List.of(target);
        MethodNode getter =
                new MethodNode(
                        Opcodes.ACC_PUBLIC | Opcodes.ACC_ABSTRACT,
                        "getPose",
                        "()Lorg/joml/Matrix4f;",
                        null,
                        null);
        getter.invisibleAnnotations =
                List.of(new AnnotationNode("Lorg/spongepowered/asm/mixin/gen/Accessor;"));
        mixin.methods.add(getter);
        var failure =
                assertThrows(
                        IllegalArgumentException.class,
                        () -> new MixinFieldGuard().verify(mixin, index, plan.fields()));
        assertTrue(failure.getMessage().contains("shadow/accessor needs native conversion"));
    }
}
