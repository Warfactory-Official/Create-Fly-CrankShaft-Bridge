package mov.movblock.resources;

import mov.movblock.bytecode.ClassIndex;

import java.io.IOException;
import java.nio.file.Path;
import java.util.Set;

/** Owns the native archive until its declared class modules have been indexed. */
public final class NativeInputs implements AutoCloseable {
    private final ArchiveInput input;
    private final Set<String> entries;
    private ClassIndex classes;

    public NativeInputs(Path target) throws IOException {
        this(new JarInput(target));
    }

    public NativeInputs(ArchiveInput input) {
        this.input = input;
        entries = input.entries();
    }

    public Set<String> entries() {
        return entries;
    }

    public synchronized ClassIndex classes() throws IOException {
        if (classes == null) {
            var indexed = new ClassIndex();
            try (input) {
                TargetInputs.read(indexed, input);
            }
            classes = indexed;
        }
        return classes;
    }

    @Override
    public void close() throws IOException {
        input.close();
    }
}
