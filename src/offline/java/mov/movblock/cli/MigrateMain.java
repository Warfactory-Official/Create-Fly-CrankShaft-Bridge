package mov.movblock.cli;

import mov.movblock.resources.JarMigration;

public final class MigrateMain {
    public static void main(String[] arguments) throws Exception {
        var options = MigrationArguments.parse(arguments, "--output", "directory");
        var audit =
                AuditMain.run(
                        options.inputs(),
                        options.target(),
                        options.destination().resolve("migration-audit.txt"));
        if (!audit.blockers().isEmpty()) {
            throw new IllegalArgumentException(
                    "Migration has unresolved blockers: " + audit.blockers());
        }
        long started = System.nanoTime();
        var result =
                new JarMigration()
                        .compile(options.inputs(), options.target(), options.destination());
        System.out.println(
                "CREATE_BRIDGE_MIGRATION_MS " + ((System.nanoTime() - started) / 1_000_000));
        System.out.println(
                "Migrated "
                        + result.classes()
                        + " classes and "
                        + result.resources()
                        + " resources");
        result.replacements()
                .forEach((input, replacement) -> System.out.println(input + " -> " + replacement));
    }
}
