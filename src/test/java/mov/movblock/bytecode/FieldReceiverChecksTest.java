package mov.movblock.bytecode;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.engine_room.flywheel.api.instance.InstanceHandle;
import fixture.NativeHandle;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.lwjgl.system.MemoryUtil;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.Type;
import org.objectweb.asm.tree.AnnotationNode;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.InsnNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;
import org.objectweb.asm.tree.VarInsnNode;

import java.lang.reflect.InvocationTargetException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.LongConsumer;

class FieldReceiverChecksTest {
    private static final String STORED = "fixture/StoredBorrowFixture";
    private static final String READER = "fixture/BorrowedHelpers$NativeObserver";

    @Test
    void checksFinalReceiverOnceAndLeavesRepeatedUpdatesIdenticalToTheirOriginalInstructions()
            throws Exception {
        ClassIndex classes = index();
        var original = method(classes.classes().get(STORED), "update");
        Map<String, byte[]> output = compile(classes);
        ClassNode stored = read(output.get(STORED));
        assertEquals(
                Arrays.stream(original.instructions.toArray())
                        .map(instruction -> instruction.getOpcode())
                        .toList(),
                Arrays.stream(method(stored, "update").instructions.toArray())
                        .map(instruction -> instruction.getOpcode())
                        .toList());
        assertEquals(original.maxLocals, method(stored, "update").maxLocals);
        assertEquals(1, checks(method(stored, "<init>"), "requireStoredReceiver"));
        assertEquals(0, checks(method(stored, "update"), "requireReceiver"));
        String unknown = "fixture/BorrowedHelpers$MutatingNativeObserver";
        try (var stream = getClass().getResourceAsStream('/' + unknown + ".class")) {
            output.put(unknown, stream.readAllBytes());
        }
        ClassLoader loader = NativeAbiTest.loader(output);
        Class<?> instanceType = loader.loadClass("fixture.CompositeFixture");
        Class<?> readerType = loader.loadClass(READER.replace('/', '.'));
        Class<?> storedType = loader.loadClass(STORED.replace('/', '.'));
        long pointer = MemoryUtil.nmemAllocChecked(128);
        try {
            NativeHandle handle = new NativeHandle(0);
            Object instance = instanceType.getConstructor(InstanceHandle.class).newInstance(handle);
            handle.move(pointer);
            ((LongConsumer) instanceType.getMethod("writer").invoke(null)).accept(pointer);
            Object reader = readerType.getConstructor(InstanceHandle.class).newInstance(handle);
            var constructor = storedType.getConstructor(readerType, instanceType);
            Object receiver = constructor.newInstance(reader, instance);
            int before = handle.pointerQueries();
            for (int i = 0; i < 100; i++)
                assertEquals(1f, storedType.getMethod("update").invoke(receiver));
            assertEquals(before, handle.pointerQueries());
            Object unsafe =
                    loader.loadClass(unknown.replace('/', '.'))
                            .getConstructor(InstanceHandle.class)
                            .newInstance(handle);
            var failure =
                    assertThrows(
                            InvocationTargetException.class,
                            () -> constructor.newInstance(unsafe, instance));
            assertInstanceOf(IllegalStateException.class, failure.getCause());
            Object nullable = constructor.newInstance(null, instance);
            var nullFailure =
                    assertThrows(
                            InvocationTargetException.class,
                            () -> storedType.getMethod("update").invoke(nullable));
            assertInstanceOf(NullPointerException.class, nullFailure.getCause());
            assertEquals(1f, MemoryUtil.memGetFloat(pointer));
        } finally {
            MemoryUtil.nmemFree(pointer);
        }
    }

    @Test
    void keepsCallChecksForMutableFieldsAndMixinTargets() throws Exception {
        for (boolean mixin : List.of(false, true)) {
            ClassIndex classes = index();
            if (mixin) {
                ClassNode node = new ClassNode();
                node.name = "fixture/StoredMixin";
                node.version = Opcodes.V25;
                node.access = Opcodes.ACC_PUBLIC;
                node.superName = "java/lang/Object";
                AnnotationNode annotation =
                        new AnnotationNode("Lorg/spongepowered/asm/mixin/Mixin;");
                annotation.values =
                        new ArrayList<>(List.of("value", List.of(Type.getObjectType(STORED))));
                node.invisibleAnnotations = List.of(annotation);
                classes.add(node, "mixin");
            } else
                classes.classes().get(STORED).fields.stream()
                                .filter(field -> field.name.equals("reader"))
                                .findFirst()
                                .orElseThrow()
                                .access &=
                        ~Opcodes.ACC_FINAL;
            ClassNode stored = read(compile(classes).get(STORED));
            assertEquals(0, checks(method(stored, "<init>"), "requireStoredReceiver"));
            assertEquals(1, checks(method(stored, "update"), "requireReceiver"));
        }
    }

