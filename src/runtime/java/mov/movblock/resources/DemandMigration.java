package mov.movblock.resources;

import mov.movblock.bytecode.ClassIndex;
import mov.movblock.bytecode.ConstantPool;
import mov.movblock.bytecode.EngineTakeover;
import mov.movblock.bytecode.FieldKey;
import mov.movblock.bytecode.GuiRendererRegistrations;
import mov.movblock.bytecode.InstanceMigrationCompiler;
import mov.movblock.bytecode.LayoutAnalyzer;
import mov.movblock.bytecode.MigrationPreparation;
import mov.movblock.bytecode.MixinFieldGuard;
import mov.movblock.bytecode.NamespaceRemapper;
import mov.movblock.bytecode.NativeField;
import mov.movblock.bytecode.NormalizedLayouts;
import mov.movblock.bytecode.ReadOnlyParameters;
import mov.movblock.bytecode.WriterAnalyzer;
import mov.movblock.runtime.BorrowedArguments;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.MethodInsnNode;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Predicate;

/** Plans storage by affected module and emits class bytes only when a consumer asks for them. */
public final class DemandMigration implements AutoCloseable {
    private final Map<Path, Source> sources = new LinkedHashMap<>();
    private final Map<String, Source> owners = new HashMap<>();
    private final Map<String, Boolean> affected = new HashMap<>();
    private final Set<String> visiting = new LinkedHashSet<>();
    private final Map<String, byte[]> emitted = new HashMap<>();
    private final Map<String, byte[]> mixins = new LinkedHashMap<>();
    private final Set<String> mixinTargets = new LinkedHashSet<>();
    private final Map<String, List<String>> declaredMixinTargets = new LinkedHashMap<>();
    private final Set<Source> planned = ConcurrentHashMap.newKeySet();
    private final ClassIndex original = new ClassIndex();
    private final Source create;
    private final NativeInputs nativeInputs;
    private final boolean retainHelperNames;
    private final Set<String> nativeResources;
    private ClassIndex nativeClasses;
    private InstanceMigrationCompiler.Session session;
    private GeneratedClassValidator validator;
    private ReadOnlyParameters receiverProofs;
    private ClassLoader classLoader;
    private Predicate<String> classDefined = name -> false;
    private Map<FieldKey, NativeField> storage = Map.of();
    private Map<String, String> names = Map.of();
    private Map<String, List<String>> clientBehaviourRelocations = Map.of();
    private RuntimeException planningFailure;

    public DemandMigration(List<Path> mods, Path create, Path target, boolean retainHelperNames)
            throws IOException {
        this(jars(mods), create, target, retainHelperNames);
    }

    private static Collection<MigrationInput> jars(List<Path> mods) throws IOException {
        List<MigrationInput> inputs = new ArrayList<>();
        try {
            for (Path path : mods) inputs.add(new JarInput(path));
            return inputs;
        } catch (IOException | RuntimeException failure) {
            for (MigrationInput input : inputs) {
                try {
                    input.close();
                } catch (IOException closing) {
                    failure.addSuppressed(closing);
                }
            }
            throw failure;
        }
    }

    public DemandMigration(Collection<? extends MigrationInput> mods, Path create, Path target)
            throws IOException {
        this(mods, create, target, false);
    }

    public DemandMigration(
            Collection<? extends MigrationInput> mods,
            Path create,
            Path target,
            boolean retainHelperNames)
            throws IOException {
        this.retainHelperNames = retainHelperNames;
        try {
            for (MigrationInput input : ScreenVariantInput.normalize(mods, create)) {
                Source source = new Source(input);
                sources.put(source.path, source);
                source.input.entries().stream()
                        .filter(
                                entry ->
                                        entry.endsWith(".class")
                                                && !entry.startsWith("META-INF/versions/"))
                        .forEach(
                                entry ->
                                        owners.putIfAbsent(
                                                entry.substring(0, entry.length() - 6), source));
            }
            this.create = sources.get(create.toAbsolutePath().normalize());
            // Mixin evidence must precede constructor invariant proofs. Refmaps are not opened
            // here.
            for (Source source : sources.values()) source.inspectMixins();
            nativeInputs = new NativeInputs(target);
            nativeResources = nativeInputs.entries();
        } catch (IOException | RuntimeException failure) {
            for (MigrationInput input : mods) {
                try {
                    input.close();
                } catch (IOException closing) {
                    failure.addSuppressed(closing);
                }
            }
            throw failure;
        }
    }

