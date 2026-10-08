package mov.movblock.bytecode;

import org.objectweb.asm.ClassReader;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.FieldNode;
import org.objectweb.asm.tree.MethodNode;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Collections;
import java.util.Comparator;
import java.util.Map;
import java.util.TreeMap;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

public final class ClassIndex {
    private final Map<String, ClassNode> classes = new TreeMap<>();
    private final Map<String, String> origins = new TreeMap<>();
    private final Map<String, ClassNode> platformClasses = new TreeMap<>();

    public void read(Path source) throws IOException {
        if (Files.isDirectory(source)) {
            try (var files = Files.walk(source)) {
                for (Path file :
                        files.filter(path -> path.toString().endsWith(".class"))
                                .sorted()
                                .toList()) {
                    add(Files.readAllBytes(file), source + "!" + source.relativize(file));
                }
            }
        } else {
            try (ZipFile jar = new ZipFile(source.toFile())) {
                for (var entry :
                        jar.stream()
                                .filter(
                                        e ->
                                                e.getName().endsWith(".class")
                                                        && !e.getName()
                                                                .startsWith("META-INF/versions/"))
                                .sorted(Comparator.comparing(ZipEntry::getName))
                                .toList()) {
                    try (var stream = jar.getInputStream(entry)) {
                        add(stream.readAllBytes(), source + "!" + entry.getName());
                    }
                }
            }
        }
    }

    public void add(byte[] bytes, String origin) {
        ClassNode node = new ClassNode(Opcodes.ASM9);
        new ClassReader(bytes).accept(node, 0);
        add(node, origin);
    }

    public void add(ClassNode node, String origin) {
        String previous = origins.putIfAbsent(node.name, origin);
        if (previous != null) {
            throw new IllegalArgumentException(
                    "Duplicate class " + node.name + " in " + previous + " and " + origin);
        }
        classes.put(node.name, node);
    }

    public Map<String, ClassNode> classes() {
        return Collections.unmodifiableMap(classes);
    }

    public String origin(String name) {
        return origins.get(name);
    }

    public FieldKey resolveField(FieldKey key) {
        String owner = fieldOwner(key.owner(), key.name(), key.descriptor());
        return owner == null ? key : new FieldKey(owner, key.name(), key.descriptor());
    }

    private String fieldOwner(String owner, String name, String descriptor) {
        ClassNode node = lookup(owner);
        if (node == null) return null;
        for (FieldNode field : node.fields) {
            if (field.name.equals(name) && field.desc.equals(descriptor)) return owner;
        }
        for (String it : node.interfaces) {
            String resolved = fieldOwner(it, name, descriptor);
            if (resolved != null) return resolved;
        }
        return node.superName == null ? null : fieldOwner(node.superName, name, descriptor);
    }

    public boolean isSubclass(String name, String ancestor) {
        while (name != null) {
            if (name.equals(ancestor)) {
                return true;
            }
            ClassNode node = classes.get(name);
            if (node == null) {
                return false;
            }
            name = node.superName;
        }
        return false;
    }

    public boolean isNativeInstance(String name) {
        return isSubclass(name, NamespaceRemapper.INSTANCE)
                || isSubclass(name, NamespaceRemapper.NATIVE + "lib/instance/AbstractInstance");
    }

    public boolean hasMethod(String owner, String name, String descriptor) {
        return findMethod(owner, name, descriptor) != null;
    }

    public MethodNode findMethod(String owner, String name, String descriptor) {
        String declaring = methodOwner(owner, name, descriptor);
        if (declaring == null) return null;
        return lookup(declaring).methods.stream()
                .filter(method -> method.name.equals(name) && method.desc.equals(descriptor))
                .findFirst()
                .orElseThrow();
    }

    public String methodOwner(String owner, String name, String descriptor) {
        ClassNode node = lookup(owner);
        if (node == null) {
            return null;
        }
        for (var method : node.methods) {
            if (method.name.equals(name) && method.desc.equals(descriptor)) {
                return owner;
            }
        }
        if (name.equals("<init>") || name.equals("<clinit>")) return null;
        if (node.superName != null) {
            var parent = methodOwner(node.superName, name, descriptor);
            if (parent != null) {
                return parent;
            }
        }
        for (String it : node.interfaces) {
            var method = methodOwner(it, name, descriptor);
            if (method != null) {
                return method;
            }
        }
        return null;
    }

    public ClassNode lookup(String name) {
        ClassNode node = classes.get(name);
        if (node != null || !name.startsWith("java/") && !name.startsWith("javax/")) {
            return node;
        }
        node = platformClasses.get(name);
        if (node != null) {
            return node;
        }
        try (var stream = ClassLoader.getSystemResourceAsStream(name + ".class")) {
            if (stream == null) {
                return null;
            }
            node = new ClassNode(Opcodes.ASM9);
            new ClassReader(stream)
                    .accept(
                            node,
                            ClassReader.SKIP_CODE
                                    | ClassReader.SKIP_DEBUG
                                    | ClassReader.SKIP_FRAMES);
            platformClasses.put(name, node);
            return node;
        } catch (IOException exception) {
            throw new UncheckedIOException("Cannot read platform class " + name, exception);
        }
    }

    public boolean hasField(String owner, String name, String descriptor) {
        return findField(owner, name, descriptor) != null;
    }

    public FieldNode findField(String owner, String name, String descriptor) {
        FieldKey resolved = resolveField(new FieldKey(owner, name, descriptor));
        ClassNode node = lookup(resolved.owner());
        return node == null
                ? null
                : node.fields.stream()
                        .filter(f -> f.name.equals(name) && f.desc.equals(descriptor))
                        .findFirst()
                        .orElse(null);
    }
}
