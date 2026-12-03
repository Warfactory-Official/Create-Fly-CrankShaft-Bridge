package mov.movblock.bytecode;

public record NativeField(FieldKey key, int offset, String suffix, int bytes) {
    public NativeField {
        if (offset < 0 || bytes < 1 || offset > 256 - bytes) {
            throw new IllegalArgumentException(
                    "Native field exceeds CrankShaft's 256-byte instance limit: " + key);
        }
        String expected =
                switch (suffix) {
                    case "Byte" -> "B";
                    case "Short" -> "S";
                    case "Int" -> "I";
                    case "Packed2x16" -> "I";
                    case "Long" -> "J";
                    case "Float" -> "F";
                    case "Double" -> "D";
                    case "Quaternionf",
                            "Matrix3f",
                            "Matrix4f",
                            "Vector2f",
                            "Vector3f",
                            "Vector4f" ->
                            "Lorg/joml/" + suffix + ";";
                    default ->
                            throw new IllegalArgumentException(
                                    "Unsupported storage codec: " + suffix);
                };
        if (!key.descriptor().equals(expected)) {
            throw new IllegalArgumentException(
                    "Storage codec " + suffix + " does not match " + key);
        }
        int expectedBytes =
                switch (suffix) {
                    case "Byte" -> 1;
                    case "Short" -> 2;
                    case "Int", "Float", "Packed2x16" -> 4;
                    case "Long", "Double" -> 8;
                    case "Quaternionf", "Vector4f" -> 16;
                    case "Matrix3f" -> 36;
                    case "Matrix4f" -> 64;
                    case "Vector2f" -> 8;
                    case "Vector3f" -> 12;
                    default -> throw new AssertionError(suffix);
                };
        if (bytes != expectedBytes) {
            throw new IllegalArgumentException("Wrong storage width for " + key);
        }
    }

    public boolean composite() {
        return key.descriptor().startsWith("L");
    }

    public NativeField at(int newOffset) {
        return new NativeField(key, newOffset, suffix, bytes);
    }
}
