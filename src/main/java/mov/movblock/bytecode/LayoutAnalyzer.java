package mov.movblock.bytecode;

import org.objectweb.asm.Handle;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.Type;
import org.objectweb.asm.tree.AbstractInsnNode;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.FieldInsnNode;
import org.objectweb.asm.tree.InvokeDynamicInsnNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

public final class LayoutAnalyzer {
    public static final String BUILDER =
            NamespaceRemapper.EMBEDDED + "lib/instance/SimpleInstanceType$Builder";
    public static final String LAYOUT_BUILDER =
            NamespaceRemapper.EMBEDDED + "api/layout/LayoutBuilder";

    public List<LayoutBinding> discover(ClassIndex classes, List<WriterPlan> writers) {
        Map<String, WriterPlan> plans = new HashMap<>();
        writers.forEach(writer -> plans.put(writer.location(), writer));
        List<LayoutBinding> bindings = new ArrayList<>();
        for (ClassNode node : classes.classes().values()) {
            for (MethodNode method : node.methods) {
                List<MethodInsnNode> registrations = new ArrayList<>();
                for (AbstractInsnNode instruction : method.instructions) {
                    if (instruction instanceof MethodInsnNode call
                            && call.owner.equals(BUILDER)
                            && call.name.equals("writer")) {
                        registrations.add(call);
                    }
                }
                if (registrations.isEmpty()) {
                    continue;
                }
                MethodSources sources = new MethodSources(node.name, method);
                for (MethodInsnNode registration : registrations) {
                    AbstractInsnNode writerOrigin =
                            sources.origin(sources.argument(registration, 0));
                    if (!(writerOrigin instanceof InvokeDynamicInsnNode lambda)
                            || !Type.getReturnType(lambda.desc)
                                    .equals(Type.getObjectType(WriterAnalyzer.WRITER))
                            || !(lambda.bsmArgs[1] instanceof Handle handle)) {
                        throw new IllegalArgumentException(
                                "Nonliteral instance writer registration at "
                                        + node.name
                                        + '.'
                                        + method.name);
                    }
                    WriterPlan writer =
                            plans.get(
                                    handle.getOwner() + '.' + handle.getName() + handle.getDesc());
                    if (writer == null) {
                        throw new IllegalArgumentException(
                                "Unplanned writer registration: " + handle);
                    }
                    MethodInsnNode layoutCall = findLayout(sources, registration);
                    List<LayoutElement> elements = elements(sources, layoutCall);
                    int alignment =
                            elements.stream()
                                    .mapToInt(LayoutElement::unitBytes)
                                    .max()
                                    .orElseThrow();
                    LayoutElement last = elements.getLast();
                    int size = align(last.offset() + last.bytes(), alignment);
                    validateCoverage(writer, elements);
                    bindings.add(
                            new LayoutBinding(
                                    node.name,
                                    method.name,
                                    method.desc,
                                    method.instructions.indexOf(layoutCall),
                                    writer,
                                    elements,
                                    size));
                }
            }
        }
        return List.copyOf(bindings);
    }

    private static MethodInsnNode findLayout(MethodSources sources, MethodInsnNode registration) {
        AbstractInsnNode origin = sources.origin(sources.receiver(registration));
        Set<AbstractInsnNode> visited = new HashSet<>();
        while (origin instanceof MethodInsnNode call
                && call.owner.equals(BUILDER)
                && visited.add(call)) {
            if (call.name.equals("layout")) {
                AbstractInsnNode layout = sources.origin(sources.argument(call, 0));
                if (layout instanceof MethodInsnNode build
                        && build.owner.equals(LAYOUT_BUILDER)
                        && build.name.equals("build")) {
                    return build;
                }
                throw new IllegalArgumentException(
                        "Layout is not an inline LayoutBuilder expression");
            }
            origin = sources.origin(sources.receiver(call));
        }
        throw new IllegalArgumentException("Writer registration has no preceding inline layout");
    }

