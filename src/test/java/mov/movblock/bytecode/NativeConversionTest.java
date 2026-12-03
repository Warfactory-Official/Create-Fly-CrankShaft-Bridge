package mov.movblock.bytecode;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;
import org.lwjgl.system.MemoryUtil;
import org.objectweb.asm.ConstantDynamic;
import org.objectweb.asm.Handle;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.LdcInsnNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.LongConsumer;

class NativeConversionTest {
    private static ClassIndex fixtureIndex() throws Exception {
        ClassIndex index = new ClassIndex();
        for (String name : List.of("fixture/ScalarFixture", "fixture/ScalarSubclass")) {
            try (var stream =
                    NativeConversionTest.class.getResourceAsStream('/' + name + ".class")) {
                index.add(stream.readAllBytes(), "test:" + name);
            }
        }
        return index;
    }

    @Test
    void convertsScalarStateAndSeedAndRequeriesMovedPointers() throws Exception {
        ClassIndex index = fixtureIndex();
        List<WriterPlan> plans = new WriterAnalyzer(index).discover();
        assertEquals(1, plans.size());
        WriterPlan plan = plans.getFirst();
        assertTrue(plan.convertible(), plan.blockers().toString());
        assertEquals(7, plan.fields().size());
        assertEquals(44, plan.extent());

        NamespaceRemapper names =
                new NamespaceRemapper(
                        Map.of(WriterAnalyzer.WRITER, "java/util/function/LongConsumer"));
        Map<String, byte[]> converted = new HashMap<>();
        new ScalarMigrationCompiler()
                .compile(index, plans, names)
                .forEach((name, bytes) -> converted.put(name.replace('/', '.'), bytes));
        ClassLoader loader =
                new ClassLoader(getClass().getClassLoader()) {
                    @Override
                    protected Class<?> loadClass(String name, boolean resolve)
                            throws ClassNotFoundException {
                        synchronized (getClassLoadingLock(name)) {
                            if (!converted.containsKey(name)) {
                                return super.loadClass(name, resolve);
                            }
                            Class<?> loaded = findLoadedClass(name);
                            if (loaded == null) {
                                byte[] bytes = converted.get(name);
                                loaded = defineClass(name, bytes, 0, bytes.length);
                            }
                            if (resolve) {
                                resolveClass(loaded);
                            }
                            return loaded;
                        }
                    }
                };
        Class<?> type = loader.loadClass("fixture.ScalarSubclass");
        Class<?> base = type.getSuperclass();
        assertEquals(LongConsumer.class, base.getMethod("writer").getGenericReturnType());
        for (NativeField storage : plan.fields().values()) {
            assertThrows(
                    NoSuchFieldException.class, () -> base.getDeclaredField(storage.key().name()));
        }
        long first = MemoryUtil.nmemAllocChecked(64);
        long second = MemoryUtil.nmemAllocChecked(64);
        try {
            MemoryUtil.memSet(first, 0x7F, 64);
            LongConsumer seed = (LongConsumer) base.getMethod("writer").invoke(null);
            seed.accept(first);
            assertEquals(0, MemoryUtil.memGetLong(first + 16));
            assertEquals(0, MemoryUtil.memGetByte(first + 43));
            assertEquals((byte) 0x7F, MemoryUtil.memGetByte(first + 44));

            Object instance = type.getConstructor(long.class).newInstance(first);
            assertEquals(7.0f, MemoryUtil.memGetFloat(first));
            assertEquals(2, MemoryUtil.memGetInt(first + 4));
            assertEquals(99L, MemoryUtil.memGetLong(first + 16));
            assertEquals(0.5, MemoryUtil.memGetDouble(first + 24));
            assertEquals(0xFEDC, Short.toUnsignedInt(MemoryUtil.memGetShort(first + 40)));
            assertEquals(0xABCD, Short.toUnsignedInt(MemoryUtil.memGetShort(first + 42)));
            assertEquals(0xABCDFEDC, base.getMethod("packedOverlay").invoke(instance));
            base.getMethod("advance", boolean.class).invoke(instance, true);
            assertEquals(9.0f, MemoryUtil.memGetFloat(first));
            assertEquals(104L, base.getMethod("wide").invoke(instance));

            MemoryUtil.memCopy(first, second, 64);
            base.getMethod("movePointer", long.class).invoke(instance, second);
            type.getMethod("setInheritedSpeed", float.class).invoke(instance, 22.0f);
            assertEquals(22.0f, MemoryUtil.memGetFloat(second));
            assertEquals(9.0f, MemoryUtil.memGetFloat(first));
            base.getMethod("advance", boolean.class).invoke(instance, false);
            assertEquals(19.0f, base.getMethod("speed").invoke(instance));
            assertEquals(2, MemoryUtil.memGetInt(second + 4));
            assertEquals(97L, MemoryUtil.memGetLong(second + 16));
            assertEquals(5, MemoryUtil.memGetByte(second + 8));
            assertEquals(2.0, MemoryUtil.memGetDouble(second + 24));
            assertEquals(20, MemoryUtil.memGetShort(second + 32));
            base.getMethod("invertOverlayHighHalf").invoke(instance);
            assertEquals(0x5432FEDC, base.getMethod("packedOverlay").invoke(instance));
            assertEquals(
                    0xABCDFEDC,
                    (Short.toUnsignedInt(MemoryUtil.memGetShort(first + 42)) << 16)
                            | Short.toUnsignedInt(MemoryUtil.memGetShort(first + 40)));
        } finally {
            MemoryUtil.nmemFree(second);
            MemoryUtil.nmemFree(first);
        }
    }