    public Map<Path, Source> sources() {
        return Map.copyOf(sources);
    }

    public Source source(Path path) {
        return sources.get(path.toAbsolutePath().normalize());
    }

    public Set<String> nativeResources() {
        return nativeResources;
    }

    public Set<String> ownedClassNames() {
        return Set.copyOf(owners.keySet());
    }

    public synchronized void beginTransforming() throws IOException {
        for (var entry : owners.entrySet()) {
            String name = entry.getKey();
            if (classDefined.test(name.replace('/', '.'))
                    && !emitted.containsKey(names.getOrDefault(name, name))
                    && (InstanceMigrationCompiler.requiresDefinitionRewrite(name)
                            || needsClass(entry.getValue().raw(name + ".class")))) {
                throw new IllegalStateException("Mod class loaded before migration: " + name);
            }
        }
    }

    public synchronized byte[] transformClass(String binaryName) throws IOException {
        String name = binaryName.replace('.', '/');
        String originalName =
                name.startsWith(NamespaceRemapper.ADAPTERS)
                        ? NamespaceRemapper.EMBEDDED
                                + name.substring(NamespaceRemapper.ADAPTERS.length())
                        : name;
        Source source = owners.get(originalName);
        if (source == null) return null;
        if (EngineTakeover.retiredMixin(originalName.replace('/', '.'))
                && source.declaredMixins.contains(originalName)) {
            return emitted.computeIfAbsent(
                    name,
                    _ -> {
                        var writer = new ClassWriter(0);
                        writer.visit(
                                Opcodes.V25,
                                Opcodes.ACC_PUBLIC | Opcodes.ACC_ABSTRACT,
                                name,
                                null,
                                "java/lang/Object",
                                null);
                        writer.visitAnnotation("Lorg/spongepowered/asm/mixin/Mixin;", false)
                                .visitEnd();
                        writer.visitEnd();
                        return writer.toByteArray();
                    });
        }
        return classBytes(source, name + ".class", true);
    }

    public synchronized String remapReference(String mixinClassName, String reference)
            throws IOException {
        Source source = owners.get(mixinClassName.replace('.', '/'));
        if (source == null) return reference;
        plan(source);
        return session.names().mapText(reference);
    }

    public void installReceiverVerifier(ClassLoader loader) {
        classLoader = loader;
        BorrowedArguments.installVerifier(this::verifyReceiver);
    }

    public void trackDefinedClasses(Predicate<String> tracker) {
        classDefined = tracker;
    }

    private synchronized boolean verifyReceiver(
            Class<?> actual, Class<?> declared, String operation) {
        String name = actual.getName().replace('.', '/');
        if (actual.getClassLoader() != classLoader || !emitted.containsKey(name)) return false;
        name = originalName(name);
        for (String target : mixinTargets) {
            if (session.classes().isSubclass(name, target)) return false;
        }
        boolean verified = false;
        for (String selector : operation.split("\n")) {
            int ownerEnd = selector.indexOf(';');
            String member = selector.substring(ownerEnd + 1);
            if (member.indexOf(':') >= 0) continue;
            int descriptor = member.indexOf('(');
            if (descriptor < 0) return false;
            String owner = originalName(selector.substring(1, ownerEnd));
            int argumentStart = member.indexOf('#', descriptor);
            if (argumentStart < 0) return false;
            String desc = member.substring(descriptor, argumentStart);
            int[] arguments =
                    Arrays.stream(member.substring(argumentStart + 1).split(","))
                            .mapToInt(Integer::parseInt)
                            .toArray();
            for (var mapping : names.entrySet()) {
                desc = desc.replace('L' + mapping.getValue() + ';', 'L' + mapping.getKey() + ';');
            }
            if (!receiverProofs.verifiesReceiver(
                    name,
                    new MethodInsnNode(
                            Opcodes.INVOKEVIRTUAL,
                            owner,
                            member.substring(0, descriptor),
                            desc,
                            false),
                    arguments)) return false;
            verified = true;
        }
        return verified;
    }

    private String originalName(String name) {
        if (name.startsWith(NamespaceRemapper.ADAPTERS))
            return NamespaceRemapper.EMBEDDED + name.substring(NamespaceRemapper.ADAPTERS.length());
        for (var mapping : names.entrySet())
            if (mapping.getValue().equals(name)) return mapping.getKey();
        return name;
    }

