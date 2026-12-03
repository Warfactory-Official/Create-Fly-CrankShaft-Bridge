package mov.movblock.bytecode;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.Handle;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.Type;
import org.objectweb.asm.tree.AnnotationNode;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.FieldInsnNode;
import org.objectweb.asm.tree.FieldNode;
import org.objectweb.asm.tree.FrameNode;
import org.objectweb.asm.tree.InnerClassNode;
import org.objectweb.asm.tree.InsnNode;
import org.objectweb.asm.tree.InvokeDynamicInsnNode;
import org.objectweb.asm.tree.LdcInsnNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;
import org.objectweb.asm.tree.TypeInsnNode;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

class NamespaceRemapperTest {
    private final String oldType = NamespaceRemapper.EMBEDDED + "api/visual/Visual";
    private final String newType = NamespaceRemapper.NATIVE + "api/visual/Visual";
    private final NamespaceRemapper remapper = new NamespaceRemapper(Map.of(oldType, newType));

    @Test
    void preservesHostDepthComparisonsAcrossConstantsAndFieldHandles() {
        String sourceType = NamespaceRemapper.EMBEDDED + "api/material/DepthTest";
        String targetType = NamespaceRemapper.NATIVE + "api/material/DepthTest";
        NamespaceRemapper depth = new NamespaceRemapper(Map.of(sourceType, targetType));
        Map<String, String> constants =
                Map.of(
                        "LESS",
                        "GREATER",
                        "LEQUAL",
                        "GEQUAL",
                        "GREATER",
                        "LESS",
                        "GEQUAL",
                        "LEQUAL",
                        "EQUAL",
                        "EQUAL",
                        "NOTEQUAL",
                        "NOTEQUAL",
                        "OFF",
                        "OFF",
                        "NEVER",
                        "NEVER",
                        "ALWAYS",
                        "ALWAYS");
        ClassNode source = new ClassNode(Opcodes.ASM9);
        source.name = "addon/Material";
        source.superName = "java/lang/Object";
        MethodNode method =
                new MethodNode(Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC, "depth", "()V", null, null);
        constants.forEach(
                (oldName, newName) -> {
                    method.instructions.add(
                            new FieldInsnNode(
                                    Opcodes.GETSTATIC,
                                    sourceType,
                                    oldName,
                                    'L' + sourceType + ';'));
                    method.instructions.add(
                            new LdcInsnNode(
                                    new Handle(
                                            Opcodes.H_GETSTATIC,
                                            sourceType,
                                            oldName,
                                            'L' + sourceType + ';',
                                            false)));
                });
        source.methods.add(method);
        var rewritten = depth.remap(source).methods.getFirst().instructions.iterator();
        constants.forEach(
                (oldName, newName) -> {
                    var field = (FieldInsnNode) rewritten.next();
                    assertEquals(targetType, field.owner);
                    assertEquals(newName, field.name);
                    var handle = (Handle) ((LdcInsnNode) rewritten.next()).cst;
                    assertEquals(targetType, handle.getOwner());
                    assertEquals(newName, handle.getName());
                    assertEquals(
                            oldName,
                            remapper.mapFieldName(sourceType, oldName, 'L' + sourceType + ';'));
                    assertEquals(
                            oldName,
                            depth.mapFieldName("addon/DepthTest", oldName, "Laddon/DepthTest;"));
                });
    }

