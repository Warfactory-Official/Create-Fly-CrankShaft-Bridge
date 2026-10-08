package mov.movblock.bytecode;

public record LayoutElement(
        String operation,
        String name,
        String representationOwner,
        String representation,
        int rows,
        int columns,
        int offset) {
    public int unitBytes() {
        return switch (representation) {
            case "BYTE", "UNSIGNED_BYTE", "NORMALIZED_BYTE", "NORMALIZED_UNSIGNED_BYTE" -> 1;
            case "SHORT", "UNSIGNED_SHORT", "NORMALIZED_SHORT", "NORMALIZED_UNSIGNED_SHORT" -> 2;
            case "INT", "UNSIGNED_INT", "NORMALIZED_INT", "NORMALIZED_UNSIGNED_INT", "FLOAT" -> 4;
            default ->
                    throw new IllegalArgumentException(
                            "Unsupported layout representation: "
                                    + representationOwner
                                    + '.'
                                    + representation);
        };
    }

    public int bytes() {
        return Math.multiplyExact(unitBytes(), Math.multiplyExact(rows, columns));
    }

    public LayoutElement at(int newOffset) {
        return new LayoutElement(
                operation, name, representationOwner, representation, rows, columns, newOffset);
    }
}
