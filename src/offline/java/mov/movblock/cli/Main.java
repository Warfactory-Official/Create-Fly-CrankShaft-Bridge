package mov.movblock.cli;

import java.util.Arrays;

/** Executable entrypoint for offline auditing and replacement-jar migration. */
public final class Main {
    private Main() {}

    public static void main(String[] arguments) throws Exception {
        if (arguments.length == 0 || arguments[0].equals("--help")) {
            System.out.println(
                    """
                    Usage:
                      java -jar <offline.jar> audit --target <CrankShaft.jar> --input <CreateFly.jar> [--input <addon.jar>] --report <path>
                      java -jar <offline.jar> migrate --target <CrankShaft.jar> --input <CreateFly.jar> [--input <addon.jar>] --output <directory>
                    """);
            return;
        }
        String[] options = Arrays.copyOfRange(arguments, 1, arguments.length);
        switch (arguments[0]) {
            case "audit" -> AuditMain.main(options);
            case "migrate" -> MigrateMain.main(options);
            default -> throw new IllegalArgumentException("Unknown command: " + arguments[0]);
        }
    }
}