    @Test
    void rewritesTypeIdentityAcrossSignaturesAnnotationsFramesAndLambdaHandles() {
        ClassNode source = new ClassNode(Opcodes.ASM9);
        source.version = Opcodes.V25;
        source.name = "addon/Consumer";
        source.superName = "java/lang/Object";
        source.interfaces.add(oldType);
        source.fields.add(
                new FieldNode(Opcodes.ACC_PUBLIC, "visual", 'L' + oldType + ';', null, null));
        AnnotationNode mixin = new AnnotationNode("Lorg/spongepowered/asm/mixin/Mixin;");
        mixin.values =
                new ArrayList<>(
                        List.of("targets", new ArrayList<>(List.of(oldType.replace('/', '.')))));
        source.invisibleAnnotations = new ArrayList<>(List.of(mixin));
        MethodNode method =
                new MethodNode(
                        Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC,
                        "create",
                        "()L" + oldType + ";",
                        "()L" + oldType + ";",
                        null);
        method.instructions.add(new LdcInsnNode(Type.getObjectType(oldType)));
        method.instructions.add(new TypeInsnNode(Opcodes.CHECKCAST, oldType));
        method.instructions.add(
                new FrameNode(
                        Opcodes.F_FULL, 1, new Object[] {oldType}, 1, new Object[] {oldType}));
        method.instructions.add(
                new InvokeDynamicInsnNode(
                        "get",
                        "()Ljava/util/function/Supplier;",
                        new Handle(
                                Opcodes.H_INVOKESTATIC,
                                "java/lang/invoke/LambdaMetafactory",
                                "metafactory",
                                "()V",
                                false),
                        Type.getMethodType("()Ljava/lang/Object;"),
                        new Handle(
                                Opcodes.H_INVOKESTATIC,
                                "addon/Factory",
                                "create",
                                "()L" + oldType + ";",
                                false),
                        Type.getMethodType("()L" + oldType + ";")));
        method.instructions.add(new LdcInsnNode("L" + oldType + ";delete()V"));
        method.instructions.add(new InsnNode(Opcodes.ARETURN));
        source.methods.add(method);
        ClassNode result = remapper.remap(source);
        assertEquals(List.of(newType), result.interfaces);
        assertEquals('L' + newType + ';', result.fields.getFirst().desc);
        assertEquals(
                newType.replace('/', '.'),
                ((List<?>) result.invisibleAnnotations.getFirst().values.get(1)).getFirst());
        MethodNode converted = result.methods.getFirst();
        assertEquals("()L" + newType + ";", converted.desc);
        assertEquals(converted.desc, converted.signature);
        assertEquals(
                Type.getObjectType(newType), ((LdcInsnNode) converted.instructions.get(0)).cst);
        assertEquals(newType, ((TypeInsnNode) converted.instructions.get(1)).desc);
        assertEquals(newType, ((FrameNode) converted.instructions.get(2)).local.getFirst());
        InvokeDynamicInsnNode lambda = (InvokeDynamicInsnNode) converted.instructions.get(3);
        assertEquals("()L" + newType + ";", ((Handle) lambda.bsmArgs[1]).getDesc());
        assertEquals(
                "L" + newType + ";delete()V", ((LdcInsnNode) converted.instructions.get(4)).cst);
        assertEquals(List.of(oldType), source.interfaces);
    }

    @Test
    void rewritesNestedMixinFieldSelectorsContainingLettersLInMemberNames() {
        String selector = "Laddon/AllPartialModels;FLYWHEEL:L" + oldType + ';';
        ClassNode source = new ClassNode(Opcodes.ASM9);
        source.name = "addon/MixinFlywheelRenderer";
        source.superName = "java/lang/Object";
        MethodNode method = new MethodNode(Opcodes.ACC_PRIVATE, "wrap", "()V", null, null);
        AnnotationNode at = new AnnotationNode("Lorg/spongepowered/asm/mixin/injection/At;");
        at.values = new ArrayList<>(List.of("value", "FIELD", "target", selector));
        AnnotationNode injection =
                new AnnotationNode(
                        "Lcom/llamalad7/mixinextras/injector/wrapoperation/WrapOperation;");
        injection.values =
                new ArrayList<>(
                        List.of(
                                "method",
                                new ArrayList<>(List.of("extractRenderState")),
                                "at",
                                new ArrayList<>(List.of(at))));
        method.visibleAnnotations = new ArrayList<>(List.of(injection));
        source.methods.add(method);
        var rewritten = remapper.remap(source).methods.getFirst().visibleAnnotations.getFirst();
        var rewrittenAt = (AnnotationNode) ((List<?>) rewritten.values.get(3)).getFirst();
        assertEquals(
                "Laddon/AllPartialModels;FLYWHEEL:L" + newType + ';', rewrittenAt.values.get(3));
        assertEquals(
                "Laddon/AllPartialModels;getMODEL()[L" + newType + ';',
                remapper.mapText("Laddon/AllPartialModels;getMODEL()[L" + oldType + ';'));
    }

    @Test
    void preservesUnknownTypesAndUnrelatedResourceStrings() {
        assertEquals("assets/flywheel/shaders", remapper.mapText("assets/flywheel/shaders"));
        assertEquals(
                NamespaceRemapper.EMBEDDED + "lib/model/CreateSpecific",
                remapper.map(NamespaceRemapper.EMBEDDED + "lib/model/CreateSpecific"));
    }

    @Test
    void relocationKeepsApiIdentityAndDoesNotEmitNativeClassDefinitions() {
        ClassIndex source = new ClassIndex();
        ClassIndex target = new ClassIndex();
        add(source, oldType);
        add(target, newType);
        add(source, WriterAnalyzer.WRITER);
        String resources = NamespaceRemapper.EMBEDDED + "lib/util/ResourceUtil";
        add(source, resources);
        add(target, NamespaceRemapper.NATIVE + "lib/util/ResourceUtil");
        String helper = NamespaceRemapper.EMBEDDED + "lib/model/baked/PartialModel";
        add(source, helper);
        var migration = NamespaceRemapper.forMigration(source, target, false, false);
        assertEquals(newType, migration.map(oldType));
        assertEquals(
                NamespaceRemapper.ADAPTERS + "lib/model/baked/PartialModel", migration.map(helper));
        assertEquals("java/util/function/LongConsumer", migration.map(WriterAnalyzer.WRITER));
        assertTrue(migration.externalDefinition(oldType));
        assertTrue(migration.externalDefinition(WriterAnalyzer.WRITER));
        assertTrue(migration.externalDefinition(resources));
        assertEquals(NamespaceRemapper.NATIVE + "lib/util/ResourceUtil", migration.map(resources));
        assertFalse(migration.externalDefinition(helper));
        assertEquals(
                "seed",
                migration.mapMethodName(
                        NamespaceRemapper.EMBEDDED + "api/instance/InstanceType",
                        "writer",
                        "()L" + WriterAnalyzer.WRITER + ';'));
    }

