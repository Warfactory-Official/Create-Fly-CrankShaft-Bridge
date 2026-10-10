package mov.movblock.bytecode;

import java.util.List;
import java.util.Map;

public final class MigrationPreparation {
    private Map<String, List<String>> clientBehaviourRelocations = Map.of();

    public Map<String, List<String>> clientBehaviourRelocations() {
        return clientBehaviourRelocations;
    }

    public ClassIndex prepare(ClassIndex original) {
        ClassIndex prepared = new ClassIndex();
        EngineTakeover takeover = new EngineTakeover();
        PlatformAdapters platform = new PlatformAdapters();
        GuiRendererRegistrations gui = new GuiRendererRegistrations();
        ClientBehaviourRelocation behaviours = new ClientBehaviourRelocation(original);
        clientBehaviourRelocations = behaviours.contracts();
        for (var entry : original.classes().entrySet()) {
            if (EngineTakeover.retired(entry.getKey())) {
                continue;
            }
            prepared.add(
                    platform.rewrite(
                            gui.rewrite(
                                    takeover.rewrite(behaviours.rewrite(entry.getValue())),
                                    original)),
                    original.origin(entry.getKey()));
        }
        return prepared;
    }
}
