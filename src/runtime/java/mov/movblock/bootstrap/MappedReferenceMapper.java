package mov.movblock.bootstrap;

import mov.movblock.resources.DemandMigration;
import org.spongepowered.asm.mixin.refmap.IClassReferenceMapper;
import org.spongepowered.asm.mixin.refmap.IReferenceMapper;

import java.io.IOException;
import java.io.UncheckedIOException;

/** Preserves the installed refmap and migrates the references it resolves. */
final class MappedReferenceMapper implements IReferenceMapper, IClassReferenceMapper {
    private final DemandMigration migration;
    private final IReferenceMapper original;

    MappedReferenceMapper(DemandMigration migration, IReferenceMapper original) {
        this.migration = migration;
        this.original = original;
    }

    @Override
    public boolean isDefault() {
        return original.isDefault();
    }

    @Override
    public String getResourceName() {
        return original.getResourceName();
    }

    @Override
    public String getStatus() {
        return original.getStatus();
    }

    @Override
    public String getContext() {
        return original.getContext();
    }

    @Override
    public void setContext(String context) {
        original.setContext(context);
    }

    @Override
    public String remap(String className, String reference) {
        return migrate(className, original.remap(className, reference));
    }

    @Override
    public String remapWithContext(String context, String className, String reference) {
        return migrate(className, original.remapWithContext(context, className, reference));
    }

    @Override
    public String remapClassName(String className, String inputClassName) {
        String remapped =
                original instanceof IClassReferenceMapper mapper
                        ? mapper.remapClassName(className, inputClassName)
                        : original.remap(className, inputClassName);
        return migrate(className, remapped);
    }

    @Override
    public String remapClassNameWithContext(
            String context, String className, String inputClassName) {
        String remapped =
                original instanceof IClassReferenceMapper mapper
                        ? mapper.remapClassNameWithContext(context, className, inputClassName)
                        : original.remapWithContext(context, className, inputClassName);
        return migrate(className, remapped);
    }

    private String migrate(String className, String reference) {
        try {
            return migration.remapReference(className, reference);
        } catch (IOException exception) {
            throw new UncheckedIOException(
                    "Cannot migrate Mixin reference from " + className + ": " + reference,
                    exception);
        }
    }
}
