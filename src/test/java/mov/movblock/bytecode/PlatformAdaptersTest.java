package mov.movblock.bytecode;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.engine_room.flywheel.impl.task.ForkJoinPoolTaskExecutor;
import org.junit.jupiter.api.Test;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.Handle;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.Type;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.InsnNode;
import org.objectweb.asm.tree.InvokeDynamicInsnNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;
import org.objectweb.asm.tree.VarInsnNode;

import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ForkJoinPool;
import java.util.concurrent.TimeUnit;

class PlatformAdaptersTest {
    @Test
    void registersRetainedPartialModelsAfterInitializationWithoutDuplicatingExistingCallback() {
        String handler = NamespaceRemapper.EMBEDDED + "lib/model/baked/PartialModelEventHandler";
        String relocated = NamespaceRemapper.ADAPTERS + "lib/model/baked/PartialModelEventHandler";
        String descriptor =
                "(Lnet/neoforged/neoforge/client/event/ModelEvent$RegisterStandalone;)V";
        for (boolean registered : new boolean[] {false, true}) {
            var original = new ClassIndex();
            var eventHandler = new ClassNode();
            eventHandler.name = handler;
            eventHandler.superName = "java/lang/Object";
            eventHandler.methods.add(
                    new MethodNode(
                            Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC,
                            "onRegisterStandalone",
                            descriptor,
                            null,
                            null));
            original.add(eventHandler, "test");
            var client = new ClassNode();
            client.name = "com/simibubi/create/CreateClient";
            client.superName = "java/lang/Object";
            var construct =
                    new MethodNode(
                            Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC,
                            "onCtorClient",
                            "(Lnet/neoforged/bus/api/IEventBus;)V",
                            null,
                            null);
            construct.instructions.add(
                    new MethodInsnNode(
                            Opcodes.INVOKESTATIC,
                            "com/simibubi/create/AllPartialModels",
                            "init",
                            "()V",
                            false));
            if (registered) {
                construct.instructions.add(new VarInsnNode(Opcodes.ALOAD, 0));
                construct.instructions.add(
                        new InvokeDynamicInsnNode(
                                "accept",
                                "()Ljava/util/function/Consumer;",
                                new Handle(
                                        Opcodes.H_INVOKESTATIC,
                                        "java/lang/invoke/LambdaMetafactory",
                                        "metafactory",
                                        "(Ljava/lang/invoke/MethodHandles$Lookup;Ljava/lang/String;Ljava/lang/invoke/MethodType;Ljava/lang/invoke/MethodType;Ljava/lang/invoke/MethodHandle;Ljava/lang/invoke/MethodType;)Ljava/lang/invoke/CallSite;",
                                        false),
                                Type.getMethodType("(Ljava/lang/Object;)V"),
                                new Handle(
                                        Opcodes.H_INVOKESTATIC,
                                        handler,
                                        "onRegisterStandalone",
                                        descriptor,
                                        false),
                                Type.getMethodType(descriptor)));
                construct.instructions.add(
                        new MethodInsnNode(
                                Opcodes.INVOKEINTERFACE,
                                "net/neoforged/bus/api/IEventBus",
                                "addListener",
                                "(Ljava/util/function/Consumer;)V",
                                true));
            }
            construct.instructions.add(new InsnNode(Opcodes.RETURN));
            construct.maxLocals = 1;
            client.methods.add(construct);
            var result =
                    new NamespaceRemapper(Map.of(handler, relocated))
                            .remap(new PlatformAdapters(true, original).rewrite(client));
            var rewritten = result.methods.getFirst();
            int initialized = -1;
            int registrations = 0;
            for (var instruction : rewritten.instructions) {
                if (instruction instanceof MethodInsnNode call
                        && call.owner.equals("com/simibubi/create/AllPartialModels"))
                    initialized = rewritten.instructions.indexOf(call);
                if (instruction instanceof InvokeDynamicInsnNode lambda
                        && lambda.bsmArgs[1] instanceof Handle callback
                        && callback.getOwner().equals(relocated)) {
                    registrations++;
                    assertTrue(rewritten.instructions.indexOf(lambda) > initialized);
                    assertTrue(initialized >= 0);
                    assertEquals(descriptor, callback.getDesc());
                    assertEquals(0, ((VarInsnNode) lambda.getPrevious()).var);
                    assertEquals("addListener", ((MethodInsnNode) lambda.getNext()).name);
                }
            }
            assertEquals(1, registrations);
        }
    }

    @Test
    void translatesWorkerShutdownToNativePoolAndLetsQueuedWorkFinish() throws Exception {
        String old = NamespaceRemapper.EMBEDDED + "impl/task/ParallelTaskExecutor";
        String nativeType = NamespaceRemapper.NATIVE + "impl/task/ForkJoinPoolTaskExecutor";
        ClassNode fixture = new ClassNode(Opcodes.ASM9);
        fixture.version = Opcodes.V25;
        fixture.access = Opcodes.ACC_PUBLIC;
        fixture.name = "fixture/StopWorkers";
        fixture.superName = "java/lang/Object";
        MethodNode stop =
                new MethodNode(
                        Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC,
                        "stop",
                        "(L" + old + ";)V",
                        null,
                        null);
        stop.instructions.add(new VarInsnNode(Opcodes.ALOAD, 0));
        stop.instructions.add(
                new MethodInsnNode(Opcodes.INVOKEVIRTUAL, old, "stopWorkers", "()V", false));
        stop.instructions.add(new InsnNode(Opcodes.RETURN));
        stop.maxStack = 1;
        stop.maxLocals = 1;
        fixture.methods.add(stop);
        ClassNode output =
                new NamespaceRemapper(Map.of(old, nativeType))
                        .remap(new PlatformAdapters(false, new ClassIndex()).rewrite(fixture));
        ClassWriter writer = new ClassWriter(0);
        output.accept(writer);
        Class<?> adapter =
                NativeAbiTest.loader(Map.of(fixture.name, writer.toByteArray()))
                        .loadClass("fixture.StopWorkers");
        ForkJoinPool pool = new ForkJoinPool(1);
        CountDownLatch running = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        try {
            pool.submit(
                    () -> {
                        running.countDown();
                        try {
                            release.await();
                        } catch (InterruptedException error) {
                            throw new AssertionError(error);
                        }
                    });
            assertTrue(running.await(5, TimeUnit.SECONDS));
            var queued = pool.submit(() -> 42);
            adapter.getMethod("stop", ForkJoinPoolTaskExecutor.class)
                    .invoke(null, new ForkJoinPoolTaskExecutor(pool));
            assertTrue(pool.isShutdown());
            release.countDown();
            assertEquals(42, queued.get(5, TimeUnit.SECONDS));
            assertTrue(pool.awaitTermination(5, TimeUnit.SECONDS));
        } finally {
            release.countDown();
            pool.shutdownNow();
        }
    }
}
