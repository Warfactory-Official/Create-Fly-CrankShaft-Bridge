package mov.movblock.bytecode;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/**
 * Reorders layout elements and their field offsets together, keeping inherited fields at fixed
 * addresses.
 */
public record NormalizedLayouts(
        List<LayoutBinding> bindings, List<WriterPlan> writers, NativeStoragePlan storage) {
    public NormalizedLayouts {
        bindings = List.copyOf(bindings);
        writers = List.copyOf(writers);
    }

    public static NormalizedLayouts compile(ClassIndex classes, List<LayoutBinding> source) {
        if (source.isEmpty()) {
            throw new IllegalArgumentException("No registered layouts to normalize");
        }
        Map<FieldKey, Integer> firstOffsets = new TreeMap<>();
        for (LayoutBinding binding : source) {
            binding.writer()
                    .fields()
                    .forEach((key, field) -> firstOffsets.merge(key, field.offset(), Math::min));
        }
        List<LayoutBinding> result = new ArrayList<>();
        Map<String, WriterPlan> writers = new TreeMap<>();
        for (LayoutBinding binding : source) {
            List<LayoutElement> elements = new ArrayList<>(binding.elements());
            elements.sort(
                    Comparator.comparingInt(
                                    (LayoutElement element) ->
                                            headerRank(members(binding, element)))
                            .thenComparingInt(
                                    element -> depth(classes, owner(members(binding, element))))
                            .thenComparingInt(
                                    element ->
                                            members(binding, element).stream()
                                                    .mapToInt(f -> firstOffsets.get(f.key()))
                                                    .min()
                                                    .orElseThrow())
                            .thenComparing(
                                    element ->
                                            members(binding, element).stream()
                                                    .map(f -> f.key().toString())
                                                    .sorted()
                                                    .findFirst()
                                                    .orElseThrow()));
            List<LayoutElement> normalized = new ArrayList<>();
            Map<FieldKey, NativeField> fields = new TreeMap<>();
            int offset = 0;
            int alignment = 1;
            for (LayoutElement element : elements) {
                offset = LayoutAnalyzer.align(offset, element.unitBytes());
                LayoutElement moved = element.at(offset);
                normalized.add(moved);
                for (NativeField field : members(binding, element)) {
                    fields.put(field.key(), field.at(offset + field.offset() - element.offset()));
                }
                offset += element.bytes();
                alignment = Math.max(alignment, element.unitBytes());
            }
            int bytes = LayoutAnalyzer.align(offset, alignment);
            if (bytes > 256) {
                throw new IllegalArgumentException(
                        "Normalized layout exceeds CrankShaft's 256-byte limit: "
                                + binding.location());
            }
            WriterPlan original = binding.writer();
            WriterPlan writer =
                    new WriterPlan(
                            original.owner(),
                            original.name(),
                            original.descriptor(),
                            original.instanceType(),
                            fields,
                            bytes,
                            List.of());
            WriterPlan previous = writers.putIfAbsent(writer.location(), writer);
            if (previous != null
                    && (!previous.fields().equals(writer.fields()) || previous.extent() != bytes)) {
                throw new IllegalArgumentException(
                        "One writer is registered with incompatible normalized layouts: "
                                + writer.location());
            }
            LayoutAnalyzer.validateCoverage(writer, normalized);
            result.add(
                    new LayoutBinding(
                            binding.owner(),
                            binding.method(),
                            binding.descriptor(),
                            binding.layoutCall(),
                            writer,
                            normalized,
                            bytes));
        }
        NativeStoragePlan storage = NativeStoragePlan.compile(List.copyOf(writers.values()));
        for (LayoutBinding binding : result) {
            for (FieldKey key : storage.fields().keySet()) {
                if (classes.isSubclass(binding.writer().instanceType(), key.owner())
                        && !binding.writer().fields().containsKey(key)) {
                    throw new IllegalArgumentException(
                            "Subtype layout omits inherited native field "
                                    + key
                                    + ": "
                                    + binding.location());
                }
            }
        }
        return new NormalizedLayouts(result, List.copyOf(writers.values()), storage);
    }

    private static List<NativeField> members(LayoutBinding binding, LayoutElement element) {
        return binding.writer().fields().values().stream()
                .filter(
                        field ->
                                field.offset() >= element.offset()
                                        && field.offset() + field.bytes()
                                                <= element.offset() + element.bytes())
                .sorted(Comparator.comparingInt(NativeField::offset))
                .toList();
    }

    private static String owner(List<NativeField> fields) {
        Set<String> owners = new HashSet<>();
        fields.forEach(field -> owners.add(field.key().owner()));
        if (owners.size() != 1) {
            throw new IllegalArgumentException(
                    "One layout element spans multiple declaring classes: " + fields);
        }
        return owners.iterator().next();
    }

    private static int depth(ClassIndex classes, String name) {
        int depth = 0;
        while (classes.classes().containsKey(name)) {
            depth++;
            name = classes.classes().get(name).superName;
        }
        return depth;
    }

    private static int headerRank(List<NativeField> fields) {
        String colored = NamespaceRemapper.EMBEDDED + "lib/instance/ColoredLitInstance";
        String overlay = NamespaceRemapper.EMBEDDED + "lib/instance/ColoredLitOverlayInstance";
        if (fields.size() == 4
                && fields.stream()
                        .allMatch(
                                f ->
                                        f.key().owner().equals(colored)
                                                && Set.of("red", "green", "blue", "alpha")
                                                        .contains(f.key().name()))) {
            return 0;
        }
        if (fields.size() == 1
                && fields.getFirst().key().equals(new FieldKey(overlay, "overlay", "I"))) {
            return 1;
        }
        if (fields.size() == 1
                && fields.getFirst().key().equals(new FieldKey(colored, "light", "I"))) {
            return 2;
        }
        return 3;
    }
}
