package mov.movblock.audit;

import mov.movblock.bytecode.FieldKey;
import mov.movblock.bytecode.LayoutBinding;
import mov.movblock.bytecode.NativeField;
import mov.movblock.bytecode.WriterPlan;

import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

public record MigrationReport(
        int sourceClasses,
        Map<String, String> consumers,
        Map<String, String> typeMappings,
        List<WriterPlan> writers,
        Map<FieldKey, NativeField> nativeFields,
        List<LayoutBinding> normalizedLayouts,
        int objectClasses,
        List<String> blockers) {
    public MigrationReport {
        consumers = Collections.unmodifiableMap(new TreeMap<>(consumers));
        typeMappings = Collections.unmodifiableMap(new TreeMap<>(typeMappings));
        writers = List.copyOf(writers);
        nativeFields = Collections.unmodifiableMap(new TreeMap<>(nativeFields));
        normalizedLayouts = List.copyOf(normalizedLayouts);
        blockers = List.copyOf(blockers);
    }

    public String summary() {
        return consumers.size()
                + " consumer classes, "
                + typeMappings.size()
                + " type migrations, "
                + writers.size()
                + " writers ("
                + writers.stream().filter(WriterPlan::convertible).count()
                + " fully analyzed), "
                + nativeFields.size()
                + " native field mappings, "
                + normalizedLayouts.size()
                + " normalized layouts, "
                + objectClasses
                + " object-state classes rewritten, "
                + blockers.size()
                + " blockers";
    }

    public String render() {
        StringBuilder text = new StringBuilder("Create Fly -> CrankShaft migration audit\n");
        text.append(summary())
                .append("\nSource classes: ")
                .append(sourceClasses)
                .append(
                        "\nStatus: static migration audit; client startup and rendering are not verified by this report\n\nBlockers\n");
        blockers.forEach(blocker -> text.append("- ").append(blocker).append('\n'));
        text.append("\nWriters\n");
        writers.forEach(
                writer -> {
                    text.append(writer.convertible() ? "ANALYZED " : "BLOCKED ")
                            .append(writer.location())
                            .append('\n');
                    text.append("  instance: ")
                            .append(writer.instanceType())
                            .append("; field extent: ")
                            .append(writer.extent())
                            .append('\n');
                    writer.blockers()
                            .forEach(blocker -> text.append("  - ").append(blocker).append('\n'));
                });
        text.append(
                "\nNative field offsets (analysis is not proof that runtime mutation conversion is complete)\n");
        nativeFields.forEach(
                (key, value) ->
                        text.append(key)
                                .append(" -> +")
                                .append(value.offset())
                                .append(" (")
                                .append(value.suffix())
                                .append(")\n"));
        text.append("\nNormalized layouts\n");
        normalizedLayouts.forEach(
                layout -> {
                    text.append(layout.writer().instanceType())
                            .append(" (stride ")
                            .append(layout.byteSize())
                            .append(")\n");
                    layout.elements()
                            .forEach(
                                    element ->
                                            text.append("  ")
                                                    .append(element.name())
                                                    .append(" +")
                                                    .append(element.offset())
                                                    .append(" ")
                                                    .append(element.representation())
                                                    .append(" ")
                                                    .append(element.rows())
                                                    .append("x")
                                                    .append(element.columns())
                                                    .append('\n'));
                });
        text.append("\nConsumers\n");
        consumers.forEach(
                (name, origin) -> text.append(name).append(" <- ").append(origin).append('\n'));
        return text.toString();
    }
}