    @Test
    void resolvesApiMemberTypesMovedIntoInheritedInterfaces() {
        String sourceOwner = NamespaceRemapper.EMBEDDED + "api/visual/ShaderLightVisual";
        String sourceCollector = sourceOwner + "$SectionCollector";
        String targetOwner = NamespaceRemapper.NATIVE + "api/visual/ShaderLightVisual";
        String targetParent = NamespaceRemapper.NATIVE + "api/visual/SectionTrackedVisual";
        String targetCollector = targetParent + "$SectionCollector";
        var source = new ClassIndex();
        add(source, sourceOwner);
        add(source, sourceCollector);
        var target = new ClassIndex();
        add(target, targetParent);
        add(target, targetCollector);
        var visual = new ClassNode();
        visual.name = targetOwner;
        visual.superName = "java/lang/Object";
        visual.interfaces.add(targetParent);
        target.add(visual, "test");
        var migration = NamespaceRemapper.forMigration(source, target, false, false);
        var consumer = new ClassNode();
        consumer.name = "addon/SectionConsumer";
        consumer.superName = "java/lang/Object";
        consumer.innerClasses.add(
                new InnerClassNode(
                        sourceCollector, sourceOwner, "SectionCollector", Opcodes.ACC_PUBLIC));
        var collect =
                new MethodNode(
                        Opcodes.ACC_PUBLIC,
                        "collect",
                        "(L" + sourceCollector + ";)V",
                        "(L" + sourceOwner + ".SectionCollector;)V",
                        null);
        collect.instructions.add(
                new MethodInsnNode(
                        Opcodes.INVOKEINTERFACE,
                        sourceCollector,
                        "sections",
                        "(Lit/unimi/dsi/fastutil/longs/LongSet;)V",
                        true));
        consumer.methods.add(collect);
        var result = migration.remap(consumer);
        var rewritten = result.methods.getFirst();
        assertEquals("(L" + targetCollector + ";)V", rewritten.desc);
        assertEquals(rewritten.desc, rewritten.signature);
        assertEquals(targetCollector, ((MethodInsnNode) rewritten.instructions.getFirst()).owner);
        assertEquals(targetCollector, result.innerClasses.getFirst().name);
        assertEquals(targetParent, result.innerClasses.getFirst().outerName);

        add(target, targetOwner + "$SectionCollector");
        migration = NamespaceRemapper.forMigration(source, target, false, false);
        rewritten = migration.remap(consumer).methods.getFirst();
        assertEquals("(L" + targetOwner + "$SectionCollector;)V", rewritten.desc);
        assertEquals(rewritten.desc, rewritten.signature);
        assertEquals(
                targetOwner + "$SectionCollector",
                ((MethodInsnNode) rewritten.instructions.getFirst()).owner);
    }

    @Test
    void linkageIncludesInheritedJdkMethods() {
        ClassIndex classes = new ClassIndex();
        ClassNode executor = new ClassNode();
        executor.version = Opcodes.V25;
        executor.access = Opcodes.ACC_PUBLIC | Opcodes.ACC_INTERFACE | Opcodes.ACC_ABSTRACT;
        executor.name = "sample/Executor";
        executor.superName = "java/lang/Object";
        executor.interfaces.add("java/util/concurrent/Executor");
        var bytes = new ClassWriter(0);
        executor.accept(bytes);
        classes.add(bytes.toByteArray(), "test");
        assertTrue(classes.findMethod(executor.name, "execute", "(Ljava/lang/Runnable;)V") != null);
        assertTrue(classes.findMethod(executor.name, "getClass", "()Ljava/lang/Class;") != null);
        assertFalse(classes.findMethod(executor.name, "missing", "()V") != null);
    }

    private static void add(ClassIndex index, String name) {
        ClassNode node = new ClassNode();
        node.version = Opcodes.V25;
        node.name = name;
        node.superName = "java/lang/Object";
        var writer = new ClassWriter(0);
        node.accept(writer);
        index.add(writer.toByteArray(), "test");
    }
}