    private synchronized boolean affectedDefinition(String name) throws IOException {
        if (InstanceMigrationCompiler.requiresDefinitionRewrite(name)) return true;
        Boolean known = affected.get(name);
        if (known != null) return known;
        Source source = owners.get(name);
        if (source == null) return false;
        if (!visiting.add(name))
            throw new IllegalArgumentException("Cyclic mod hierarchy: " + name);
        try {
            byte[] bytes = source.raw(name + ".class");
            ClassReader reader = new ClassReader(bytes);
            boolean result =
                    ConstantPool.referencesEngine(bytes)
                            || reader.getSuperName() != null
                                    && affectedDefinition(reader.getSuperName());
            if (!result) {
                for (String contract : reader.getInterfaces()) {
                    if (affectedDefinition(contract)) {
                        result = true;
                        break;
                    }
                }
            }
            affected.put(name, result);
            return result;
        } finally {
            visiting.remove(name);
        }
    }

    private boolean needsClass(byte[] bytes) throws IOException {
        if (ConstantPool.referencesEngine(bytes)) return true;
        String self = new ClassReader(bytes).getClassName();
        for (String name : ConstantPool.types(bytes)) {
            if (name.equals(self)) continue;
            if (affectedDefinition(name)) return true;
        }
        return false;
    }

    private void include(Source source) throws IOException {
        if (!planned.add(source)) return;
        if (source.input.entries().stream()
                .anyMatch(
                        entry ->
                                entry.startsWith("META-INF/versions/")
                                        || entry.matches("META-INF/[^/]+\\.(SF|RSA|DSA|EC)")))
            throw new IllegalArgumentException(
                    "Signed or multi-release mod jars require explicit migration handling: "
                            + source.path);
        for (var entry :
                source.input.entries().stream()
                        .filter(
                                entry ->
                                        entry.endsWith(".class")
                                                && !entry.startsWith("META-INF/versions/"))
                        .toList()) {
            String name = entry.substring(0, entry.length() - 6);
            if (EngineTakeover.retired(name)) continue;
            byte[] bytes = source.raw(entry);
            if (classDefined.test(name.replace('/', '.'))
                    && !emitted.containsKey(names.getOrDefault(name, name))
                    && (needsClass(bytes)
                            || InstanceMigrationCompiler.requiresDefinitionRewrite(name)))
                throw new IllegalStateException("Mod class loaded before migration: " + name);
            if (original.classes().containsKey(name)
                    && !original.origin(name).equals(source.path + "!" + entry))
                throw new IllegalArgumentException("Duplicate demanded class: " + name);
            if (!original.classes().containsKey(name))
                original.add(bytes, source.path + "!" + entry);
            for (String dependency : ConstantPool.types(bytes)) {
                Source owner = owners.get(dependency);
                if (owner != null
                        && owner != source
                        && owner != create
                        && affectedDefinition(dependency)) include(owner);
            }
        }
    }

