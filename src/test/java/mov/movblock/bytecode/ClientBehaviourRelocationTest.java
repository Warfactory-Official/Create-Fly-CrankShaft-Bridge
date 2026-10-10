package mov.movblock.bytecode;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.commons.ClassRemapper;
import org.objectweb.asm.commons.SimpleRemapper;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.FieldInsnNode;
import org.objectweb.asm.tree.InsnList;
import org.objectweb.asm.tree.InsnNode;
import org.objectweb.asm.tree.JumpInsnNode;
import org.objectweb.asm.tree.LabelNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;
import org.objectweb.asm.tree.VarInsnNode;

import java.nio.file.Path;
import java.util.Map;

@EnabledIfSystemProperty(named = "bridge.createJar", matches = ".+")
class ClientBehaviourRelocationTest {
    private static final String ENTITY =
            "com/zurrtum/create/content/kinetics/mixer/MechanicalMixerBlockEntity";
    private static final String BEHAVIOUR =
            "com/zurrtum/create/client/foundation/blockEntity/behaviour/animation/MechanicalMixerAnimationBehaviour";

    @Test
    void preservesOriginalBootstrapMetadataAcrossDemandReplanning() throws Exception {
        ClassIndex classes = original();
        ClassNode registry =
                classes.classes().get("com/zurrtum/create/client/AllBlockEntityBehaviours");
        ClassWriter before = new ClassWriter(0);
        registry.accept(before);
        new MigrationPreparation().prepare(classes);
        ClassWriter after = new ClassWriter(0);
        registry.accept(after);
        assertArrayEquals(before.toByteArray(), after.toByteArray());
        new MigrationPreparation().prepare(classes);
    }

    @Test
    void discoversRenamedBehaviourAndBlockEntityWithoutMachineRules() throws Exception {
        ClassIndex original = original();
        ClassIndex renamed = new ClassIndex();
        var names =
                new SimpleRemapper(
                        Map.of(
                                ENTITY,
                                "fixture/EarlyBlockEntity",
                                BEHAVIOUR,
                                "fixture/EarlyBehaviour",
                                "com/zurrtum/create/client/content/kinetics/mixer/MixerVisual",
                                "fixture/EarlyVisual",
                                "com/zurrtum/create/client/content/kinetics/mixer/MechanicalMixerRenderer",
                                "fixture/EarlyRenderer",
                                "com/zurrtum/create/client/foundation/blockEntity/behaviour/animation/AnimationBehaviour",
                                "fixture/BehaviourBase"));
        for (ClassNode input : original.classes().values()) {
            ClassNode output = new ClassNode(Opcodes.ASM9);
            input.accept(new ClassRemapper(output, names));
            renamed.add(output, original.origin(input.name));
        }
        var relocations = new ClientBehaviourRelocation(renamed).contracts();
        assertTrue(
                relocations
                        .get("fixture/EarlyBlockEntity")
                        .getFirst()
                        .contains("fixture/EarlyBehaviour"));
    }

    @Test
    void rejectsConstructorWorldAccessBeforeRelocation() throws Exception {
        ClassIndex classes = original();
        MethodNode constructor = classes.findMethod(BEHAVIOUR, "<init>", "(L" + ENTITY + ";)V");
        InsnList external = new InsnList();
        external.add(new VarInsnNode(Opcodes.ALOAD, 1));
        external.add(
                new MethodInsnNode(
                        Opcodes.INVOKEVIRTUAL,
                        ENTITY,
                        "getLevel",
                        "()Lnet/minecraft/world/level/Level;",
                        false));
        external.add(new InsnNode(Opcodes.POP));
        var code = ClientBehaviourRelocation.executable(constructor);
        constructor.instructions.insertBefore(code[code.length - 1], external);
        var failure =
                assertThrows(
                        IllegalArgumentException.class,
                        () -> new ClientBehaviourRelocation(classes));
        assertTrue(failure.getMessage().contains("external call"), failure.getMessage());
        assertTrue(failure.getMessage().contains("getLevel"));
    }

    @Test
    void followsStaticHelpersAndRejectsTheirBlockEntityReads() throws Exception {
        ClassIndex classes = original();
        MethodNode helper =
                new MethodNode(
                        Opcodes.ACC_PRIVATE | Opcodes.ACC_STATIC,
                        "readExternal",
                        "(L" + ENTITY + ";)V",
                        null,
                        null);
        helper.instructions.add(new VarInsnNode(Opcodes.ALOAD, 0));
        helper.instructions.add(new FieldInsnNode(Opcodes.GETFIELD, ENTITY, "running", "Z"));
        helper.instructions.add(new InsnNode(Opcodes.POP));
        helper.instructions.add(new InsnNode(Opcodes.RETURN));
        helper.maxLocals = 1;
        helper.maxStack = 1;
        classes.classes().get(BEHAVIOUR).methods.add(helper);
        MethodNode constructor = classes.findMethod(BEHAVIOUR, "<init>", helper.desc);
        InsnList call = new InsnList();
        call.add(new VarInsnNode(Opcodes.ALOAD, 1));
        call.add(
                new MethodInsnNode(
                        Opcodes.INVOKESTATIC, BEHAVIOUR, helper.name, helper.desc, false));
        var code = ClientBehaviourRelocation.executable(constructor);
        constructor.instructions.insertBefore(code[code.length - 1], call);
        var failure =
                assertThrows(
                        IllegalArgumentException.class,
                        () -> new ClientBehaviourRelocation(classes));
        assertTrue(failure.getMessage().contains("external field read"));
    }

    @Test
    void rejectsConditionalFactoryRegistration() throws Exception {
        ClassIndex classes = original();
        MethodNode register =
                classes.findMethod(
                        "com/zurrtum/create/client/AllBlockEntityBehaviours", "register", "()V");
        var code = ClientBehaviourRelocation.executable(register);
        LabelNode skip = new LabelNode();
        register.instructions.insertBefore(code[code.length - 1], skip);
        InsnList condition = new InsnList();
        condition.add(new InsnNode(Opcodes.ICONST_0));
        condition.add(new JumpInsnNode(Opcodes.IFEQ, skip));
        register.instructions.insert(condition);
        var failure =
                assertThrows(
                        IllegalArgumentException.class,
                        () -> new ClientBehaviourRelocation(classes));
        assertTrue(
                failure.getMessage().contains("Conditional client behaviour registration"),
                failure.getMessage());
    }

    @Test
    void rejectsStatefulNbtCallbacksBeforeRelocation() throws Exception {
        ClassIndex classes = original();
        MethodNode read =
                new MethodNode(
                        Opcodes.ACC_PUBLIC,
                        "read",
                        "(Lnet/minecraft/world/level/storage/ValueInput;Z)V",
                        null,
                        null);
        read.instructions.add(new VarInsnNode(Opcodes.ALOAD, 0));
        read.instructions.add(new InsnNode(Opcodes.FCONST_1));
        read.instructions.add(new FieldInsnNode(Opcodes.PUTFIELD, BEHAVIOUR, "offset", "F"));
        read.instructions.add(new InsnNode(Opcodes.RETURN));
        read.maxLocals = 3;
        read.maxStack = 2;
        classes.classes().get(BEHAVIOUR).methods.add(read);
        var failure =
                assertThrows(
                        IllegalArgumentException.class,
                        () -> new ClientBehaviourRelocation(classes));
        assertTrue(failure.getMessage().contains("stateful pre-tick callback"));
    }

    private static ClassIndex original() throws Exception {
        ClassIndex classes = new ClassIndex();
        classes.read(Path.of(System.getProperty("bridge.createJar")));
        return classes;
    }
}