    @Test
    void rejectsOpaqueWriterCalculationsBeforeMutatingInput() throws Exception {
        ClassIndex index = fixtureIndex();
        ClassNode fixture = index.classes().get("fixture/ScalarFixture");
        MethodNode method =
                fixture.methods.stream()
                        .filter(m -> m.name.equals("opaqueWrite"))
                        .findFirst()
                        .orElseThrow();
        WriterPlan plan = new WriterAnalyzer(index).analyze(fixture.name, method);
        assertFalse(plan.convertible());
        assertTrue(plan.blockers().stream().anyMatch(it -> it.contains("floatToIntBits")));
        assertThrows(
                IllegalArgumentException.class,
                () ->
                        new SeedCompiler(
                                        new ConstructorSeeds(
                                                index, new WriterAnalyzer(index).discover()))
                                .rewrite(fixture, List.of(plan)));
        assertEquals("(JLfixture/ScalarFixture;)V", method.desc);
    }

    @Test
    void rejectsFieldHandlesInsteadOfLeavingDanglingFieldReferences() throws Exception {
        ClassIndex index = fixtureIndex();
        WriterPlan plan = new WriterAnalyzer(index).discover().getFirst();
        ClassNode fixture = new ClassNode();
        index.classes().get("fixture/ScalarFixture").accept(fixture);
        fixture.methods
                .getFirst()
                .instructions
                .insert(
                        new LdcInsnNode(
                                new Handle(Opcodes.H_GETFIELD, fixture.name, "speed", "F", false)));
        assertThrows(
                IllegalArgumentException.class,
                () ->
                        new NativeFieldRewriter(index, plan.fields(), plan.fields())
                                .rewrite(fixture));
    }

    @Test
    void rejectsRemovedFieldAndWriterHandlesInsideDynamicConstants() throws Exception {
        ClassIndex index = fixtureIndex();
        WriterPlan plan = new WriterAnalyzer(index).discover().getFirst();
        Handle bootstrap =
                new Handle(
                        Opcodes.H_INVOKESTATIC,
                        "java/lang/invoke/ConstantBootstraps",
                        "explicitCast",
                        "(Ljava/lang/invoke/MethodHandles$Lookup;Ljava/lang/String;Ljava/lang/Class;Ljava/lang/Object;)Ljava/lang/Object;",
                        false);
        for (Handle handle :
                List.of(
                        new Handle(
                                Opcodes.H_GETFIELD, "fixture/ScalarFixture", "speed", "F", false),
                        new Handle(
                                Opcodes.H_INVOKESTATIC,
                                plan.owner(),
                                plan.name(),
                                plan.descriptor(),
                                false))) {
            ClassNode fixture = new ClassNode();
            index.classes().get("fixture/ScalarFixture").accept(fixture);
            fixture.methods
                    .getFirst()
                    .instructions
                    .insert(
                            new LdcInsnNode(
                                    new ConstantDynamic(
                                            "outer",
                                            "Ljava/lang/Object;",
                                            bootstrap,
                                            new ConstantDynamic(
                                                    "inner",
                                                    "Ljava/lang/Object;",
                                                    bootstrap,
                                                    handle))));
            var failure =
                    assertThrows(
                            IllegalArgumentException.class,
                            () ->
                                    new ScalarMigrationCompiler()
                                            .compile(
                                                    withFixture(index, fixture),
                                                    List.of(plan),
                                                    new NamespaceRemapper(
                                                            Map.of(
                                                                    WriterAnalyzer.WRITER,
                                                                    "java/util/function/LongConsumer"))));
            assertTrue(failure.getMessage().contains("handle"), failure.getMessage());
        }
    }

    private static ClassIndex withFixture(ClassIndex source, ClassNode fixture) {
        ClassIndex result = new ClassIndex();
        source.classes()
                .values()
                .forEach(
                        node ->
                                result.add(
                                        node.name.equals(fixture.name) ? fixture : node,
                                        "fixture"));
        return result;
    }

    @Test
    void rejectsPerTypeLayoutConflictsInsteadOfSelectingTheFirstOffset() throws Exception {
        WriterPlan first = new WriterAnalyzer(fixtureIndex()).discover().getFirst();
        FieldKey speed = new FieldKey("fixture/ScalarFixture", "speed", "F");
        Map<FieldKey, NativeField> changed = new HashMap<>(first.fields());
        changed.put(speed, new NativeField(speed, 40, "Float", 4));
        WriterPlan second =
                new WriterPlan(
                        first.owner(),
                        "otherWriter",
                        first.descriptor(),
                        "fixture/ScalarSubclass",
                        changed,
                        44,
                        List.of());
        var failure =
                assertThrows(
                        IllegalArgumentException.class,
                        () -> NativeStoragePlan.compile(List.of(first, second)));
        assertTrue(failure.getMessage().contains("layout varies by instance type"));
    }

    @Test
    void rejectsIndirectRuntimeWriterInvocations() throws Exception {
        ClassIndex index = fixtureIndex();
        ClassNode fixture = new ClassNode();
        index.classes().get("fixture/ScalarFixture").accept(fixture);
        fixture.methods
                .getFirst()
                .instructions
                .insert(
                        new MethodInsnNode(
                                Opcodes.INVOKEINTERFACE,
                                WriterAnalyzer.WRITER,
                                "write",
                                "(JLjava/lang/Object;)V",
                                true));
        var failure =
                assertThrows(
                        IllegalArgumentException.class,
                        () ->
                                new SeedCompiler(
                                                new ConstructorSeeds(
                                                        index,
                                                        new WriterAnalyzer(index).discover()))
                                        .rewrite(fixture, new WriterAnalyzer(index).discover()));
        assertTrue(failure.getMessage().contains("Runtime writer invocation remains"));
    }
}
