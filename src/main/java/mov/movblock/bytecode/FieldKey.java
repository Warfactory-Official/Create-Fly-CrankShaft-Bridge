package mov.movblock.bytecode;

public record FieldKey(String owner, String name, String descriptor)
        implements Comparable<FieldKey> {
    @Override
    public int compareTo(FieldKey other) {
        int compared = owner.compareTo(other.owner);
        if (compared == 0) compared = name.compareTo(other.name);
        if (compared == 0) compared = descriptor.compareTo(other.descriptor);
        return compared;
    }

    @Override
    public String toString() {
        return owner + '.' + name + ':' + descriptor;
    }
}
