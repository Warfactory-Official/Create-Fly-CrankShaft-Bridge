package mov.movblock.resources;

import mov.movblock.bytecode.ScreenVariants;
import org.objectweb.asm.ClassReader;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

final class ScreenVariantInput implements MigrationInput {
    private final MigrationInput original;
    private final Map<String, String> sources;
    private final Set<String> entries;
    private final Map<String, String> names;
    private final Map<String, byte[]> classes = new HashMap<>();

    static Collection<MigrationInput> normalize(
            Collection<? extends MigrationInput> inputs, Path create) {
        MigrationInput host =
                inputs.stream()
                        .filter(
                                input ->
                                        input.path()
                                                .toAbsolutePath()
                                                .normalize()
                                                .equals(create.toAbsolutePath().normalize()))
                        .findFirst()
                        .orElseThrow();
        Set<String> hostTypes = types(host);
        Function<String, String> hostSuper = superclass(host, hostTypes);
        Collection<MigrationInput> result = new ArrayList<>();
        for (MigrationInput input : inputs) {
            if (input == host) {
                result.add(input);
                continue;
            }
            Set<String> own = types(input);
            Map<String, String> names =
                    ScreenVariants.names(
                            own,
                            superclass(input, own),
                            hostTypes,
                            hostSuper,
                            () -> {
                                try {
                                    return (String) input.metadata().get("id");
                                } catch (IOException failure) {
                                    throw new UncheckedIOException(failure);
                                }
                            });
            result.add(names.isEmpty() ? input : new ScreenVariantInput(input, names));
        }
        return result;
    }

    private static Set<String> types(MigrationInput input) {
        return input.entries().stream()
                .filter(name -> name.endsWith(".class"))
                .map(name -> name.substring(0, name.length() - 6))
                .collect(Collectors.toSet());
    }

    private static Function<String, String> superclass(MigrationInput input, Set<String> types) {
        Map<String, String> known = new HashMap<>();
        return name -> {
            if (!types.contains(name)) return null;
            if (known.containsKey(name)) return known.get(name);
            try {
                String parent = new ClassReader(input.read(name + ".class")).getSuperName();
                known.put(name, parent);
                return parent;
            } catch (IOException failure) {
                throw new UncheckedIOException(failure);
            }
        };
    }

    private ScreenVariantInput(MigrationInput original, Map<String, String> names) {
        this.original = original;
        this.names = names;
        Map<String, String> sources = new HashMap<>();
        Set<String> entries = new HashSet<>();
        for (String entry : original.entries()) {
            String destination =
                    entry.endsWith(".class")
                            ? names.getOrDefault(
                                            entry.substring(0, entry.length() - 6),
                                            entry.substring(0, entry.length() - 6))
                                    + ".class"
                            : entry;
            if (!entries.add(destination))
                throw new IllegalArgumentException(
                        "Conflicting addon screen variant: " + destination);
            sources.put(destination, entry);
        }
        this.sources = Map.copyOf(sources);
        this.entries = Set.copyOf(entries);
    }

    @Override
    public Path path() {
        return original.path();
    }

    @Override
    public Set<String> entries() {
        return entries;
    }

    @Override
    public boolean adapted() {
        return original.adapted();
    }

    @Override
    public Map<String, Object> metadata() throws IOException {
        return original.metadata();
    }

    @Override
    public byte[] rewriteResource(String name, byte[] bytes) {
        return original.rewriteResource(name, bytes);
    }

    @Override
    public void close() throws IOException {
        original.close();
    }

    @Override
    public InputStream open(String name) throws IOException {
        return name.endsWith(".class") ? MigrationInput.super.open(name) : original.open(name);
    }

    @Override
    public synchronized byte[] read(String name) throws IOException {
        if (!name.endsWith(".class")) return original.read(name);
        byte[] known = classes.get(name);
        if (known != null) return known;
        byte[] rewritten = ScreenVariants.rewrite(original.read(sources.get(name)), names);
        classes.put(name, rewritten);
        return rewritten;
    }
}
