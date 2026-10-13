package mov.movblock.bytecode;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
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
    void allowsMixinOnLookupOutsideRelocatedConstruction() throws Exception {
        ClassIndex classes = original();
        addBehaviourMixin(
                classes,
                "get(Lnet/minecraft/world/level/block/entity/BlockEntity;Lcom/zurrtum/create/foundation/blockEntity/behaviour/BehaviourType;)Lcom/zurrtum/create/api/behaviour/BlockEntityBehaviour;");
        assertTrue(new ClientBehaviourRelocation(classes).contracts().containsKey(ENTITY));
    }

    @ParameterizedTest
    @ValueSource(strings = {"<init>", "<clinit>", "unload", "read", "*", "<init>(*)V"})
    void rejectsMixinChangingConstructionOrPretickCallbacks(String selector) throws Exception {
        ClassIndex classes = original();
        addBehaviourMixin(classes, selector);
        var failure =
                assertThrows(
                        IllegalArgumentException.class,
                        () -> new ClientBehaviourRelocation(classes));
        assertTrue(failure.getMessage().contains("Mixin"), failure.getMessage());
    }

    private static void addBehaviourMixin(ClassIndex classes, String selector) {
        addBehaviourMixin(
                classes, "com/zurrtum/create/api/behaviour/BlockEntityBehaviour", selector);
    }

    @Test
    void rejectsMixinChangingRelocatedBehaviourKey() throws Exception {
        ClassIndex classes = original();
        addBehaviourMixin(
                classes,
                classes.methodOwner(
                        BEHAVIOUR,
                        "getType",
                        "()Lcom/zurrtum/create/foundation/blockEntity/behaviour/BehaviourType;"),
                "getType");
        var failure =
                assertThrows(
                        IllegalArgumentException.class,
                        () -> new ClientBehaviourRelocation(classes));
        assertTrue(failure.getMessage().contains("getType"), failure.getMessage());
    }

    private static void addBehaviourMixin(ClassIndex classes, String target, String selector) {
        ClassWriter mixin = new ClassWriter(0);
        mixin.visit(
                Opcodes.V25,
                Opcodes.ACC_PUBLIC,
                "fixture/BehaviourMixin",
                null,
                "java/lang/Object",
                null);
        var annotation = mixin.visitAnnotation("Lorg/spongepowered/asm/mixin/Mixin;", false);
        var targets = annotation.visitArray("value");
        targets.visit(null, org.objectweb.asm.Type.getObjectType(target));
        targets.visitEnd();
        annotation.visitEnd();
        var method =
                mixin.visitMethod(
                        Opcodes.ACC_PRIVATE | Opcodes.ACC_STATIC, "inject", "()V", null, null);
        var inject = method.visitAnnotation("Lorg/spongepowered/asm/mixin/injection/Inject;", true);
        var selectors = inject.visitArray("method");
        selectors.visit(null, selector);
        selectors.visitEnd();
        inject.visitEnd();
        method.visitCode();
        method.visitInsn(Opcodes.RETURN);
        method.visitMaxs(0, 0);
        method.visitEnd();
        mixin.visitEnd();
        classes.add(mixin.toByteArray(), "fixture:behaviour-mixin");
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void provesPrivateRegistryCallSitesAndPreservesUnrelatedHelperSideEffects(boolean changed)
            throws Exception {
        ClassIndex classes = original();
        String registryName = "com/zurrtum/create/client/AllBlockEntityBehaviours";
        ClassNode registry = classes.classes().get(registryName);
        ClassNode addon = new ClassNode(Opcodes.ASM9);
        registry.accept(
                new ClassRemapper(
                        addon, new SimpleRemapper(registryName, "fixture/AddonBehaviours")));
        MethodNode helper =
                addon.methods.stream().filter(m -> m.name.equals("add")).findFirst().orElseThrow();
        helper.access = Opcodes.ACC_PRIVATE | Opcodes.ACC_STATIC;
        if (changed) {
            InsnList mutation = new InsnList();
            mutation.add(new InsnNode(Opcodes.ICONST_1));
            mutation.add(new FieldInsnNode(Opcodes.PUTSTATIC, "fixture/External", "state", "I"));
            helper.instructions.insert(mutation);
        }
        classes.add(addon, "fixture:addon-behaviours");
        addon.methods.removeIf(method -> !method.name.equals("add"));
        MethodNode register =
                new MethodNode(
                        Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC, "register", "()V", null, null);
        register.instructions.add(
                new FieldInsnNode(
                        Opcodes.GETSTATIC,
                        "com/zurrtum/create/AllBlockEntityTypes",
                        "ADJUSTABLE_CHAIN_GEARSHIFT",
                        "Lnet/minecraft/world/level/block/entity/BlockEntityType;"));
        register.instructions.add(new InsnNode(Opcodes.ICONST_1));
        register.instructions.add(
                new org.objectweb.asm.tree.TypeInsnNode(
                        Opcodes.ANEWARRAY, "java/util/function/Function"));
        register.instructions.add(new InsnNode(Opcodes.DUP));
        register.instructions.add(new InsnNode(Opcodes.ICONST_0));
        var factory =
                java.util.Arrays.stream(
                                classes.findMethod(registryName, "register", "()V")
                                        .instructions
                                        .toArray())
                        .filter(
                                instruction ->
                                        instruction
                                                instanceof
                                                org.objectweb.asm.tree.InvokeDynamicInsnNode)
                        .findFirst()
                        .orElseThrow();
        register.instructions.add(factory.clone(new java.util.HashMap<>()));
        register.instructions.add(new InsnNode(Opcodes.AASTORE));
        register.instructions.add(
                new MethodInsnNode(
                        Opcodes.INVOKESTATIC, addon.name, helper.name, helper.desc, false));
        register.instructions.add(new InsnNode(Opcodes.RETURN));
        register.maxStack = 5;
        addon.methods.add(register);
        var relocation = new ClientBehaviourRelocation(classes);
        assertTrue(relocation.contracts().containsKey(ENTITY));
        if (changed) {
            ClassNode rewritten = relocation.rewrite(addon);
            MethodNode retained =
                    rewritten.methods.stream()
                            .filter(method -> method.name.equals("add"))
                            .findFirst()
                            .orElseThrow();
            assertTrue(
                    java.util.Arrays.stream(retained.instructions.toArray())
                            .anyMatch(
                                    instruction ->
                                            instruction instanceof FieldInsnNode field
                                                    && field.getOpcode() == Opcodes.PUTSTATIC
                                                    && field.owner.equals("fixture/External")));
        }
    }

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
