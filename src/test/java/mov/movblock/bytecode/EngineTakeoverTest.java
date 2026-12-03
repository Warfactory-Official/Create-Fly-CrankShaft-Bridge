package mov.movblock.bytecode;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.InsnNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;
import org.objectweb.asm.tree.TypeInsnNode;

import java.nio.file.Path;
import java.util.Arrays;

class EngineTakeoverTest {
    @Test
    @EnabledIfSystemProperty(named = "bridge.createJar", matches = ".+")
    void removesEngineOwnershipAndPreservesMixedCreateHooks() throws Exception {
        ClassIndex original = new ClassIndex();
        ClassInputs.read(original, Path.of(System.getProperty("bridge.createJar")));
        ClassIndex prepared = new MigrationPreparation(false).prepare(original);
        assertFalse(prepared.classes().containsKey(NamespaceRemapper.EMBEDDED + "impl/Flywheel"));
        assertFalse(prepared.classes().containsKey(EngineTakeover.VANILLIN + "Vanillin"));
        assertFalse(prepared.classes().containsKey(EngineTakeover.MIXINS + "BlockEntityMixin"));
        assertTrue(prepared.classes().containsKey(EngineTakeover.MIXINS + "PoseStackMixin"));
        assertTrue(
                prepared.classes()
                        .containsKey(NamespaceRemapper.EMBEDDED + "impl/FlwLibXplatImpl"));
        ClassNode create = prepared.classes().get("com/zurrtum/create/client/Create");
        assertFalse(
                create.methods.stream()
                        .flatMap(m -> Arrays.stream(m.instructions.toArray()))
                        .anyMatch(
                                it ->
                                        it instanceof TypeInsnNode allocation
                                                && (allocation.desc.endsWith("impl/Flywheel")
                                                        || allocation.desc.endsWith(
                                                                "vanillin/Vanillin"))));
        ClassNode level = prepared.classes().get(EngineTakeover.MIXINS + "ClientLevelMixin");
        assertTrue(
                calls(
                        level,
                        "addEntity",
                        "com/zurrtum/create/content/contraptions/minecart/capability/CapabilityMinecartController",
                        "attach"));
        assertTrue(
                calls(
                        level,
                        "addEntity",
                        "com/zurrtum/create/client/content/contraptions/ContraptionHandlerClient",
                        "addSpawnedContraptionsToCollisionList"));
        assertFalse(
                calls(
                        level,
                        "addEntity",
                        NamespaceRemapper.EMBEDDED + "impl/visualization/VisualizationEventHandler",
                        "onEntityJoinLevel"));
        ClassNode reload = prepared.classes().get(EngineTakeover.MIXINS + "LevelExtractorMixin");
        assertTrue(
                calls(
                        reload,
                        "createBridge$reloadModels",
                        NamespaceRemapper.EMBEDDED + "lib/model/baked/ModelRenderHelper",
                        "onReloadLevelRenderer"));
        assertTrue(
                calls(
                        reload,
                        "createBridge$reloadModels",
                        "com/zurrtum/create/client/catnip/render/EntityBlockLayer",
                        "clear"));
        ClassNode minecraft = prepared.classes().get(EngineTakeover.MIXINS + "MinecraftMixin");
        assertFalse(
                minecraft.methods.stream().anyMatch(method -> method.name.equals("onStopping")));
        assertTrue(
                calls(
                        minecraft,
                        "register",
                        "net/minecraft/server/packs/resources/ReloadableResourceManager",
                        "registerReloadListener"));
        assertTrue(
                calls(
                        minecraft,
                        "endReload",
                        NamespaceRemapper.EMBEDDED + "lib/util/RendererReloadCache",
                        "onReloadLevelRenderer"));
        var camera =
                prepared.classes()
                        .get(NamespaceRemapper.EMBEDDED + "lib/visual/AbstractBlockEntityVisual");
        assertTrue(
                calls(
                        camera,
                        "doDistanceLimitThisFrame",
                        "net/minecraft/client/Camera",
                        "position"));
        // Original indexing is unchanged by preparation.
        assertTrue(original.classes().containsKey(NamespaceRemapper.EMBEDDED + "impl/Flywheel"));
    }

    @Test
    @EnabledIfSystemProperty(named = "bridge.createJar", matches = ".+")
    void refusesShutdownHooksWithAdditionalSideEffects() throws Exception {
        ClassIndex original = new ClassIndex();
        ClassInputs.read(original, Path.of(System.getProperty("bridge.createJar")));
        ClassNode minecraft = original.classes().get(EngineTakeover.MIXINS + "MinecraftMixin");
        minecraft.methods.removeIf(method -> method.name.equals("onStopping"));
        var hook =
                new MethodNode(
                        Opcodes.ACC_PRIVATE,
                        "onStopping",
                        "(Lorg/spongepowered/asm/mixin/injection/callback/CallbackInfo;)V",
                        null,
                        null);
        hook.instructions.add(
                new MethodInsnNode(
                        Opcodes.INVOKESTATIC,
                        NamespaceRemapper.EMBEDDED + "impl/task/FlwTaskExecutor",
                        "get",
                        "()L" + NamespaceRemapper.EMBEDDED + "impl/task/TaskExecutorImpl;",
                        false));
        hook.instructions.add(
                new MethodInsnNode(
                        Opcodes.INVOKEINTERFACE,
                        NamespaceRemapper.EMBEDDED + "impl/task/TaskExecutorImpl",
                        "shutdown",
                        "()V",
                        true));
        hook.instructions.add(
                new MethodInsnNode(
                        Opcodes.INVOKESTATIC, "fixture/OtherOwner", "close", "()V", false));
        hook.instructions.add(new InsnNode(Opcodes.RETURN));
        minecraft.methods.add(hook);
        var failure =
                assertThrows(
                        IllegalArgumentException.class,
                        () -> new EngineTakeover().rewrite(minecraft));
        assertTrue(failure.getMessage().contains("executor shutdown hook"));
    }

    @Test
    void refusesChangedInitializerShapes() {
        ClassNode source = new ClassNode();
        source.name = "com/zurrtum/create/client/Create";
        var failure =
                assertThrows(
                        IllegalArgumentException.class, () -> new EngineTakeover().rewrite(source));
        assertTrue(failure.getMessage().contains("initializer count"));
    }

    private static boolean calls(ClassNode node, String method, String owner, String name) {
        return node.methods.stream()
                .filter(m -> m.name.equals(method))
                .flatMap(m -> Arrays.stream(m.instructions.toArray()))
                .anyMatch(
                        it ->
                                it instanceof MethodInsnNode call
                                        && call.owner.equals(owner)
                                        && call.name.equals(name));
    }
}
