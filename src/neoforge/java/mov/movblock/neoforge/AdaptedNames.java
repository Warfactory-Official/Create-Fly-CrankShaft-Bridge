package mov.movblock.neoforge;

import mov.movblock.bytecode.EngineTakeover;
import mov.movblock.bytecode.NamespaceRemapper;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.commons.ClassRemapper;
import org.objectweb.asm.commons.Remapper;

/** Separates Adapted's input symbols from CrankShaft's identically named native API. */
final class AdaptedNames extends Remapper {
    static final AdaptedNames INSTANCE = new AdaptedNames();
    static final String ISOLATED = "dev/engine_room/create_flywheel/";
    static final AdaptedNames NATIVE_CONSUMER = new AdaptedNames(true);
    private final boolean nativeConsumer;
    private static final byte[] ISOLATED_TOKEN =
            "create_flywheel".getBytes(java.nio.charset.StandardCharsets.UTF_8);
    private static final byte[] NATIVE_TOKEN =
            NamespaceRemapper.NATIVE.getBytes(java.nio.charset.StandardCharsets.UTF_8);
    private static final byte[] NATIVE_BINARY =
            NamespaceRemapper.NATIVE
                    .replace('/', '.')
                    .getBytes(java.nio.charset.StandardCharsets.UTF_8);

    private AdaptedNames() {
        this(false);
    }

    private AdaptedNames(boolean nativeConsumer) {
        super(Opcodes.ASM9);
        this.nativeConsumer = nativeConsumer;
    }

    @Override
    public String map(String name) {
        if (name.startsWith(ISOLATED))
            return NamespaceRemapper.EMBEDDED + name.substring(ISOLATED.length());
        return !nativeConsumer && name.startsWith(NamespaceRemapper.NATIVE)
                ? NamespaceRemapper.EMBEDDED + name.substring(NamespaceRemapper.NATIVE.length())
                : name;
    }

    String text(String value) {
        String mapped =
                value.replace(ISOLATED, NamespaceRemapper.EMBEDDED)
                        .replace(
                                ISOLATED.replace('/', '.'),
                                NamespaceRemapper.EMBEDDED.replace('/', '.'));
        if (!nativeConsumer)
            mapped =
                    mapped.replace(NamespaceRemapper.NATIVE, NamespaceRemapper.EMBEDDED)
                            .replace(
                                    NamespaceRemapper.NATIVE.replace('/', '.'),
                                    NamespaceRemapper.EMBEDDED.replace('/', '.'));
        return mapped.equals("create_flywheel")
                ? "flywheel"
                : mapped.replace("create_flywheel:", "flywheel:");
    }

    static String resource(String name) {
        return name.startsWith("assets/create_flywheel/")
                ? "assets/flywheel/" + name.substring("assets/create_flywheel/".length())
                : name;
    }

    @Override
    public Object mapValue(Object value) {
        return value instanceof String string ? text(string) : super.mapValue(value);
    }

    byte[] normalize(byte[] bytes) {
        if (!referencesInputEngine(bytes)) return bytes;
        ClassWriter output = new ClassWriter(0);
        new ClassReader(bytes).accept(new ClassRemapper(output, this), 0);
        return output.toByteArray();
    }

    private boolean referencesInputEngine(byte[] bytes) {
        ClassReader reader = new ClassReader(bytes);
        for (int i = 1; i < reader.getItemCount(); i++) {
            int offset = reader.getItem(i);
            if (offset == 0 || bytes[offset - 1] != 1) continue;
            int length = reader.readUnsignedShort(offset);
            if (contains(bytes, offset + 2, length, ISOLATED_TOKEN)
                    || !nativeConsumer
                            && (contains(bytes, offset + 2, length, NATIVE_TOKEN)
                                    || contains(bytes, offset + 2, length, NATIVE_BINARY)))
                return true;
        }
        return false;
    }

    private static boolean contains(byte[] bytes, int offset, int length, byte[] token) {
        outer:
        for (int i = offset; i <= offset + length - token.length; i++) {
            for (int j = 0; j < token.length; j++) if (bytes[i + j] != token[j]) continue outer;
            return true;
        }
        return false;
    }

    static String exported(String entry) {
        if (!entry.endsWith(".class")) return entry;
        String name = entry.substring(0, entry.length() - 6);
        if (EngineTakeover.retired(name) || EngineTakeover.nativeTaskImplementation(name))
            return null;
        if (NamespaceRemapper.adaptedNativeLibrary(name)) return null;
        if (!name.startsWith(NamespaceRemapper.EMBEDDED)) return entry;
        String suffix = name.substring(NamespaceRemapper.EMBEDDED.length());
        if (suffix.startsWith("api/")
                || suffix.equals("lib/instance/AbstractInstance")
                || suffix.equals("lib/util/ResourceUtil")
                || suffix.startsWith("lib/instance/SimpleInstanceType")) return null;
        return NamespaceRemapper.ADAPTERS + suffix + ".class";
    }
}
