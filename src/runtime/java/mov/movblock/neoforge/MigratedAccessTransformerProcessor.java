package mov.movblock.neoforge;

import mov.movblock.resources.DemandMigration;
import net.neoforged.accesstransformer.api.AccessTransformerEngine;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.fml.common.asm.AccessTransformerService;
import net.neoforged.fml.loading.FMLLoader;
import net.neoforged.neoforgespi.transformation.ClassProcessor;
import net.neoforged.neoforgespi.transformation.ClassProcessorIds;
import net.neoforged.neoforgespi.transformation.ProcessorName;

import java.io.IOException;
import java.io.StringReader;
import java.io.UncheckedIOException;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.VarHandle;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashSet;
import java.util.Set;

/** Registers access declarations whose class or member names change during migration. */
public final class MigratedAccessTransformerProcessor implements ClassProcessor {
    private static final VarHandle ENGINE;

    static {
        try {
            // FML's built-in service owns the engine containing every original declaration.
            ENGINE =
                    MethodHandles.privateLookupIn(
                                    AccessTransformerService.class, MethodHandles.lookup())
                            .findVarHandle(
                                    AccessTransformerService.class,
                                    "engine",
                                    AccessTransformerEngine.class);
        } catch (ReflectiveOperationException exception) {
            throw new ExceptionInInitializerError(exception);
        }
    }

    @Override
    public ProcessorName name() {
        return new ProcessorName("create_crankshaft_bridge", "access_transformers");
    }

    @Override
    public Set<ProcessorName> runsAfter() {
        // Registration finishes during linking, before any class transformation.
        return Set.of();
    }

    @Override
    public void link(LinkContext context) {
        if (FMLLoader.getCurrent().getDist() != Dist.CLIENT) return;
        try {
            var engine =
                    (AccessTransformerEngine)
                            ENGINE.get(
                                    context.processors()
                                            .get(ClassProcessorIds.ACCESS_TRANSFORMERS));
            var migration = NeoForgeBridge.migration();
            for (var input : NeoForgeBridge.selectedInputs()) register(engine, migration, input);
        } catch (IOException exception) {
            throw new UncheckedIOException(exception);
        }
    }

    static void register(
            AccessTransformerEngine engine, DemandMigration migration, NeoForgeInput input)
            throws IOException {
        var source = migration.source(input.path());
        for (String path : input.accessTransformers()) {
            Set<String> original = declarations(input.resources.get(path).readAllBytes());
            try (var stream = source.open(path)) {
                Set<String> migrated = declarations(stream.readAllBytes());
                migrated.removeAll(original);
                if (!migrated.isEmpty()) {
                    try (var reader = new StringReader(String.join("\n", migrated))) {
                        engine.loadAT(reader, input.path() + "!" + path);
                    }
                }
            }
        }
    }

    private static Set<String> declarations(byte[] bytes) {
        Set<String> declarations = new LinkedHashSet<>();
        for (String line : new String(bytes, StandardCharsets.UTF_8).split("\\R")) {
            String declaration = line.split("#", 2)[0].strip().replaceAll("\\s+", " ");
            if (!declaration.isEmpty()) declarations.add(declaration);
        }
        return declarations;
    }

    @Override
    public boolean handlesClass(SelectionContext context) {
        return false;
    }

    @Override
    public ComputeFlags processClass(TransformationContext context) {
        return ComputeFlags.NO_REWRITE;
    }
}
