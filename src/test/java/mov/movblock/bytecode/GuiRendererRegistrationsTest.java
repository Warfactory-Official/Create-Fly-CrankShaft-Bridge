package mov.movblock.bytecode;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.Handle;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.Type;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.MethodNode;
import org.objectweb.asm.tree.TypeInsnNode;

import java.util.ArrayList;
import java.util.List;
import java.util.zip.ZipFile;

@EnabledIfSystemProperty(named = "bridge.createJar", matches = ".+")
class GuiRendererRegistrationsTest {
    private static final String MIXIN = "com/zurrtum/create/client/mixin/GuiRendererMixin";
    private static final String BASIN =
            "com/zurrtum/create/client/foundation/gui/render/BasinBlazeBurnerRenderer";
    private static final String SAND =
            "com/zurrtum/create/client/foundation/gui/render/SandPaperRenderer";
    private static final String PRESS =
            "dev/chaevsfe/createreiviewer/client/render/PressDepotRenderer";
    private static final String REGISTRY =
            "net/fabricmc/fabric/api/client/rendering/v1/PictureInPictureRendererRegistry";
    private static final String CONTEXT = "L" + REGISTRY + "$Context;";
    private static final String FACTORY = "L" + REGISTRY + "$Factory;";
    private static final String BODY =
            "(" + CONTEXT + ")Lnet/minecraft/client/gui/render/pip/PictureInPictureRenderer;";

    @ParameterizedTest
    @ValueSource(strings = {"", "()V", "(" + CONTEXT + ")V"})
    void removesOnlyProvenDuplicatesAndPreservesOtherRegistrations(String extraConstructor)
            throws Exception {
        ClassIndex classes = create();
        ClassNode viewer = viewer(classes, true, "()V", extraConstructor);
        ClassNode original = classes.classes().get(MIXIN);
        List<String> originalAllocations = allocations(original);

        ClassNode rewritten = new GuiRendererRegistrations().rewrite(original, classes);

        assertEquals(
                originalAllocations.stream()
                        .filter(name -> !name.equals(BASIN) && !name.equals(SAND))
                        .toList(),
                allocations(rewritten));
        assertEquals(originalAllocations, allocations(original));
        assertEquals(
                extraConstructor.isEmpty() ? List.of(BASIN, SAND) : List.of(BASIN, SAND, PRESS),
                allocations(viewer));
    }

    @Test
    void refusesToRemoveRegistrationsWithoutBothReplacements() throws Exception {
        ClassIndex classes = create();
        viewer(classes, false, "()V", "()V");
        var failure =
                assertThrows(
                        IllegalArgumentException.class,
                        () ->
                                new GuiRendererRegistrations()
                                        .rewrite(classes.classes().get(MIXIN), classes));
        assertTrue(failure.getMessage().contains("does not replace both"));
    }

    @Test
    void stillRefusesUnsupportedDuplicateFactoryBodies() throws Exception {
        ClassIndex classes = create();
        viewer(classes, true, "(" + CONTEXT + ")V", "()V");
        var failure =
                assertThrows(
                        IllegalArgumentException.class,
                        () ->
                                new GuiRendererRegistrations()
                                        .rewrite(classes.classes().get(MIXIN), classes));
        assertTrue(failure.getMessage().contains("Unsupported Recipe Viewer GUI factory body"));
    }

    private static ClassIndex create() throws Exception {
        ClassNode mixin = new ClassNode();
        try (var jar = new ZipFile(System.getProperty("bridge.createJar"));
                var stream = jar.getInputStream(jar.getEntry(MIXIN + ".class"))) {
            new ClassReader(stream).accept(mixin, 0);
        }
        ClassIndex classes = new ClassIndex();
        classes.add(mixin, "Create Fly");
        return classes;
    }

    private static ClassNode viewer(
            ClassIndex classes, boolean sand, String basinConstructor, String extraConstructor) {
        ClassNode viewer = new ClassNode();
        viewer.name = GuiRendererRegistrations.VIEWER;
        viewer.superName = "java/lang/Object";
        MethodNode register = new MethodNode(Opcodes.ACC_STATIC, "register", "()V", null, null);
        viewer.methods.add(register);
        factory(viewer, register, BASIN, basinConstructor);
        if (sand) factory(viewer, register, SAND, "()V");
        if (!extraConstructor.isEmpty()) factory(viewer, register, PRESS, extraConstructor);
        register.visitInsn(Opcodes.RETURN);
        register.visitMaxs(1, 0);
        classes.add(viewer, "Recipe Viewer");
        return viewer;
    }

    private static void factory(
            ClassNode viewer, MethodNode register, String renderer, String constructor) {
        String name = "lambda$register$" + viewer.methods.size();
        MethodNode body = new MethodNode(Opcodes.ACC_STATIC, name, BODY, null, null);
        body.visitTypeInsn(Opcodes.NEW, renderer);
        body.visitInsn(Opcodes.DUP);
        if (!constructor.equals("()V")) body.visitVarInsn(Opcodes.ALOAD, 0);
        body.visitMethodInsn(Opcodes.INVOKESPECIAL, renderer, "<init>", constructor, false);
        body.visitInsn(Opcodes.ARETURN);
        body.visitMaxs(3, 1);
        viewer.methods.add(body);
        register.visitInvokeDynamicInsn(
                "createRenderer",
                "()" + FACTORY,
                new Handle(
                        Opcodes.H_INVOKESTATIC,
                        "java/lang/invoke/LambdaMetafactory",
                        "metafactory",
                        "(Ljava/lang/invoke/MethodHandles$Lookup;Ljava/lang/String;Ljava/lang/invoke/MethodType;Ljava/lang/invoke/MethodType;Ljava/lang/invoke/MethodHandle;Ljava/lang/invoke/MethodType;)Ljava/lang/invoke/CallSite;",
                        false),
                Type.getMethodType(BODY),
                new Handle(Opcodes.H_INVOKESTATIC, viewer.name, name, BODY, false),
                Type.getMethodType(BODY));
        register.visitMethodInsn(
                Opcodes.INVOKESTATIC, REGISTRY, "register", "(" + FACTORY + ")V", false);
    }

    private static List<String> allocations(ClassNode node) {
        List<String> allocations = new ArrayList<>();
        for (MethodNode method : node.methods) {
            for (var instruction : method.instructions) {
                if (instruction instanceof TypeInsnNode allocation
                        && allocation.getOpcode() == Opcodes.NEW) allocations.add(allocation.desc);
            }
        }
        return allocations;
    }
}
