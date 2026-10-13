package mov.movblock.bytecode;

import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.commons.ClassRemapper;
import org.objectweb.asm.commons.Remapper;
import org.objectweb.asm.commons.SignatureRemapper;
import org.objectweb.asm.signature.SignatureReader;
import org.objectweb.asm.signature.SignatureVisitor;
import org.objectweb.asm.signature.SignatureWriter;
import org.objectweb.asm.tree.ClassNode;

import java.util.ArrayDeque;
import java.util.Collections;
import java.util.Deque;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public final class NamespaceRemapper extends Remapper {
    public static final String EMBEDDED = "com/zurrtum/create/client/flywheel/";
    public static final String NATIVE = "dev/engine_room/flywheel/";
    public static final String INSTANCE = EMBEDDED + "lib/instance/AbstractInstance";
    public static final String ADAPTERS = "mov/movblock/compat/flywheel/";
    private static final Pattern DESCRIPTOR_TYPE = Pattern.compile("L([^;:()\\[\\]\\s]+);");
    private final Map<String, String> types;
    private final boolean reverseDepth;
    private static final Set<String> ADAPTED_NATIVE_LIBRARIES =
            Set.of(
                    "lib/util/RendererReloadCache",
                    "lib/util/ResourceReloadHolder",
                    "lib/util/LevelAttached");

    public static boolean adaptedNativeLibrary(String name) {
        if (!name.startsWith(EMBEDDED)) return false;
        String suffix = name.substring(EMBEDDED.length());
        int nested = suffix.indexOf('$');
        return ADAPTED_NATIVE_LIBRARIES.contains(nested < 0 ? suffix : suffix.substring(0, nested));
    }

    public NamespaceRemapper(Map<String, String> types) {
        this(types, true);
    }

    private NamespaceRemapper(Map<String, String> types, boolean reverseDepth) {
        super(Opcodes.ASM9);
        this.types = Collections.unmodifiableMap(new TreeMap<>(types));
        this.reverseDepth = reverseDepth;
    }

    public static NamespaceRemapper forMigration(ClassIndex source, ClassIndex target) {
        return forMigration(source, target, false);
    }

    public static NamespaceRemapper forMigration(
            ClassIndex source, ClassIndex target, boolean adapted) {
        Map<String, String> types = new TreeMap<>();
        for (String name : source.classes().keySet()) {
            if (name.equals(WriterAnalyzer.WRITER)) {
                types.put(name, "java/util/function/LongConsumer");
            } else if (name.equals(INSTANCE)
                    || adapted && adaptedNativeLibrary(name)
                    || name.equals(EMBEDDED + "lib/util/ResourceUtil")
                    || name.equals(EMBEDDED + "lib/instance/SimpleInstanceType")
                    || name.startsWith(EMBEDDED + "lib/instance/SimpleInstanceType$")) {
                String nativeType = NATIVE + name.substring(EMBEDDED.length());
                if (!target.classes().containsKey(nativeType)) {
                    throw new IllegalArgumentException(
                            "Missing native instance infrastructure: " + nativeType);
                }
                types.put(name, nativeType);
            } else if (EngineTakeover.nativeTaskImplementation(name)) {
                String suffix = name.substring(EMBEDDED.length());
                String nativeType =
                        NATIVE
                                + (suffix.equals("impl/task/ParallelTaskExecutor")
                                        ? "impl/task/ForkJoinPoolTaskExecutor"
                                        : suffix);
                if (!target.classes().containsKey(nativeType))
                    throw new IllegalArgumentException(
                            "Missing native task infrastructure: " + nativeType);
                types.put(name, nativeType);
            } else if (EngineTakeover.retainedImplementation(name)) {
                types.put(name, ADAPTERS + name.substring(EMBEDDED.length()));
            } else if (name.startsWith(EMBEDDED + "api/")) {
                String nativeType = NATIVE + name.substring(EMBEDDED.length());
                if (!name.endsWith("/package-info") && !target.classes().containsKey(nativeType)) {
                    throw new IllegalArgumentException("Missing native API type: " + nativeType);
                }
                types.put(name, nativeType);
            } else if (name.startsWith(EMBEDDED + "lib/")) {
                types.put(name, ADAPTERS + name.substring(EMBEDDED.length()));
            }
        }
        return new NamespaceRemapper(types, !adapted);
    }

    public boolean externalDefinition(String sourceName) {
        String mapped = map(sourceName);
        return sourceName.startsWith(NATIVE)
                || !mapped.equals(sourceName)
                        && (mapped.startsWith(NATIVE) || mapped.startsWith("java/"));
    }

    @Override
    public String mapMethodName(String owner, String name, String descriptor) {
        if (name.equals("flywheel$transformStack")
                && (owner.equals(EMBEDDED + "impl/extension/PoseStackExtension")
                        || owner.equals(EMBEDDED + "impl/mixin/PoseStackMixin")
                        || owner.equals(EngineTakeover.MIXINS + "PoseStackMixin"))) {
            return "createBridge$transformStack";
        }
        if (name.equals("writer")
                && (owner.equals(EMBEDDED + "api/instance/InstanceType")
                        || owner.equals(EMBEDDED + "lib/instance/SimpleInstanceType")
                        || owner.equals(EMBEDDED + "lib/instance/SimpleInstanceType$Builder"))
                && map(WriterAnalyzer.WRITER).equals("java/util/function/LongConsumer")) {
            return "seed";
        }
        return name;
    }

    @Override
    public String mapFieldName(String owner, String name, String descriptor) {
        if (reverseDepth
                && owner.equals(EMBEDDED + "api/material/DepthTest")
                && descriptor.equals('L' + owner + ';')
                && map(owner).equals(NATIVE + "api/material/DepthTest")) {
            // Create Fly names host comparisons directly; CrankShaft reverses conventional
            // comparisons for Minecraft's reversed-Z buffer.
            return switch (name) {
                case "LESS" -> "GREATER";
                case "LEQUAL" -> "GEQUAL";
                case "GREATER" -> "LESS";
                case "GEQUAL" -> "LEQUAL";
                default -> name;
            };
        }
        return (owner.equals(EngineTakeover.MIXINS + "PoseStackMixin")
                                || owner.equals(EMBEDDED + "impl/mixin/PoseStackMixin"))
                        && name.equals("flywheel$wrapper")
                ? "createBridge$poseStackWrapper"
                : name;
    }

    public Map<String, String> types() {
        return types;
    }

    @Override
    public String map(String internalName) {
        return types.getOrDefault(internalName, internalName);
    }

    @Override
    public String mapPackageName(String name) {
        return name.startsWith(EMBEDDED) ? ADAPTERS + name.substring(EMBEDDED.length()) : name;
    }

    @Override
    public String mapSignature(String signature, boolean typeSignature) {
        if (signature == null) {
            return null;
        }
        SignatureWriter writer = new SignatureWriter();
        SignatureRemapper visitor =
                new SignatureRemapper(writer, this) {
                    private final Deque<Boolean> erasedTypes = new ArrayDeque<>();

                    @Override
                    public void visitClassType(String name) {
                        erasedTypes.push(
                                name.equals(WriterAnalyzer.WRITER)
                                        && map(name).equals("java/util/function/LongConsumer"));
                        super.visitClassType(name);
                    }

                    @Override
                    public void visitTypeArgument() {
                        if (!erasedTypes.peek()) {
                            super.visitTypeArgument();
                        }
                    }

                    @Override
                    public SignatureVisitor visitTypeArgument(char wildcard) {
                        return erasedTypes.peek()
                                ? new SignatureVisitor(Opcodes.ASM9) {}
                                : super.visitTypeArgument(wildcard);
                    }

                    @Override
                    public void visitEnd() {
                        super.visitEnd();
                        erasedTypes.pop();
                    }
                };
        SignatureReader reader = new SignatureReader(signature);
        if (typeSignature) {
            reader.acceptType(visitor);
        } else {
            reader.accept(visitor);
        }
        return writer.toString();
    }

    @Override
    public Object mapValue(Object value) {
        return value instanceof String string ? mapText(string) : super.mapValue(value);
    }

    public String mapText(String text) {
        String direct = types.get(text);
        if (direct != null) {
            return direct;
        }
        String dotted = types.get(text.replace('.', '/'));
        if (dotted != null) {
            return dotted.replace('/', '.');
        }
        var matcher = DESCRIPTOR_TYPE.matcher(text);
        return matcher.replaceAll(
                result -> "L" + Matcher.quoteReplacement(map(result.group(1))) + ";");
    }

    public byte[] remap(byte[] input) {
        ClassWriter output = new ClassWriter(0);
        new ClassReader(input).accept(new ClassRemapper(output, this), 0);
        return output.toByteArray();
    }

    public ClassNode remap(ClassNode input) {
        ClassNode output = new ClassNode(Opcodes.ASM9);
        input.accept(new ClassRemapper(output, this));
        return output;
    }
}
