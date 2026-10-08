package mov.movblock.resources;

import net.fabricmc.loader.api.FabricLoader;

import java.io.Reader;
import java.io.StringReader;
import java.lang.reflect.InvocationTargetException;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Uses Loader's pinned JSON reader through its defining loader, before game libraries are exposed.
 */
public final class MetadataJson {
    private MetadataJson() {}

    public static Object read(String json) {
        try {
            Class<?> type =
                    Class.forName(
                            "net.fabricmc.loader.impl.lib.gson.JsonReader",
                            true,
                            FabricLoader.class.getClassLoader());
            Object reader = type.getConstructor(Reader.class).newInstance(new StringReader(json));
            try {
                Object value = readValue(type, reader);
                if (!invoke(type, reader, "peek").toString().equals("END_DOCUMENT")) {
                    throw new IllegalArgumentException("Trailing JSON content");
                }
                return value;
            } finally {
                invoke(type, reader, "close");
            }
        } catch (ReflectiveOperationException exception) {
            throw failure(exception);
        }
    }

    private static Object readValue(Class<?> type, Object reader)
            throws ReflectiveOperationException {
        return switch (invoke(type, reader, "peek").toString()) {
            case "BEGIN_OBJECT" -> {
                invoke(type, reader, "beginObject");
                Map<String, Object> values = new LinkedHashMap<>();
                while ((Boolean) invoke(type, reader, "hasNext")) {
                    String name = (String) invoke(type, reader, "nextName");
                    if (values.containsKey(name)) {
                        throw new IllegalArgumentException("Duplicate JSON key: " + name);
                    }
                    values.put(name, readValue(type, reader));
                }
                invoke(type, reader, "endObject");
                yield values;
            }
            case "BEGIN_ARRAY" -> {
                invoke(type, reader, "beginArray");
                List<Object> values = new ArrayList<>();
                while ((Boolean) invoke(type, reader, "hasNext")) {
                    values.add(readValue(type, reader));
                }
                invoke(type, reader, "endArray");
                yield values;
            }
            case "STRING" -> invoke(type, reader, "nextString");
            case "NUMBER" -> new BigDecimal((String) invoke(type, reader, "nextString"));
            case "BOOLEAN" -> invoke(type, reader, "nextBoolean");
            case "NULL" -> {
                invoke(type, reader, "nextNull");
                yield null;
            }
            default -> throw new IllegalArgumentException("Unexpected JSON token");
        };
    }

    private static Object invoke(Class<?> type, Object reader, String method)
            throws ReflectiveOperationException {
        return type.getMethod(method).invoke(reader);
    }

    private static IllegalArgumentException failure(ReflectiveOperationException exception) {
        Throwable cause =
                exception instanceof InvocationTargetException invocation
                        ? invocation.getCause()
                        : exception;
        return new IllegalArgumentException("Cannot parse mod metadata", cause);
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