    public static List<MethodInsnNode> elementCalls(MethodSources sources, MethodInsnNode build) {
        List<MethodInsnNode> calls = new ArrayList<>();
        AbstractInsnNode origin = sources.origin(sources.receiver(build));
        Set<AbstractInsnNode> visited = new HashSet<>();
        while (origin instanceof MethodInsnNode call
                && call.owner.equals(LAYOUT_BUILDER)
                && visited.add(call)) {
            if (call.getOpcode() == Opcodes.INVOKESTATIC && call.name.equals("create")) {
                Collections.reverse(calls);
                return List.copyOf(calls);
            }
            if (!List.of("scalar", "vector", "matrix").contains(call.name)) {
                throw new IllegalArgumentException("Unsupported layout operation: " + call.name);
            }
            calls.add(call);
            origin = sources.origin(sources.receiver(call));
        }
        throw new IllegalArgumentException("Layout builder chain is not stateless and inline");
    }

    public static List<LayoutElement> elements(MethodSources sources, MethodInsnNode build) {
        List<LayoutElement> elements = new ArrayList<>();
        Set<String> names = new HashSet<>();
        int offset = 0;
        for (MethodInsnNode call : elementCalls(sources, build)) {
            Object nameValue = sources.literal(sources.argument(call, 0));
            Object representationValue = sources.literal(sources.argument(call, 1));
            if (!(nameValue instanceof String name)
                    || !(representationValue instanceof FieldInsnNode repr)
                    || !Set.of(
                                    NamespaceRemapper.EMBEDDED + "api/layout/FloatRepr",
                                    NamespaceRemapper.EMBEDDED + "api/layout/IntegerRepr",
                                    NamespaceRemapper.EMBEDDED + "api/layout/UnsignedIntegerRepr")
                            .contains(repr.owner)) {
                throw new IllegalArgumentException(
                        "Layout names and representations must be constants");
            }
            if (!names.add(name)) {
                throw new IllegalArgumentException("Duplicate layout element: " + name);
            }
            int dimensions = Type.getArgumentTypes(call.desc).length;
            int rows = dimensions >= 3 ? (Integer) sources.literal(sources.argument(call, 2)) : 1;
            int columns =
                    call.name.equals("matrix")
                            ? dimensions == 4
                                    ? (Integer) sources.literal(sources.argument(call, 3))
                                    : rows
                            : 1;
            if (rows < 1 || rows > 4 || columns < 1 || columns > 4) {
                throw new IllegalArgumentException("Invalid layout dimensions");
            }
            LayoutElement element =
                    new LayoutElement(call.name, name, repr.owner, repr.name, rows, columns, 0);
            element = element.at(align(offset, element.unitBytes()));
            elements.add(element);
            offset = element.offset() + element.bytes();
        }
        if (elements.isEmpty()) {
            throw new IllegalArgumentException("Empty instance layout");
        }
        return List.copyOf(elements);
    }

    public static void validateCoverage(WriterPlan writer, List<LayoutElement> elements) {
        if (!writer.convertible()) {
            throw new IllegalArgumentException(
                    "Writer is not fully analyzed: " + writer.location());
        }
        Set<FieldKey> matched = new HashSet<>();
        for (LayoutElement element : elements) {
            List<NativeField> members =
                    writer.fields().values().stream()
                            .filter(
                                    field ->
                                            field.offset() >= element.offset()
                                                    && field.offset()
                                                            < element.offset() + element.bytes())
                            .sorted(Comparator.comparingInt(NativeField::offset))
                            .toList();
            int offset = element.offset();
            for (NativeField field : members) {
                if (field.offset() != offset
                        || field.offset() + field.bytes() > element.offset() + element.bytes()) {
                    throw new IllegalArgumentException(
                            "Writer does not cover layout element "
                                    + element.name()
                                    + " contiguously: "
                                    + writer.location());
                }
                if (field.composite()
                        && (!element.operation().equals("matrix")
                                        && !element.operation().equals("vector")
                                || !element.representation().equals("FLOAT")
                                || field.bytes() != element.bytes())) {
                    throw new IllegalArgumentException(
                            "Object writer does not match layout representation: " + field.key());
                }
                matched.add(field.key());
                offset += field.bytes();
            }
            if (offset != element.offset() + element.bytes()) {
                throw new IllegalArgumentException(
                        "Writer omits bytes of layout element "
                                + element.name()
                                + ": "
                                + writer.location());
            }
        }
        if (!matched.equals(writer.fields().keySet())) {
            throw new IllegalArgumentException(
                    "Writer contains fields outside its declared layout: " + writer.location());
        }
    }

    public static int align(int offset, int alignment) {
        return (offset + alignment - 1) & -alignment;
    }
}
