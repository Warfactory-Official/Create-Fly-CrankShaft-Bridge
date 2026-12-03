package mov.movblock.bytecode;

import org.objectweb.asm.Opcodes;
import org.objectweb.asm.Type;
import org.objectweb.asm.tree.AbstractInsnNode;
import org.objectweb.asm.tree.FieldInsnNode;
import org.objectweb.asm.tree.IntInsnNode;
import org.objectweb.asm.tree.LdcInsnNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;
import org.objectweb.asm.tree.VarInsnNode;
import org.objectweb.asm.tree.analysis.Analyzer;
import org.objectweb.asm.tree.analysis.AnalyzerException;
import org.objectweb.asm.tree.analysis.Frame;
import org.objectweb.asm.tree.analysis.SourceInterpreter;
import org.objectweb.asm.tree.analysis.SourceValue;

import java.util.Collections;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.Map;
import java.util.Set;

/** Symbolic operand provenance; this reads class files without loading their classes. */
public final class MethodSources {
    private final Map<AbstractInsnNode, Frame<SourceValue>> frames = new IdentityHashMap<>();

    public MethodSources(String owner, MethodNode method) {
        try {
            Frame<SourceValue>[] analyzed =
                    new Analyzer<>(new SourceInterpreter()).analyze(owner, method);
            AbstractInsnNode[] instructions = method.instructions.toArray();
            for (int i = 0; i < instructions.length; i++) {
                frames.put(instructions[i], analyzed[i]);
            }
        } catch (AnalyzerException exception) {
            throw new IllegalArgumentException(
                    "Cannot analyze " + owner + '.' + method.name + method.desc, exception);
        }
    }

    public Frame<SourceValue> before(AbstractInsnNode instruction) {
        Frame<SourceValue> frame = frames.get(instruction);
        if (frame == null) {
            throw new IllegalArgumentException("Unreachable instruction");
        }
        return frame;
    }

    public SourceValue argument(MethodInsnNode call, int argument) {
        Frame<SourceValue> frame = before(call);
        return frame.getStack(
                frame.getStackSize() - Type.getArgumentTypes(call.desc).length + argument);
    }

    public SourceValue receiver(MethodInsnNode call) {
        if (call.getOpcode() == Opcodes.INVOKESTATIC) {
            throw new IllegalArgumentException("Static call has no receiver");
        }
        Frame<SourceValue> frame = before(call);
        return frame.getStack(frame.getStackSize() - Type.getArgumentTypes(call.desc).length - 1);
    }

    public AbstractInsnNode origin(SourceValue value) {
        return origin(value, new HashSet<>());
    }

    public Set<AbstractInsnNode> origins(SourceValue value) {
        Set<AbstractInsnNode> result = Collections.newSetFromMap(new IdentityHashMap<>());
        origins(value, Collections.newSetFromMap(new IdentityHashMap<>()), result);
        return result;
    }

    private void origins(
            SourceValue value, Set<AbstractInsnNode> visited, Set<AbstractInsnNode> result) {
        for (AbstractInsnNode instruction : value.insns) {
            if (!visited.add(instruction)) {
                continue;
            }
            SourceValue input = aliasInput(instruction);
            if (input == null) result.add(instruction);
            else origins(input, visited, result);
        }
    }

    private AbstractInsnNode origin(SourceValue value, Set<AbstractInsnNode> visited) {
        if (value.insns.size() != 1) {
            throw new IllegalArgumentException("Merged or unknown operand provenance");
        }
        AbstractInsnNode instruction = value.insns.iterator().next();
        if (!visited.add(instruction)) {
            throw new IllegalArgumentException("Cyclic operand provenance");
        }
        SourceValue input = aliasInput(instruction);
        return input == null ? instruction : origin(input, visited);
    }

    /** The operand copied by a transparent alias instruction, or null for a terminal origin. */
    private SourceValue aliasInput(AbstractInsnNode instruction) {
        if (instruction instanceof VarInsnNode variable) {
            Frame<SourceValue> frame = before(instruction);
            if (variable.getOpcode() >= Opcodes.ISTORE && variable.getOpcode() <= Opcodes.ASTORE) {
                return frame.getStack(frame.getStackSize() - 1);
            }
            SourceValue local = frame.getLocal(variable.var);
            return local.insns.isEmpty() ? null : local;
        } else if (instruction.getOpcode() == Opcodes.CHECKCAST
                || instruction.getOpcode() == Opcodes.DUP) {
            Frame<SourceValue> frame = before(instruction);
            return frame.getStack(frame.getStackSize() - 1);
        }
        return null;
    }

    public Object literal(SourceValue value) {
        AbstractInsnNode instruction = origin(value);
        if (instruction instanceof LdcInsnNode literal) {
            return literal.cst;
        }
        if (instruction instanceof IntInsnNode literal) {
            return literal.operand;
        }
        if (instruction instanceof FieldInsnNode field && field.getOpcode() == Opcodes.GETSTATIC) {
            return field;
        }
        if (instruction.getOpcode() >= Opcodes.ICONST_M1
                && instruction.getOpcode() <= Opcodes.ICONST_5) {
            return instruction.getOpcode() - Opcodes.ICONST_0;
        }
        throw new IllegalArgumentException("Expected a literal layout argument");
    }
}
