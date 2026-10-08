package mov.movblock.bytecode;

public record FieldKey(String owner, String name, String descriptor)
        implements Comparable<FieldKey> {
    @Override
    public int compareTo(FieldKey other) {
        return toString().compareTo(other.toString());
    }

    @Override
    public String toString() {
        return owner + '.' + name + ':' + descriptor;
    }
}
