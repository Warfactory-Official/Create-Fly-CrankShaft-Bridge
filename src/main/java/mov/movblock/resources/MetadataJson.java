package mov.movblock.resources;

import java.io.Closeable;
import java.io.IOException;
import java.io.Reader;
import java.io.StringReader;
import java.lang.reflect.Constructor;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** Uses the launcher's JSON reader before game libraries are exposed. */
public final class MetadataJson {
    private static volatile ReaderMethods readerMethods;

    public static void useReader(Class<?> type) {
        try {
            readerMethods = new ReaderMethods(type);
        } catch (ReflectiveOperationException exception) {
            throw failure(exception);
        }
    }

    private MetadataJson() {}

    public static Object read(String json) {
        try {
            ReaderMethods methods = readerMethods;
            if (methods == null) {
                methods =
                        new ReaderMethods(
                                Class.forName(
                                        "net.fabricmc.loader.impl.lib.gson.JsonReader",
                                        true,
                                        MetadataJson.class.getClassLoader()));
                readerMethods = methods;
            }
            try (Closeable reader = methods.constructor.newInstance(new StringReader(json))) {
                Object value = readValue(methods, reader);
                if (!invoke(methods.peek, reader).toString().equals("END_DOCUMENT")) {
                    throw new IllegalArgumentException("Trailing JSON content");
                }
                return value;
            }
        } catch (IOException | ReflectiveOperationException exception) {
            throw failure(exception);
        }
    }

    private static Object readValue(ReaderMethods methods, Object reader)
            throws IOException, ReflectiveOperationException {
        return switch (invoke(methods.peek, reader).toString()) {
            case "BEGIN_OBJECT" -> {
                invoke(methods.beginObject, reader);
                Map<String, Object> values = new LinkedHashMap<>();
                while ((Boolean) invoke(methods.hasNext, reader)) {
                    String name = (String) invoke(methods.nextName, reader);
                    if (values.containsKey(name)) {
                        throw new IllegalArgumentException("Duplicate JSON key: " + name);
                    }
                    values.put(name, readValue(methods, reader));
                }
                invoke(methods.endObject, reader);
                yield values;
            }
            case "BEGIN_ARRAY" -> {
                invoke(methods.beginArray, reader);
                List<Object> values = new ArrayList<>();
                while ((Boolean) invoke(methods.hasNext, reader)) {
                    values.add(readValue(methods, reader));
                }
                invoke(methods.endArray, reader);
                yield values;
            }
            case "STRING" -> invoke(methods.nextString, reader);
            case "NUMBER" -> new BigDecimal((String) invoke(methods.nextString, reader));
            case "BOOLEAN" -> invoke(methods.nextBoolean, reader);
            case "NULL" -> {
                invoke(methods.nextNull, reader);
                yield null;
            }
            default -> throw new IllegalArgumentException("Unexpected JSON token");
        };
    }

    private static Object invoke(Method method, Object reader)
            throws IOException, ReflectiveOperationException {
        try {
            return method.invoke(reader);
        } catch (InvocationTargetException exception) {
            Throwable cause = exception.getCause();
            if (cause instanceof IOException failure) throw failure;
            if (cause instanceof RuntimeException failure) throw failure;
            if (cause instanceof Error failure) throw failure;
            throw exception;
        }
    }

    private static IllegalArgumentException failure(Exception exception) {
        Throwable cause =
                exception instanceof InvocationTargetException invocation
                        ? invocation.getCause()
                        : exception;
        if (cause != exception) {
            for (Throwable suppressed : exception.getSuppressed()) cause.addSuppressed(suppressed);
        }
        return new IllegalArgumentException("Cannot parse mod metadata", cause);
    }

    private record ReaderMethods(
            Constructor<? extends Closeable> constructor,
            Method peek,
            Method beginObject,
            Method endObject,
            Method beginArray,
            Method endArray,
            Method hasNext,
            Method nextName,
            Method nextString,
            Method nextBoolean,
            Method nextNull) {
        private ReaderMethods(Class<?> type) throws ReflectiveOperationException {
            this(
                    type.asSubclass(Closeable.class).getConstructor(Reader.class),
                    type.getMethod("peek"),
                    type.getMethod("beginObject"),
                    type.getMethod("endObject"),
                    type.getMethod("beginArray"),
                    type.getMethod("endArray"),
                    type.getMethod("hasNext"),
                    type.getMethod("nextName"),
                    type.getMethod("nextString"),
                    type.getMethod("nextBoolean"),
                    type.getMethod("nextNull"));
        }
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