    private void plan(Source source) throws IOException {
        if (planningFailure != null) throw planningFailure;
        if (session != null && planned.contains(source)) return;
        try {
            include(create);
            Source viewer = owners.get(GuiRendererRegistrations.VIEWER);
            if (viewer != null) include(viewer);
            include(source);
            for (var entry : mixins.entrySet()) {
                if (!original.classes().containsKey(entry.getKey()))
                    original.add(
                            entry.getValue(),
                            owners.get(entry.getKey()).path + "!" + entry.getKey() + ".class");
            }
            if (nativeClasses == null) {
                nativeClasses = nativeInputs.classes();
            }
            MigrationPreparation preparation = new MigrationPreparation(create.input.adapted());
            ClassIndex prepared = preparation.prepare(original);
            NamespaceRemapper remapper =
                    NamespaceRemapper.forMigration(
                            prepared, nativeClasses, create.input.adapted(), retainHelperNames);
            Map<String, List<String>> relocations = preparation.clientBehaviourRelocations();
            Set<String> relocationOwners = new LinkedHashSet<>(clientBehaviourRelocations.keySet());
            relocationOwners.addAll(relocations.keySet());
            for (String owner : relocationOwners) {
                if (emitted.containsKey(remapper.map(owner))
                        && !Objects.equals(
                                clientBehaviourRelocations.get(owner), relocations.get(owner))) {
                    throw new IllegalArgumentException(
                            "Demanded module changes an emitted client-behaviour relocation: "
                                    + owner);
                }
            }
            var writers = new WriterAnalyzer(prepared).discover();
            var layouts =
                    NormalizedLayouts.compile(
                            prepared, new LayoutAnalyzer().discover(prepared, writers));
            if (layouts.writers().size() != writers.size())
                throw new IllegalArgumentException(
                        "Some analyzed writers have no supported inline layout registration");
            for (var entry : storage.entrySet()) {
                if (!entry.getValue().equals(layouts.storage().fields().get(entry.getKey())))
                    throw new IllegalArgumentException(
                            "Demanded module changes an established native layout: "
                                    + entry.getKey());
            }
            for (var entry : names.entrySet()) {
                if (!entry.getValue().equals(remapper.map(entry.getKey())))
                    throw new IllegalArgumentException(
                            "Demanded module changes an established class mapping: "
                                    + entry.getKey());
            }
            for (FieldKey field : layouts.storage().fields().keySet()) {
                if (!storage.containsKey(field) && emitted.containsKey(remapper.map(field.owner())))
                    throw new IllegalArgumentException(
                            "Demanded module adds native storage to an emitted class: " + field);
            }
            Set<String> unprovenTargets = new LinkedHashSet<>();
            declaredMixinTargets.forEach(
                    (name, targets) -> {
                        if (!prepared.classes().containsKey(name)) unprovenTargets.addAll(targets);
                    });
            session =
                    new InstanceMigrationCompiler()
                            .prepare(prepared, layouts, remapper, unprovenTargets);
            receiverProofs = new ReadOnlyParameters(prepared);
            storage = layouts.storage().fields();
            names = remapper.types();
            clientBehaviourRelocations = relocations;
            Set<String> available = new LinkedHashSet<>();
            ClassIndex hierarchy = new ClassIndex();
            for (ClassNode node : prepared.classes().values()) {
                if (remapper.externalDefinition(node.name)) continue;
                available.add(remapper.map(node.name));
                hierarchy.add(remapper.remap(node), "planned:" + node.name);
            }
            Set<String> retained = new LinkedHashSet<>();
            if (retainHelperNames) {
                remapper.types()
                        .forEach(
                                (from, to) -> {
                                    if (from.equals(to)) retained.add(from);
                                });
            }
            validator = new GeneratedClassValidator(nativeClasses, hierarchy, available, retained);
            for (Source item : sources.values()) item.resources = null;
        } catch (IOException | RuntimeException exception) {
            planningFailure =
                    new IllegalStateException(
                            "Cannot plan demanded mod: " + source.path, exception);
            System.getLogger(DemandMigration.class.getName())
                    .log(System.Logger.Level.ERROR, planningFailure.getMessage(), planningFailure);
            throw planningFailure;
        }
    }

    private synchronized byte[] classBytes(Source source, String requested, boolean transformedOnly)
            throws IOException {
        String name = requested.substring(0, requested.length() - 6);
        byte[] cached = emitted.get(name);
        if (cached != null) return cached;
        String originalName = name;
        if (name.startsWith(NamespaceRemapper.ADAPTERS))
            originalName =
                    NamespaceRemapper.EMBEDDED
                            + name.substring(NamespaceRemapper.ADAPTERS.length());
        if (EngineTakeover.retired(originalName))
            throw new IllegalArgumentException(
                    "Retired embedded definition requested: " + originalName);
        byte[] bytes = source.raw(originalName + ".class");
        if (!InstanceMigrationCompiler.requiresDefinitionRewrite(originalName)
                && !source.relevantClass(originalName, bytes))
            return transformedOnly ? null : bytes;
        plan(source);
        if (EngineTakeover.retired(originalName)
                || session.names().externalDefinition(originalName))
            throw new IllegalArgumentException(
                    "Retired embedded definition requested: " + originalName);
        String mapped = session.names().map(originalName);
        if (!mapped.equals(name))
            throw new IllegalArgumentException(
                    "Embedded definition must be requested under its migrated name: " + name);
        try {
            byte[] result = session.compile(originalName);
            validator.validate(Map.of(mapped, result));
            emitted.put(mapped, result);
            return result;
        } catch (RuntimeException failure) {
            System.getLogger(DemandMigration.class.getName())
                    .log(
                            System.Logger.Level.ERROR,
                            "Cannot migrate requested class: " + name + " from " + source.path,
                            failure);
            throw failure;
        }
    }

