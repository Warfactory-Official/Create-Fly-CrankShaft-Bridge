package mov.movblock.bootstrap;

import mov.movblock.resources.DemandMigration;
import org.spongepowered.asm.mixin.Mixins;
import org.spongepowered.asm.mixin.refmap.IReferenceMapper;
import org.spongepowered.asm.mixin.transformer.Config;

import java.lang.invoke.MethodHandle;
import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.function.Supplier;

/** Remaps resolved references after each config selects its original reference mapper. */
final class MixinRefmaps {
    private final DemandMigration migration;
    private final Field mapperField;
    private final MethodHandle mapperSetter;
    private final Supplier<Set<Config>> configurations;
    private final Set<Config> seen = new HashSet<>();
    private final List<Object> pending = new ArrayList<>();

    MixinRefmaps(DemandMigration migration) throws ReflectiveOperationException {
        this(migration, Mixins::getConfigs);
    }

    MixinRefmaps(DemandMigration migration, Supplier<Set<Config>> configurations)
            throws ReflectiveOperationException {
        this.migration = migration;
        this.configurations = configurations;
        Class.forName(MappedReferenceMapper.class.getName(), true, getClass().getClassLoader());
        mapperField =
                GameTransformerInstaller.field(
                        Class.forName(
                                "org.spongepowered.asm.mixin.transformer.MixinConfig",
                                false,
                                Config.class.getClassLoader()),
                        "refMapper");
        mapperSetter = GameTransformerInstaller.setter(mapperField);
    }

    void install() throws ReflectiveOperationException {
        for (Config config : configurations.get()) {
            if (seen.add(config)) pending.add(config.getConfig());
        }
        for (var iterator = pending.iterator(); iterator.hasNext(); ) {
            Object config = iterator.next();
            IReferenceMapper mapper = (IReferenceMapper) mapperField.get(config);
            if (mapper != null) {
                GameTransformerInstaller.write(
                        mapperSetter, config, new MappedReferenceMapper(migration, mapper));
                iterator.remove();
            }
        }
    }
}
