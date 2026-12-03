package mov.movblock.bytecode;

import java.util.List;
import java.util.Map;
import java.util.TreeMap;

public record NativeStoragePlan(Map<FieldKey, NativeField> fields) {
    public NativeStoragePlan {
        fields = Map.copyOf(fields);
    }

    public static NativeStoragePlan compile(List<WriterPlan> writers) {
        if (writers.isEmpty()) {
            throw new IllegalArgumentException("No instance writers to convert");
        }
        Map<FieldKey, NativeField> fields = new TreeMap<>();
        Map<FieldKey, String> locations = new TreeMap<>();
        for (WriterPlan writer : writers) {
            if (!writer.convertible()) {
                throw new IllegalArgumentException(
                        "Cannot convert " + writer.location() + ": " + writer.blockers());
            }
            for (NativeField field : writer.fields().values()) {
                NativeField previous = fields.putIfAbsent(field.key(), field);
                if (previous != null && !previous.equals(field)) {
                    throw new IllegalArgumentException(
                            "Field layout varies by instance type: "
                                    + field.key()
                                    + " in "
                                    + locations.get(field.key())
                                    + " and "
                                    + writer.location()
                                    + "; requires layout normalization or specialization");
                }
                locations.putIfAbsent(field.key(), writer.location());
            }
        }
        return new NativeStoragePlan(fields);
    }
}
