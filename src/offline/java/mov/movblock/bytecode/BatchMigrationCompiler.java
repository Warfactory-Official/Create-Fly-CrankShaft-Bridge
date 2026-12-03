package mov.movblock.bytecode;

import java.util.Collections;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.function.Function;

/** Emits every class in an offline migration using the shared per-class compiler. */
public final class BatchMigrationCompiler {
    private BatchMigrationCompiler() {}

    public static Map<String, byte[]> compile(
            ClassIndex classes, NormalizedLayouts layouts, NamespaceRemapper names) {
        var session = new InstanceMigrationCompiler().prepare(classes, layouts, names, Set.of());
        return compile(classes, names, session::compile);
    }

    public static Map<String, byte[]> compile(
            ClassIndex classes, NamespaceRemapper names, Function<String, byte[]> emitter) {
        Map<String, byte[]> result = new TreeMap<>();
        for (String name : classes.classes().keySet()) {
            if (names.externalDefinition(name)) continue;
            byte[] bytes = emitter.apply(name);
            String mapped = names.map(name);
            if (result.putIfAbsent(mapped, bytes) != null)
                throw new IllegalArgumentException("Two source classes map to " + mapped);
        }
        return Collections.unmodifiableMap(result);
    }
}