    @Override
    public void close() throws IOException {
        IOException failure = null;
        for (Source source : sources.values()) {
            try {
                source.input.close();
            } catch (IOException exception) {
                if (failure == null) failure = exception;
                else failure.addSuppressed(exception);
            }
        }
        try {
            nativeInputs.close();
        } catch (IOException exception) {
            if (failure == null) failure = exception;
            else failure.addSuppressed(exception);
        }
        if (failure != null) throw failure;
    }

    public final class Source {
        private final Path path;
        private final MigrationInput input;
        private final Map<String, ResourceMigration.Kind> declarations = new LinkedHashMap<>();
        private final Map<String, List<String>> configMixins = new LinkedHashMap<>();
        private final Set<String> declaredMixins = new LinkedHashSet<>();
        private final Map<String, String> refmaps = new LinkedHashMap<>();
        private final Map<String, Boolean> relevantConfigs = new HashMap<>();
        private final Map<String, Boolean> refmapConfigs = new HashMap<>();
        private final Map<String, Boolean> relevantClasses = new HashMap<>();
        private final Map<String, byte[]> rewrittenResources = new HashMap<>();
        private ResourceMigration resources;
        private AddonResources addonResources;

        private Source(MigrationInput input) {
            this.path = input.path().toAbsolutePath().normalize();
            this.input = input;
        }

        public Set<String> entries() {
            return input.entries();
        }

        public Map<String, Object> metadata() throws IOException {
            return input.metadata();
        }

        public byte[] rewriteResource(String name, byte[] bytes) {
            bytes = input.rewriteResource(name, bytes);
            if (addonResources.handles(name)) return addonResources.rewrite(name, bytes);
            return name.equals(ResourceMigration.GLOWING_VERTEX_SHADER)
                    ? ResourceMigration.rewriteGlowingShader(bytes)
                    : bytes;
        }

        @SuppressWarnings("unchecked")
        private void inspectMixins() throws IOException {
            Map<String, Object> metadata = input.metadata();
            addonResources = new AddonResources(metadata);
            for (String key : List.of("entrypoints", "languageAdapters")) {
                String declared = MetadataJson.write(metadata.get(key));
                if (declared.contains(NamespaceRemapper.EMBEDDED)
                        || declared.contains(NamespaceRemapper.EMBEDDED.replace('/', '.')))
                    throw new IllegalArgumentException(
                            "Relocated "
                                    + key
                                    + " requires updating already-parsed Loader metadata: "
                                    + path);
            }
            for (Object value : (List<?>) metadata.getOrDefault("mixins", List.of())) {
                if (value instanceof Map<?, ?> declaration
                        && "server".equals(declaration.get("environment"))) continue;
                String config =
                        value instanceof String string
                                ? string
                                : (String) ((Map<?, ?>) value).get("config");
                declare(config, ResourceMigration.Kind.MIXIN);
                Map<String, Object> contents =
                        (Map<String, Object>)
                                MetadataJson.read(new String(raw(config), StandardCharsets.UTF_8));
                String prefix = (String) contents.getOrDefault("package", "");
                List<String> declared = new ArrayList<>();
                for (String section : List.of("mixins", "client")) {
                    for (Object item : (List<?>) contents.getOrDefault(section, List.of())) {
                        String name =
                                (prefix.isEmpty() ? (String) item : prefix + '.' + item)
                                        .replace('.', '/');
                        declaredMixins.add(name);
                        if (EngineTakeover.retired(name)) continue;
                        declared.add(name);
                        byte[] bytes = raw(name + ".class");
                        ClassNode header = new ClassNode();
                        new ClassReader(bytes)
                                .accept(
                                        header,
                                        ClassReader.SKIP_CODE
                                                | ClassReader.SKIP_DEBUG
                                                | ClassReader.SKIP_FRAMES);
                        List<String> targets = MixinFieldGuard.targets(header);
                        mixinTargets.addAll(targets);
                        declaredMixinTargets.put(name, targets);
                        if (ConstantPool.types(bytes).stream()
                                .anyMatch(type -> type.startsWith("com/zurrtum/create/client/")))
                            mixins.put(name, bytes);
                    }
                }
                configMixins.put(config, List.copyOf(declared));
                Object refmap = contents.get("refmap");
                if (refmap != null) refmaps.put(config, (String) refmap);
            }
            for (String key : List.of("accessWidener", "classTweaker")) {
                Object path = metadata.get(key);
                if (path != null) declare((String) path, ResourceMigration.Kind.TWEAKER);
            }
            for (Object transformer :
                    (List<?>) metadata.getOrDefault("accessTransformers", List.of()))
                declare((String) transformer, ResourceMigration.Kind.TRANSFORMER);
        }

