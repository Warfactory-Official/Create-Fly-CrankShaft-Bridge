package mov.movblock.cli;

import mov.movblock.audit.MigrationAudit;
import mov.movblock.audit.MigrationReport;
import mov.movblock.bytecode.ClassIndex;
import mov.movblock.bytecode.ClassInputs;
import mov.movblock.resources.GsonJsonReader;
import mov.movblock.resources.MetadataJson;
import mov.movblock.resources.NativeInputs;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

public final class AuditMain {
    public static void main(String[] arguments) throws Exception {
        var options = MigrationArguments.parse(arguments, "--report", "path");
        run(options.inputs(), options.target(), options.destination());
        // An audit can succeed with blockers; it has not attempted to migrate or launch the inputs.
    }

    static MigrationReport run(List<Path> inputs, Path target, Path report) throws Exception {
        MetadataJson.useReader(GsonJsonReader::new);
        ClassIndex source = new ClassIndex();
        for (Path input : inputs) {
            ClassInputs.read(source, input);
        }
        ClassIndex nativeClasses;
        try (var nativeInputs = new NativeInputs(target)) {
            nativeClasses = nativeInputs.classes();
        }
        var result = new MigrationAudit().run(source, nativeClasses);
        Path destination = report.toAbsolutePath();
        Files.createDirectories(destination.getParent());
        Files.writeString(destination, result.render(), StandardCharsets.UTF_8);
        System.out.println(result.summary());
        System.out.println("Discovery report: " + destination);
        return result;
    }
}
