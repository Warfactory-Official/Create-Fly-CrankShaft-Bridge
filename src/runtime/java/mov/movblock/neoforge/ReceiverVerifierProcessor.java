package mov.movblock.neoforge;

import net.neoforged.api.distmarker.Dist;
import net.neoforged.fml.loading.FMLLoader;
import net.neoforged.neoforgespi.transformation.ClassProcessor;
import net.neoforged.neoforgespi.transformation.ClassProcessorIds;
import net.neoforged.neoforgespi.transformation.ProcessorName;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.tree.ClassNode;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.LinkedHashSet;
import java.util.Set;

/** Migrates original mod definitions and generates retained renderer helpers before Mixin. */
public final class ReceiverVerifierProcessor implements ClassProcessor {
    private boolean installed;
    private Set<String> classes = Set.of();

    @Override
    public ProcessorName name() {
        return new ProcessorName("create_crankshaft_bridge", "migration");
    }

    @Override
    public Set<ProcessorName> runsBefore() {
        return Set.of(ClassProcessorIds.ACCESS_TRANSFORMERS, ClassProcessorIds.MIXIN);
    }

    @Override
    public Set<ProcessorName> runsAfter() {
        // Emitted classes already contain frames and must precede Mixin's hierarchy capture.
        return Set.of();
    }

    @Override
    public Set<String> generatesPackages() {
        if (FMLLoader.getCurrent().getDist() != Dist.CLIENT) return Set.of();
        var owned = new LinkedHashSet<>(NeoForgeBridge.classNames());
        for (String name : NeoForgeBridge.migration().ownedClassNames()) {
            owned.add(name.replace('/', '.'));
        }
        classes = Set.copyOf(owned);
        return NeoForgeBridge.generatedPackages(classes);
    }

    @Override
    public boolean handlesClass(SelectionContext context) {
        return classes.contains(context.type().getClassName());
    }

    @Override
    public synchronized ComputeFlags processClass(TransformationContext context) {
        try {
            var migration = NeoForgeBridge.migration();
            if (!installed) {
                migration.installReceiverVerifier(FMLLoader.getCurrent().getCurrentClassLoader());
                installed = true;
            }
            byte[] bytes = migration.transformClass(context.type().getClassName());
            if (bytes == null) return ComputeFlags.NO_REWRITE;
            var rewritten = new ClassNode();
            new ClassReader(bytes).accept(rewritten, 0);
            replace(context.node(), rewritten);
            return ComputeFlags.SIMPLE_REWRITE;
        } catch (IOException exception) {
            throw new UncheckedIOException(exception);
        }
    }

    private static void replace(ClassNode target, ClassNode source) {
        target.version = source.version;
        target.access = source.access;
        target.name = source.name;
        target.signature = source.signature;
        target.superName = source.superName;
        target.interfaces = source.interfaces;
        target.sourceFile = source.sourceFile;
        target.sourceDebug = source.sourceDebug;
        target.module = source.module;
        target.outerClass = source.outerClass;
        target.outerMethod = source.outerMethod;
        target.outerMethodDesc = source.outerMethodDesc;
        target.visibleAnnotations = source.visibleAnnotations;
        target.invisibleAnnotations = source.invisibleAnnotations;
        target.visibleTypeAnnotations = source.visibleTypeAnnotations;
        target.invisibleTypeAnnotations = source.invisibleTypeAnnotations;
        target.attrs = source.attrs;
        target.innerClasses = source.innerClasses;
        target.nestHostClass = source.nestHostClass;
        target.nestMembers = source.nestMembers;
        target.permittedSubclasses = source.permittedSubclasses;
        target.recordComponents = source.recordComponents;
        target.fields = source.fields;
        target.methods = source.methods;
    }
}