        private void declare(String path, ResourceMigration.Kind kind) {
            ResourceMigration.Kind previous = declarations.putIfAbsent(path, kind);
            if (previous != null && previous != kind)
                throw new IllegalArgumentException(
                        "Conflicting metadata resource formats: " + path);
        }

        private boolean relevant(String config) {
            synchronized (DemandMigration.this) {
                return relevantConfigs.computeIfAbsent(
                        config,
                        key -> {
                            try {
                                for (String name : configMixins.get(key)) {
                                    if (relevantClass(name, raw(name + ".class"))) return true;
                                }
                                return false;
                            } catch (IOException exception) {
                                throw new UncheckedIOException(exception);
                            }
                        });
            }
        }

        private boolean needsRefmap(String config) {
            synchronized (DemandMigration.this) {
                return refmapConfigs.computeIfAbsent(
                        config,
                        key -> {
                            try {
                                for (String name : configMixins.get(key))
                                    if (ConstantPool.referencesEngine(raw(name + ".class")))
                                        return true;
                                return false;
                            } catch (IOException exception) {
                                throw new UncheckedIOException(exception);
                            }
                        });
            }
        }

        private boolean relevantClass(String name, byte[] bytes) {
            return relevantClasses.computeIfAbsent(
                    name,
                    key -> {
                        try {
                            return needsClass(bytes);
                        } catch (IOException exception) {
                            throw new UncheckedIOException(exception);
                        }
                    });
        }

        private byte[] raw(String name) throws IOException {
            return input.read(name);
        }

        public boolean exists(String name) {
            if (name.startsWith(NamespaceRemapper.ADAPTERS))
                name =
                        NamespaceRemapper.EMBEDDED
                                + name.substring(NamespaceRemapper.ADAPTERS.length());
            return input.entries().contains(name) && visible(name);
        }

        public boolean visible(String name) {
            if (this != create && !planned.contains(this)) return true;
            return !name.startsWith("assets/vanillin/")
                    && !(name.startsWith("assets/flywheel/") && nativeResources.contains(name));
        }

        public InputStream open(String name) throws IOException {
            if (addonResources.handles(name))
                return new ByteArrayInputStream(addonResources.rewrite(name, raw(name)));
            if (name.endsWith(".class"))
                return new ByteArrayInputStream(classBytes(this, name, false));
            ResourceMigration.Kind kind = declarations.get(name);
            boolean refmap = false;
            for (var entry : refmaps.entrySet()) {
                if (entry.getValue().equals(name) && needsRefmap(entry.getKey())) {
                    refmap = true;
                    break;
                }
            }
            if (kind == null
                    && !refmap
                    && !name.equals("fabric.mod.json")
                    && !name.startsWith("META-INF/services/")
                    && !name.equals("assets/create/shaders/core/glowing_shader.vsh"))
                return input.open(name);
            byte[] bytes = raw(name);
            boolean migrate =
                    this == create
                            || planned.contains(this)
                            || refmap
                            || kind == ResourceMigration.Kind.MIXIN && relevant(name);
            if (!migrate) {
                String text = new String(bytes, StandardCharsets.UTF_8);
                migrate =
                        text.contains(NamespaceRemapper.EMBEDDED)
                                || text.contains(NamespaceRemapper.EMBEDDED.replace('/', '.'));
            }
            if (!migrate) return new ByteArrayInputStream(bytes);
            synchronized (DemandMigration.this) {
                plan(this);
                if (resources == null) {
                    Map<String, ResourceMigration.Kind> paths = new LinkedHashMap<>(declarations);
                    for (var entry : refmaps.entrySet()) {
                        if (needsRefmap(entry.getKey())
                                && input.entries().contains(entry.getValue())) {
                            ResourceMigration.Kind previous =
                                    paths.putIfAbsent(
                                            entry.getValue(), ResourceMigration.Kind.REFMAP);
                            if (previous != null && previous != ResourceMigration.Kind.REFMAP)
                                throw new IllegalArgumentException(
                                        "Conflicting metadata resource formats: "
                                                + entry.getValue());
                        }
                    }
                    resources = new ResourceMigration(session.names(), paths);
                }
                return new ByteArrayInputStream(
                        rewrittenResources.computeIfAbsent(
                                name, key -> resources.rewrite(key, bytes)));
            }
        }
    }
}
