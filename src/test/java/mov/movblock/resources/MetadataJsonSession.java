package mov.movblock.resources;

import mov.movblock.bootstrap.FabricJsonReader;
import org.junit.platform.launcher.LauncherSession;
import org.junit.platform.launcher.LauncherSessionListener;

public final class MetadataJsonSession implements LauncherSessionListener {
    @Override
    public void launcherSessionOpened(LauncherSession session) {
        MetadataJson.useReader(FabricJsonReader::new);
    }
}
