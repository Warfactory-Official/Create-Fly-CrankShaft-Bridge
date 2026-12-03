package mov.movblock.bytecode;

import org.objectweb.asm.ClassReader;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.FieldNode;
import org.objectweb.asm.tree.MethodNode;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.Collections;
import java.util.Map;
import java.util.TreeMap;

public final class ClassIndex {
    private final Map<String, ClassNode> classes = new TreeMap<>();
    private final Map<String, String> origins = new TreeMap<>();
    private final Map<String, ClassNode> platformClasses = new TreeMap<>();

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

    public String resolveType(String name) {
        if (classes.containsKey(name)) return name;
        int nested = name.lastIndexOf('$');
        if (nested < 0) return null;
        String owner = resolveType(name.substring(0, nested));
        return owner == null ? null : memberType(owner, name.substring(nested + 1));
    }

    private String memberType(String owner, String name) {
        String nested = owner + '$' + name;
        if (classes.containsKey(nested)) return nested;
        ClassNode node = classes.get(owner);
        if (node == null) return null;
        if (node.superName != null) {
            String inherited = memberType(node.superName, name);
            if (inherited != null) return inherited;
        }
        for (String contract : node.interfaces) {
            String inherited = memberType(contract, name);
            if (inherited != null) return inherited;
        }
        return null;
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
