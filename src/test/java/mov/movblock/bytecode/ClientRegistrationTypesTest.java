package mov.movblock.bytecode;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.objectweb.asm.Handle;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.FieldInsnNode;
import org.objectweb.asm.tree.FieldNode;
import org.objectweb.asm.tree.InsnNode;
import org.objectweb.asm.tree.LdcInsnNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;
import org.objectweb.asm.tree.TypeInsnNode;
import org.objectweb.asm.tree.VarInsnNode;

import java.util.Set;

class ClientRegistrationTypesTest {
    private static final String OWNER = "fixture/Registrations";
    private static final String TYPE = "Lnet/minecraft/world/level/block/entity/BlockEntityType;";

    private record Fixture(
            ClassIndex classes,
            MethodNode helper,
            MethodInsnNode registration,
            MethodNode caller) {}

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void followsClosedPrivateHelpersAndBothTypedAndErasedRegistryGetters(boolean typed) {
        Fixture fixture = fixture(typed);
        ClientRegistrationTypes proof = new ClientRegistrationTypes(fixture.classes());
        var fields = fields(proof, fixture);
        assertEquals(1, fields.size());
        assertEquals("fixture/OtherBlockEntity", proof.entity(fields.iterator().next()));
    }

    @Test
    void rejectsHelperHandlesBecauseTheirArgumentsAreNotClosedOverKnownCallSites() {
        Fixture fixture = fixture(true);
        fixture.caller()
                .instructions
                .insertBefore(
                        fixture.caller().instructions.getLast(),
                        new LdcInsnNode(
                                new Handle(
                                        Opcodes.H_INVOKESTATIC,
                                        OWNER,
                                        "register",
                                        fixture.helper().desc,
                                        false)));
        fixture.caller()
                .instructions
                .insertBefore(fixture.caller().instructions.getLast(), new InsnNode(Opcodes.POP));
        assertThrows(
                IllegalArgumentException.class,
                () -> fields(new ClientRegistrationTypes(fixture.classes()), fixture));
    }

    @Test
    void rejectsPublicHelpersWithUnboundedCallers() {
        Fixture fixture = fixture(true);
        fixture.helper().access = Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC;
        assertThrows(
                IllegalArgumentException.class,
                () -> fields(new ClientRegistrationTypes(fixture.classes()), fixture));
    }

    @Test
    void rejectsRecursiveArgumentProofs() {
        Fixture fixture = fixture(true);
        var beforeReturn = fixture.helper().instructions.getLast();
        fixture.helper().instructions.insertBefore(beforeReturn, new VarInsnNode(Opcodes.ALOAD, 0));
        fixture.helper().instructions.insertBefore(beforeReturn, new VarInsnNode(Opcodes.ALOAD, 1));
        fixture.helper()
                .instructions
                .insertBefore(
                        beforeReturn,
                        new MethodInsnNode(
                                Opcodes.INVOKESTATIC,
                                OWNER,
                                "register",
                                fixture.helper().desc,
                                false));
        assertThrows(
                IllegalArgumentException.class,
                () -> fields(new ClientRegistrationTypes(fixture.classes()), fixture));
    }

    private static Set<FieldKey> fields(ClientRegistrationTypes proof, Fixture fixture) {
        MethodSources sources = new MethodSources(OWNER, fixture.helper());
        return proof.fields(
                OWNER, fixture.helper(), sources, sources.argument(fixture.registration(), 0));
    }

    private static Fixture fixture(boolean typed) {
        ClassIndex classes = new ClassIndex();
        ClassNode types = node("fixture/Types");
        types.fields.add(
                new FieldNode(
                        Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC,
                        "TYPE",
                        "Lfixture/Entry;",
                        "Lfixture/Entry<Lfixture/OtherBlockEntity;>;",
                        null));
        classes.add(types, "fixture:types");
        ClassNode owner = node(OWNER);
        MethodNode helper =
                new MethodNode(
                        Opcodes.ACC_PRIVATE | Opcodes.ACC_STATIC,
                        "register",
                        "(" + TYPE + "Ljava/lang/Object;)V",
                        null,
                        null);
        helper.instructions.add(
                new FieldInsnNode(
                        Opcodes.GETSTATIC, "fixture/Registry", "CLIENT", "Lfixture/Multi;"));
        helper.instructions.add(new VarInsnNode(Opcodes.ALOAD, 0));
        helper.instructions.add(new VarInsnNode(Opcodes.ALOAD, 1));
        MethodInsnNode registration =
                new MethodInsnNode(
                        Opcodes.INVOKEINTERFACE,
                        "fixture/Multi",
                        "add",
                        "(Ljava/lang/Object;Ljava/lang/Object;)V",
                        true);
        helper.instructions.add(registration);
        helper.instructions.add(new InsnNode(Opcodes.RETURN));
        helper.maxStack = 3;
        helper.maxLocals = 2;
        MethodNode caller =
                new MethodNode(
                        Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC, "registerAll", "()V", null, null);
        caller.instructions.add(
                new FieldInsnNode(Opcodes.GETSTATIC, types.name, "TYPE", "Lfixture/Entry;"));
        caller.instructions.add(
                new MethodInsnNode(
                        Opcodes.INVOKEVIRTUAL,
                        "fixture/Entry",
                        "get",
                        "()" + (typed ? TYPE : "Ljava/lang/Object;"),
                        false));
        if (!typed)
            caller.instructions.add(
                    new TypeInsnNode(
                            Opcodes.CHECKCAST,
                            "net/minecraft/world/level/block/entity/BlockEntityType"));
        caller.instructions.add(new InsnNode(Opcodes.ACONST_NULL));
        caller.instructions.add(
                new MethodInsnNode(Opcodes.INVOKESTATIC, OWNER, "register", helper.desc, false));
        caller.instructions.add(new InsnNode(Opcodes.RETURN));
        caller.maxStack = 2;
        owner.methods.add(helper);
        owner.methods.add(caller);
        classes.add(owner, "fixture:registrations");
        return new Fixture(classes, helper, registration, caller);
    }

    private static ClassNode node(String name) {
        ClassNode node = new ClassNode(Opcodes.ASM9);
        node.version = Opcodes.V25;
        node.access = Opcodes.ACC_PUBLIC;
        node.name = name;
        node.superName = "java/lang/Object";
        return node;
    }
}
