package mov.movblock.bytecode;

import java.util.List;
import java.util.Map;

public record WriterPlan(
        String owner,
        String name,
        String descriptor,
        String instanceType,
        Map<FieldKey, NativeField> fields,
        int extent,
        List<String> blockers) {
    public WriterPlan {
        fields = Map.copyOf(fields);
        blockers = List.copyOf(blockers);
    }

    public boolean convertible() {
        return blockers.isEmpty();
    }

    public String location() {
        return owner + '.' + name + descriptor;
    }
}
