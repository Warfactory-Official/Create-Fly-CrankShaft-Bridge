-optimizationpasses 3
-forceprocessing
-allowaccessmodification
-repackageclasses mov.movblock
-keepattributes Exceptions,NestHost,NestMembers,Record,SourceFile,LineNumberTable
-renamesourcefileattribute SourceFile

# Loader metadata and service files refer to these entrypoints by name.
-keep class mov.movblock.bootstrap.BridgeBootstrap { public *; }
-keep class mov.movblock.neoforge.NeoForgeBridge { public *; }
-keep class mov.movblock.neoforge.ReceiverVerifierProcessor { public *; }

# The migration compiler emits these names and members into foreign class files.
-keep class mov.movblock.runtime.** { *; }

-keepclassmembers enum * {
    public static **[] values();
    public static ** valueOf(java.lang.String);
}
