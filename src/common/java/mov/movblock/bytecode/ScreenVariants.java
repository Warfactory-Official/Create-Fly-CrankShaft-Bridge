package mov.movblock.bytecode;

import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.commons.ClassRemapper;
import org.objectweb.asm.commons.SimpleRemapper;
import org.objectweb.asm.tree.ClassNode;

import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.function.Function;
import java.util.function.Supplier;

/** Keeps addon-supplied screen variants separate from the host's public screen definitions. */
public final class ScreenVariants {
    private static final String SCREEN = "net/minecraft/client/gui/screens/Screen";

    public static Map<String, String> names(
            Set<String> own,
            Function<String, String> ownSuper,
            Set<String> host,
            Function<String, String> hostSuper,
            Supplier<String> module) {
        Set<String> roots = new HashSet<>();
        for (String name : own) {
            if (name.equals(SCREEN) || name.indexOf('$') >= 0 || !host.contains(name)) continue;
            if (screen(name, hostSuper)
                    && screen(
                            name,
                            type ->
                                    own.contains(type)
                                            ? ownSuper.apply(type)
                                            : hostSuper.apply(type))) roots.add(name);
        }
        if (roots.isEmpty()) return Map.of();
        String suffix = "$Bridge$" + module.get().replace("-", "$hyphen$");
        Map<String, String> names = new TreeMap<>();
        for (String root : roots) {
            names.put(root, root + suffix);
            for (String member : own)
                if (member.startsWith(root + '$'))
                    names.put(member, root + suffix + member.substring(root.length()));
        }
        return Map.copyOf(names);
    }

    private static boolean screen(String name, Function<String, String> superclass) {
        Set<String> visited = new HashSet<>();
        while (name != null) {
            if (name.equals(SCREEN)) return true;
            if (!visited.add(name))
                throw new IllegalArgumentException("Cyclic screen hierarchy: " + name);
            name = superclass.apply(name);
        }
        return false;
    }

    public static byte[] rewrite(byte[] bytes, Map<String, String> names) {
        if (names.isEmpty()) return bytes;
        ClassNode node = new ClassNode(Opcodes.ASM9);
        new ClassReader(bytes).accept(node, 0);
        PonderMenuScreens.rewrite(node, names);
        String root =
                node.name.contains("$")
                        ? node.name.substring(0, node.name.indexOf('$'))
                        : node.name;
        if (names.containsKey(root) && node.nestMembers != null)
            for (String member : node.nestMembers)
                if (!names.containsKey(member))
                    throw new IllegalArgumentException("Incomplete addon screen nest: " + member);
        ClassWriter output = new ClassWriter(0);
        node.accept(
                new ClassRemapper(
                        output,
                        new SimpleRemapper(names) {
                            @Override
                            public Object mapValue(Object value) {
                                if (!(value instanceof String text)) return super.mapValue(value);
                                String mapped = names.get(text.replace('.', '/'));
                                if (mapped != null)
                                    return text.indexOf('/') >= 0
                                            ? mapped
                                            : mapped.replace('/', '.');
                                for (var entry : names.entrySet())
                                    text =
                                            text.replace(
                                                    'L' + entry.getKey() + ';',
                                                    'L' + entry.getValue() + ';');
                                return text;
                            }
                        }));
        return output.toByteArray();
    }
}
