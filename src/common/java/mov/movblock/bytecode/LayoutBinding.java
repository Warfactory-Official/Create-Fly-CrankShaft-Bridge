package mov.movblock.bytecode;

import java.util.List;

public record LayoutBinding(
        String owner,
        String method,
        String descriptor,
        int layoutCall,
        WriterPlan writer,
        List<LayoutElement> elements,
        int byteSize) {
    public LayoutBinding {
        elements = List.copyOf(elements);
    }

    public String location() {
        return owner + '.' + method + descriptor + " instruction " + layoutCall;
    }
}
