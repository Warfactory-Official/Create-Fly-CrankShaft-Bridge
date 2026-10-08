package mov.movblock.cli;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/** Common input graph with a command-specific output flag. */
record MigrationArguments(List<Path> inputs, Path target, Path destination) {
    static MigrationArguments parse(
            String[] arguments, String destinationFlag, String destinationType) {
        List<Path> inputs = new ArrayList<>();
        Path target = null;
        Path destination = null;
        for (int index = 0; index < arguments.length; index++) {
            String flag = arguments[index];
            if (index + 1 == arguments.length) {
                throw new IllegalArgumentException("Missing value for " + flag);
            }
            Path value = Path.of(arguments[++index]);
            switch (flag) {
                case "--input" -> inputs.add(value);
                case "--target" -> target = value;
                default -> {
                    if (!flag.equals(destinationFlag)) {
                        throw new IllegalArgumentException("Unknown argument: " + flag);
                    }
                    destination = value;
                }
            }
        }
        if (inputs.isEmpty() || target == null || destination == null) {
            throw new IllegalArgumentException(
                    "Usage: --target <CrankShaft.jar> --input <CreateFly.jar> [--input <addon.jar>] "
                            + destinationFlag
                            + " <"
                            + destinationType
                            + ">");
        }
        return new MigrationArguments(List.copyOf(inputs), target, destination);
    }
}
