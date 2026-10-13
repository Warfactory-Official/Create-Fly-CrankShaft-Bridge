package mov.movblock.bytecode;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.engine_room.flywheel.impl.task.ForkJoinPoolTaskExecutor;
import org.junit.jupiter.api.Test;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.InsnNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;
import org.objectweb.asm.tree.VarInsnNode;

import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ForkJoinPool;
import java.util.concurrent.TimeUnit;

class PlatformAdaptersTest {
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
                        .remap(new PlatformAdapters().rewrite(fixture));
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