    @Test
    void allowsConstructorOperationMixinsButKeepsChecksForUpdateInjections() throws Exception {
        for (boolean constructorOnly : List.of(true, false)) {
            ClassIndex classes = index();
            ClassNode mixin = new ClassNode();
            mixin.name = "fixture/ConstructorMixin";
            mixin.version = Opcodes.V25;
            mixin.access = Opcodes.ACC_PUBLIC;
            mixin.superName = "java/lang/Object";
            AnnotationNode target = new AnnotationNode("Lorg/spongepowered/asm/mixin/Mixin;");
            target.values = new ArrayList<>(List.of("targets", List.of(STORED.replace('/', '.'))));
            mixin.invisibleAnnotations = List.of(target);
            AnnotationNode at = new AnnotationNode("Lorg/spongepowered/asm/mixin/injection/At;");
            at.values =
                    new ArrayList<>(
                            List.of(
                                    "value",
                                    "INVOKE",
                                    "target",
                                    "L" + STORED + ";keep(L" + READER + ";)L" + READER + ';'));
            AnnotationNode wrap =
                    new AnnotationNode(
                            "Lcom/llamalad7/mixinextras/injector/wrapoperation/WrapOperation;");
            wrap.values =
                    new ArrayList<>(
                            List.of(
                                    "method",
                                    List.of(constructorOnly ? "<init>" : "update"),
                                    "at",
                                    List.of(at)));
            MethodNode handler =
                    new MethodNode(
                            Opcodes.ACC_PRIVATE,
                            "wrap",
                            "(L" + READER + ";)L" + READER + ';',
                            null,
                            null);
            handler.visibleAnnotations = List.of(wrap);
            handler.instructions.add(new VarInsnNode(Opcodes.ALOAD, 1));
            handler.instructions.add(new InsnNode(Opcodes.ARETURN));
            handler.maxLocals = 2;
            handler.maxStack = 1;
            mixin.methods.add(handler);
            classes.add(mixin, "mixin");
            ClassNode stored = read(compile(classes).get(STORED));
            assertEquals(
                    constructorOnly ? 1 : 0,
                    checks(method(stored, "<init>"), "requireStoredReceiver"));
            assertEquals(
                    constructorOnly ? 0 : 1, checks(method(stored, "update"), "requireReceiver"));
        }
    }

    @Test
    @EnabledIfSystemProperty(named = "bridge.createJar", matches = ".+")
    void removesPerFrameChecksFromTheOriginalFoldingDoor() throws Exception {
        ClassIndex original = new ClassIndex();
        original.read(Path.of(System.getProperty("bridge.createJar")));
        ClassIndex classes = new MigrationPreparation().prepare(original);
        var writers = new WriterAnalyzer(classes).discover();
        var layouts =
                NormalizedLayouts.compile(classes, new LayoutAnalyzer().discover(classes, writers));
        String door =
                "com/zurrtum/create/client/content/decoration/slidingDoor/SlidingDoorVisual$FoldingVisual";
        ClassNode rewritten =
                new ObjectMutationRewriter(classes, layouts.storage().fields())
                        .rewrite(classes.classes().get(door));
        assertEquals(1, checks(method(rewritten, "<init>"), "requireStoredReceiver"));
        assertEquals(0, checks(method(rewritten, "transformModels"), "requireReceiver"));
        assertTrue(
                Arrays.stream(method(rewritten, "transformModels").instructions.toArray())
                        .noneMatch(
                                instruction ->
                                        instruction instanceof MethodInsnNode call
                                                && call.name.equals("getClass")));
    }

    private static ClassIndex index() throws Exception {
        return NativeAbiTest.index(
                STORED, "fixture/CompositeFixture", "fixture/BorrowedHelpers", READER);
    }

    private static Map<String, byte[]> compile(ClassIndex classes) {
        var writers = new WriterAnalyzer(classes).discover();
        var layouts = new NormalizedLayouts(List.of(), writers, NativeStoragePlan.compile(writers));
        return new HashMap<>(
                new InstanceMigrationCompiler()
                        .compile(
                                classes,
                                layouts,
                                new NamespaceRemapper(
                                        Map.of(
                                                WriterAnalyzer.WRITER,
                                                "java/util/function/LongConsumer"))));
    }

    private static MethodNode method(ClassNode node, String name) {
        return node.methods.stream()
                .filter(method -> method.name.equals(name))
                .findFirst()
                .orElseThrow();
    }

    private static long checks(MethodNode method, String name) {
        return Arrays.stream(method.instructions.toArray())
                .filter(
                        instruction ->
                                instruction instanceof MethodInsnNode call
                                        && call.owner.equals(
                                                "mov/movblock/runtime/BorrowedArguments")
                                        && call.name.equals(name))
                .count();
    }

    private static ClassNode read(byte[] bytes) {
        ClassNode node = new ClassNode();
        new ClassReader(bytes).accept(node, 0);
        return node;
    }
}
