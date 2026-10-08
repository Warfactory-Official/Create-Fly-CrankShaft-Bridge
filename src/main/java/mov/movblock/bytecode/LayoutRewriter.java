package mov.movblock.bytecode;

import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.AbstractInsnNode;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.FieldInsnNode;
import org.objectweb.asm.tree.FrameNode;
import org.objectweb.asm.tree.InsnList;
import org.objectweb.asm.tree.IntInsnNode;
import org.objectweb.asm.tree.JumpInsnNode;
import org.objectweb.asm.tree.LdcInsnNode;
import org.objectweb.asm.tree.LookupSwitchInsnNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;
import org.objectweb.asm.tree.TableSwitchInsnNode;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

public final class LayoutRewriter {
    public ClassNode rewrite(ClassNode input, NormalizedLayouts layouts) {
        ClassNode output = new ClassNode(Opcodes.ASM9);
        input.accept(output);
        for (MethodNode method : output.methods) {
            List<LayoutBinding> bindings =
                    layouts.bindings().stream()
                            .filter(
                                    binding ->
                                            binding.owner().equals(output.name)
                                                    && binding.method().equals(method.name)
                                                    && binding.descriptor().equals(method.desc))
                            .toList();
            if (bindings.isEmpty()) {
                continue;
            }
            MethodSources sources = new MethodSources(output.name, method);
            AbstractInsnNode[] original = method.instructions.toArray();
            Set<Integer> rewritten = new HashSet<>();
            for (LayoutBinding binding : bindings) {
                if (!rewritten.add(binding.layoutCall())) {
                    continue;
                }
                MethodInsnNode build = (MethodInsnNode) original[binding.layoutCall()];
                List<MethodInsnNode> calls = LayoutAnalyzer.elementCalls(sources, build);
                Map<String, List<AbstractInsnNode>> expressions = new HashMap<>();
                AbstractInsnNode anchor = sources.origin(sources.receiver(calls.getFirst()));
                if (!(anchor instanceof MethodInsnNode create) || !create.name.equals("create")) {
                    throw new IllegalArgumentException(
                            "Layout elements are not an inline expression: " + binding.location());
                }
                AbstractInsnNode previous = anchor;
                for (MethodInsnNode call : calls) {
                    if (sources.origin(sources.receiver(call)) != previous) {
                        throw new IllegalArgumentException(
                                "Layout builder aliases require explicit conversion: "
                                        + binding.location());
                    }
                    List<AbstractInsnNode> expression = new ArrayList<>();
                    for (AbstractInsnNode node = previous.getNext(); ; node = node.getNext()) {
                        if (node == null) {
                            throw new IllegalArgumentException("Malformed layout expression");
                        }
                        if (node != call
                                && node.getOpcode() >= 0
                                && !(node instanceof LdcInsnNode)
                                && !(node instanceof IntInsnNode)
                                && !(node instanceof FieldInsnNode field
                                        && field.getOpcode() == Opcodes.GETSTATIC)
                                && !(node.getOpcode() >= Opcodes.ICONST_M1
                                        && node.getOpcode() <= Opcodes.ICONST_5)) {
                            throw new IllegalArgumentException(
                                    "Layout argument has side effects: " + binding.location());
                        }
                        if (node instanceof FrameNode) {
                            throw new IllegalArgumentException(
                                    "Layout expression crosses a control-flow frame: "
                                            + binding.location());
                        }
                        expression.add(node);
                        if (node == call) {
                            break;
                        }
                    }
                    String name = (String) sources.literal(sources.argument(call, 0));
                    expressions.put(name, expression);
                    previous = call;
                }
                Set<AbstractInsnNode> moved = Collections.newSetFromMap(new IdentityHashMap<>());
                expressions.values().forEach(moved::addAll);
                for (AbstractInsnNode instruction : method.instructions) {
                    if (instruction instanceof JumpInsnNode jump && moved.contains(jump.label)
                            || instruction instanceof TableSwitchInsnNode table
                                    && (moved.contains(table.dflt)
                                            || table.labels.stream().anyMatch(moved::contains))
                            || instruction instanceof LookupSwitchInsnNode lookup
                                    && (moved.contains(lookup.dflt)
                                            || lookup.labels.stream().anyMatch(moved::contains))) {
                        throw new IllegalArgumentException(
                                "Layout expression has incoming control flow: "
                                        + binding.location());
                    }
                }
                if (!method.tryCatchBlocks.isEmpty()) {
                    throw new IllegalArgumentException(
                            "Layout registry has exception handlers: " + binding.location());
                }
                for (List<AbstractInsnNode> expression : expressions.values()) {
                    expression.forEach(method.instructions::remove);
                }
                InsnList replacement = new InsnList();
                for (LayoutElement element : binding.elements()) {
                    expressions.remove(element.name()).forEach(replacement::add);
                }
                if (!expressions.isEmpty()) {
                    throw new IllegalArgumentException(
                            "Normalization lost layout elements: " + binding.location());
                }
                method.instructions.insert(anchor, replacement);
            }
        }
        return output;
    }
}
