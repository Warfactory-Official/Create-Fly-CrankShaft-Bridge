package mov.movblock.neoforge;

import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.ModContainer;
import net.neoforged.neoforgespi.language.IModInfo;
import net.neoforged.neoforgespi.language.IModLanguageLoader;
import net.neoforged.neoforgespi.language.ModFileScanData;

/** Retains the bundled renderer's metadata and assets while CrankShaft owns initialization. */
public final class InertFlywheelLanguageLoader implements IModLanguageLoader {
    static final String NAME = "create_crankshaft_bridge_flywheel";

    @Override
    public String name() {
        return NAME;
    }

    @Override
    public String version() {
        return "1";
    }

    @Override
    public ModContainer loadMod(IModInfo info, ModFileScanData scanData, ModuleLayer layer) {
        return new ModContainer(info) {
            @Override
            public IEventBus getEventBus() {
                return null;
            }
        };
    }
}
