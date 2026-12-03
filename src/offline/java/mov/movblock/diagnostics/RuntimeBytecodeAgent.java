package mov.movblock.diagnostics;

import java.io.IOException;
import java.lang.classfile.ClassFile;
import java.lang.instrument.ClassFileTransformer;
import java.lang.instrument.Instrumentation;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.CodeSource;
import java.security.MessageDigest;
import java.security.ProtectionDomain;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

/** Captures the bytes submitted to the JVM after Knot and Mixin transformations. */
public final class RuntimeBytecodeAgent implements ClassFileTransformer {
    private static final byte[] COMPAT = "mov/movblock/compat/".getBytes(StandardCharsets.UTF_8);
    private static final byte[] EARLY_CLIENT_BEHAVIOURS =
            "createBridge$installClientBehaviour".getBytes(StandardCharsets.UTF_8);
    private static final byte[] EARLY_CLIENT_FACTORY =
            "createBridge$earlyClientBehaviour".getBytes(StandardCharsets.UTF_8);
    private final Path output;
    private final ConcurrentHashMap<String, Dump> dumps = new ConcurrentHashMap<>();
    private final AtomicInteger errors = new AtomicInteger();

    private RuntimeBytecodeAgent(Path output) {
        this.output = output;
    }

    public static void premain(String arguments, Instrumentation instrumentation)
            throws IOException {
        Path output = Path.of(arguments).toAbsolutePath().normalize();
        Files.createDirectories(output.resolve("classes"));
        var agent = new RuntimeBytecodeAgent(output);
        instrumentation.addTransformer(agent);
        Runtime.getRuntime()
                .addShutdownHook(new Thread(agent::manifest, "RuntimeBytecodeManifest"));
        System.out.println("BRIDGE_RUNTIME_BYTECODE_DIRECTORY " + output);
    }

    @Override
    public byte[] transform(
            ClassLoader loader,
            String name,
            Class<?> redefined,
            ProtectionDomain domain,
            byte[] bytes) {
        if (loader == null
                || !loader.getClass()
                        .getName()
                        .equals("net.fabricmc.loader.impl.launch.knot.KnotClassLoader")) {
            return null;
        }
        try {
            // Generated classes may have neither a protection domain nor a code-source location.
            CodeSource codeSource = domain == null ? null : domain.getCodeSource();
            URL location = codeSource == null ? null : codeSource.getLocation();
            String source =
                    location == null ? "<generated>" : location.toExternalForm().replace('\\', '/');
            boolean migrated = source.contains("/.create-crankshaft-bridge/");
            boolean injected =
                    contains(bytes, COMPAT)
                            || contains(bytes, EARLY_CLIENT_BEHAVIOURS)
                            || contains(bytes, EARLY_CLIENT_FACTORY);
            if (!migrated && !injected) {
                return null;
            }
            if (name == null) {
                name = ClassFile.of().parse(bytes).thisClass().asInternalName();
            }
            if (name.startsWith("mov/movblock/") && !name.startsWith("mov/movblock/compat/")) {
                return null;
            }
            Path path = output.resolve("classes").resolve(name + ".class");
            Files.createDirectories(path.getParent());
            Files.write(path, bytes);
            String hash =
                    HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
            dumps.put(
                    name,
                    new Dump(name, hash, bytes.length, source, migrated ? "migrated" : "injected"));
        } catch (Exception exception) {
            failure(exception);
        }
        return null;
    }

    private void manifest() {
        try {
            var rows = new ArrayList<>(dumps.values());
            rows.sort(Comparator.comparing(Dump::name));
            StringBuilder text = new StringBuilder("class\tsha256\tbytes\tcode_source\tkind\n");
            for (Dump row : rows) {
                text.append(row.name())
                        .append('\t')
                        .append(row.hash())
                        .append('\t')
                        .append(row.bytes())
                        .append('\t')
                        .append(row.source())
                        .append('\t')
                        .append(row.kind())
                        .append('\n');
            }
            Files.writeString(output.resolve("manifest.tsv"), text, StandardCharsets.UTF_8);
            // Minecraft can close its logging streams before JVM shutdown hooks run.
            Files.writeString(
                    output.resolve("summary.properties"),
                    "classes=" + rows.size() + "\nerrors=" + errors.get() + "\n",
                    StandardCharsets.UTF_8);
            System.out.println("BRIDGE_RUNTIME_BYTECODE_CAPTURED " + rows.size());
        } catch (IOException exception) {
            failure(exception);
        }
    }

    private void failure(Exception exception) {
        errors.incrementAndGet();
        System.err.println("BRIDGE_RUNTIME_BYTECODE_ERROR " + exception);
        exception.printStackTrace(System.err);
    }

    private static boolean contains(byte[] bytes, byte[] pattern) {
        outer:
        for (int i = 0; i <= bytes.length - pattern.length; i++) {
            for (int j = 0; j < pattern.length; j++) {
                if (bytes[i + j] != pattern[j]) continue outer;
            }
            return true;
        }
        return false;
    }

    private record Dump(String name, String hash, int bytes, String source, String kind) {}
}
