package mov.movblock.bytecode;

import org.objectweb.asm.ClassReader;

import java.nio.charset.StandardCharsets;
import java.util.LinkedHashSet;
import java.util.Set;

/** Inspects symbolic references without parsing methods or allocating a class tree. */
public final class ConstantPool {
    private static final byte[] INTERNAL =
            NamespaceRemapper.EMBEDDED.getBytes(StandardCharsets.UTF_8);
    private static final byte[] BINARY =
            NamespaceRemapper.EMBEDDED.replace('/', '.').getBytes(StandardCharsets.UTF_8);
    private static final byte[] VANILLIN = EngineTakeover.VANILLIN.getBytes(StandardCharsets.UTF_8);
    private static final byte[] VANILLIN_BINARY =
            EngineTakeover.VANILLIN.replace('/', '.').getBytes(StandardCharsets.UTF_8);

    private ConstantPool() {}

    public static boolean referencesEngine(byte[] bytes) {
        ClassReader reader = new ClassReader(bytes);
        for (int index = 1; index < reader.getItemCount(); index++) {
            int offset = reader.getItem(index);
            if (offset == 0 || bytes[offset - 1] != 1) continue;
            int length = reader.readUnsignedShort(offset);
            if (contains(bytes, offset + 2, length, INTERNAL)
                    || contains(bytes, offset + 2, length, BINARY)
                    || contains(bytes, offset + 2, length, VANILLIN)
                    || contains(bytes, offset + 2, length, VANILLIN_BINARY)) return true;
        }
        return false;
    }

    public static Set<String> types(byte[] bytes) {
        ClassReader reader = new ClassReader(bytes);
        char[] buffer = new char[reader.getMaxStringLength()];
        Set<String> types = new LinkedHashSet<>();
        for (int index = 1; index < reader.getItemCount(); index++) {
            int offset = reader.getItem(index);
            if (offset == 0) continue;
            if (bytes[offset - 1] == 7) {
                String name = reader.readUTF8(offset, buffer);
                if (!name.startsWith("[")) types.add(name);
            } else if (bytes[offset - 1] == 12 || bytes[offset - 1] == 16) {
                String text =
                        reader.readUTF8(bytes[offset - 1] == 12 ? offset + 2 : offset, buffer);
                int start = 0;
                while ((start = text.indexOf('L', start)) >= 0) {
                    int end = text.indexOf(';', start);
                    if (end < 0) break;
                    String name = text.substring(start + 1, end);
                    if (name.indexOf('/') >= 0 && name.indexOf('(') < 0 && name.indexOf(':') < 0)
                        types.add(name);
                    start = end + 1;
                }
            }
        }
        return types;
    }

    private static boolean contains(byte[] bytes, int offset, int length, byte[] pattern) {
        outer:
        for (int end = offset + length - pattern.length; offset <= end; offset++) {
            for (int index = 0; index < pattern.length; index++) {
                if (bytes[offset + index] != pattern[index]) continue outer;
            }
            return true;
        }
        return false;
    }
}
