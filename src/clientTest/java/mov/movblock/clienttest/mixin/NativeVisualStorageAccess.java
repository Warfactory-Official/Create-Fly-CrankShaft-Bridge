package mov.movblock.clienttest.mixin;

import dev.engine_room.flywheel.api.visual.Visual;
import dev.engine_room.flywheel.impl.visualization.storage.Storage;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

import java.util.Map;

@Mixin(value = Storage.class, remap = false)
public interface NativeVisualStorageAccess {
    @Accessor("visuals")
    Map<?, Visual> createBridge$visuals();
}
