package mov.movblock.bytecode;

import org.objectweb.asm.ConstantDynamic;
import org.objectweb.asm.Handle;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.Type;
import org.objectweb.asm.tree.AbstractInsnNode;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.InsnNode;
import org.objectweb.asm.tree.InvokeDynamicInsnNode;
import org.objectweb.asm.tree.LdcInsnNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;
import org.objectweb.asm.tree.VarInsnNode;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

public final class SeedCompiler {
    private final ConstructorSeeds defaults;

    public SeedCompiler(ConstructorSeeds defaults) {
        this.defaults = defaults;
    }

    public ClassNode rewrite(ClassNode input, List<WriterPlan> plans) {
        Map<String, WriterPlan> writers = new HashMap<>();
        for (WriterPlan plan : plans) {
            if (!plan.convertible()) {
                throw new IllegalArgumentException(
                        "Cannot convert " + plan.location() + ": " + plan.blockers());
            }
            writers.put(plan.location(), plan);
        }
        ClassNode output = new ClassNode(Opcodes.ASM9);
        input.accept(output);
        for (MethodNode method : output.methods) {
            WriterPlan plan = writers.get(output.name + '.' + method.name + method.desc);
            if (plan != null) {
                method.desc = "(J)V";
                method.signature = null;
                method.parameters = null;
                method.visibleParameterAnnotations = null;
                method.invisibleParameterAnnotations = null;
                method.visibleAnnotableParameterCount = 0;
                method.invisibleAnnotableParameterCount = 0;
                method.localVariables = null;
                method.visibleLocalVariableAnnotations = null;
                method.invisibleLocalVariableAnnotations = null;
                method.tryCatchBlocks.clear();
                method.instructions.clear();
                method.instructions.add(new VarInsnNode(Opcodes.LLOAD, 0));
                method.instructions.add(new InsnNode(Opcodes.ICONST_0));
                method.instructions.add(new LdcInsnNode((long) plan.extent()));
                method.instructions.add(
                        new MethodInsnNode(
                                Opcodes.INVOKESTATIC,
                                "org/lwjgl/system/MemoryUtil",
                                "memSet",
                                "(JIJ)V",
                                false));
                defaults.emit(method.instructions, plan);
                method.instructions.add(new InsnNode(Opcodes.RETURN));
                method.maxLocals = 2;
                method.maxStack = 5;
                continue;
            }
            for (AbstractInsnNode instruction : method.instructions) {
                if (instruction instanceof MethodInsnNode call
                        && (writers.containsKey(call.owner + '.' + call.name + call.desc)
                                || call.owner.equals(WriterAnalyzer.WRITER))) {
                    throw new IllegalArgumentException(
                            "Runtime writer invocation remains at "
                                    + output.name
                                    + '.'
                                    + method.name
                                    + ": "
                                    + call.owner
                                    + '.'
                                    + call.name);
                }
                if (instruction instanceof LdcInsnNode literal) {
                    rejectWriterHandle(literal.cst, writers);
                }
                if (instruction instanceof InvokeDynamicInsnNode lambda
                        && Type.getReturnType(lambda.desc)
                                .equals(Type.getObjectType(WriterAnalyzer.WRITER))) {
                    if (!(lambda.bsmArgs[1] instanceof Handle handle)) {
                        throw new IllegalArgumentException("Malformed writer lambda");
                    }
                    WriterPlan implementation =
                            writers.get(
                                    handle.getOwner() + '.' + handle.getName() + handle.getDesc());
                    if (implementation == null) {
                        throw new IllegalArgumentException("Unplanned writer lambda: " + handle);
                    }
                    if (Type.getArgumentTypes(lambda.desc).length != 0
                            || handle.getTag() != Opcodes.H_INVOKESTATIC) {
                        throw new IllegalArgumentException(
                                "Captured writer lambda cannot become a seed: " + handle);
                    }
                    lambda.name = "accept";
                    lambda.desc = "()Ljava/util/function/LongConsumer;";
                    lambda.bsmArgs =
                            new Object[] {
                                Type.getMethodType("(J)V"),
                                new Handle(
                                        Opcodes.H_INVOKESTATIC,
                                        handle.getOwner(),
                                        handle.getName(),
                                        "(J)V",
                                        false),
                                Type.getMethodType("(J)V")
                            };
                } else if (instruction instanceof InvokeDynamicInsnNode lambda) {
                    rejectWriterHandle(lambda.bsm, writers);
                    for (Object argument : lambda.bsmArgs) {
                        rejectWriterHandle(argument, writers);
                    }
                } else if (instruction instanceof MethodInsnNode call
                        && call.name.equals("writer")
                        && call.owner.equals(
                                NamespaceRemapper.EMBEDDED
                                        + "lib/instance/SimpleInstanceType$Builder")
                        && call.desc.equals(
                                "(L" + WriterAnalyzer.WRITER + ";)L" + call.owner + ";")) {
                    call.name = "seed";
                    call.desc = "(Ljava/util/function/LongConsumer;)L" + call.owner + ";";
                }
            }
        }
        return output;
    }

    private static void rejectWriterHandle(Object value, Map<String, WriterPlan> writers) {
        if (value instanceof ConstantDynamic dynamic) {
            rejectWriterHandle(dynamic.getBootstrapMethod(), writers);
            for (int i = 0; i < dynamic.getBootstrapMethodArgumentCount(); i++) {
                rejectWriterHandle(dynamic.getBootstrapMethodArgument(i), writers);
            }
        } else if (value instanceof Handle handle
                && (writers.containsKey(
                                handle.getOwner() + '.' + handle.getName() + handle.getDesc())
                        || handle.getOwner().equals(WriterAnalyzer.WRITER))) {
            throw new IllegalArgumentException("Writer handle escapes its seed factory: " + handle);
        }
    }
}
