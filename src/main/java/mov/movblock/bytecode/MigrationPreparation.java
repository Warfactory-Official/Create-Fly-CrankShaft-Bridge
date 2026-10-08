package mov.movblock.bytecode;

public final class MigrationPreparation {
    public ClassIndex prepare(ClassIndex original) {
        ClassIndex prepared = new ClassIndex();
        EngineTakeover takeover = new EngineTakeover();
        PlatformAdapters platform = new PlatformAdapters();
        GuiRendererRegistrations gui = new GuiRendererRegistrations();
        for (var entry : original.classes().entrySet()) {
            if (EngineTakeover.retired(entry.getKey())) {
                continue;
            }
            prepared.add(
                    platform.rewrite(gui.rewrite(takeover.rewrite(entry.getValue()), original)),
                    original.origin(entry.getKey()));
        }
        return prepared;
    }
}
