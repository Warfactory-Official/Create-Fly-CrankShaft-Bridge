package mov.movblock.resources;

import java.io.Closeable;
import java.io.IOException;
import java.io.Reader;
import java.io.StringReader;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** Parses metadata through the JSON reader selected by the loader. */
public final class MetadataJson {
    private static volatile ReaderFactory readerFactory;

    public static void useReader(ReaderFactory factory) {
        readerFactory = factory;
    }

    private MetadataJson() {}

    public static Object read(String json) {
        try (Input reader = readerFactory.open(new StringReader(json))) {
            Object value = readValue(reader);
            if (!reader.peek().equals("END_DOCUMENT")) {
                throw new IllegalArgumentException("Trailing JSON content");
            }
            return value;
        } catch (IOException exception) {
            throw new IllegalArgumentException("Cannot parse mod metadata", exception);
        }
    }

    private static Object readValue(Input reader) throws IOException {
        return switch (reader.peek()) {
            case "BEGIN_OBJECT" -> {
                reader.beginObject();
                Map<String, Object> values = new LinkedHashMap<>();
                while (reader.hasNext()) {
                    String name = reader.nextName();
                    if (values.containsKey(name)) {
                        throw new IllegalArgumentException("Duplicate JSON key: " + name);
                    }
                    values.put(name, readValue(reader));
                }
                reader.endObject();
                yield values;
            }
            case "BEGIN_ARRAY" -> {
                reader.beginArray();
                List<Object> values = new ArrayList<>();
                while (reader.hasNext()) {
                    values.add(readValue(reader));
                }
                reader.endArray();
                yield values;
            }
            case "STRING" -> reader.nextString();
            case "NUMBER" -> new BigDecimal(reader.nextString());
            case "BOOLEAN" -> reader.nextBoolean();
            case "NULL" -> {
                reader.nextNull();
                yield null;
            }
            default -> throw new IllegalArgumentException("Unexpected JSON token");
        };
    }

    @FunctionalInterface
    public interface ReaderFactory {
        Input open(Reader reader) throws IOException;
    }

    public interface Input extends Closeable {
        String peek() throws IOException;

        void beginObject() throws IOException;

        void endObject() throws IOException;

        void beginArray() throws IOException;

        void endArray() throws IOException;

        boolean hasNext() throws IOException;

        String nextName() throws IOException;

        String nextString() throws IOException;

        boolean nextBoolean() throws IOException;

        void nextNull() throws IOException;
    }

    public static String write(Object value) {
        StringBuilder text = new StringBuilder();
        append(text, value);
        return text.toString();
    }

    private static void append(StringBuilder text, Object value) {
        if (value == null) {
            text.append("null");
        } else if (value instanceof String string) {
            quote(text, string);
        } else if (value instanceof Boolean
                || value instanceof BigDecimal
                || value instanceof Integer
                || value instanceof Long) {
            text.append(value);
        } else if (value instanceof Map<?, ?> object) {
            text.append('{');
            boolean first = true;
            for (var entry : object.entrySet()) {
                if (!first) {
                    text.append(',');
                }
                first = false;
                quote(text, (String) entry.getKey());
                text.append(':');
                append(text, entry.getValue());
            }
            text.append('}');
        } else if (value instanceof List<?> array) {
            text.append('[');
            for (int i = 0; i < array.size(); i++) {
                if (i != 0) {
                    text.append(',');
                }
                append(text, array.get(i));
            }
            text.append(']');
        } else {
            throw new IllegalArgumentException("Unsupported JSON value: " + value.getClass());
        }
    }

    private static void quote(StringBuilder text, String string) {
        text.append('"');
        for (int i = 0; i < string.length(); i++) {
            char character = string.charAt(i);
            switch (character) {
                case '"' -> text.append("\\\"");
                case '\\' -> text.append("\\\\");
                case '\n' -> text.append("\\n");
                case '\r' -> text.append("\\r");
                case '\t' -> text.append("\\t");
                default -> {
                    if (character < 32) {
                        text.append(String.format(Locale.ROOT, "\\u%04x", (int) character));
                    } else {
                        text.append(character);
                    }
                }
            }
        }
        text.append('"');
    }
}
