package mov.movblock.bytecode;

import static mov.movblock.bytecode.Instructions.previous;

import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.Handle;
import org.objectweb.asm.Label;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.Type;
import org.objectweb.asm.tree.AbstractInsnNode;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.FieldInsnNode;
import org.objectweb.asm.tree.FieldNode;
import org.objectweb.asm.tree.FrameNode;
import org.objectweb.asm.tree.InsnList;
import org.objectweb.asm.tree.InsnNode;
import org.objectweb.asm.tree.InvokeDynamicInsnNode;
import org.objectweb.asm.tree.JumpInsnNode;
import org.objectweb.asm.tree.LabelNode;
import org.objectweb.asm.tree.LookupSwitchInsnNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;
import org.objectweb.asm.tree.TableSwitchInsnNode;
import org.objectweb.asm.tree.TryCatchBlockNode;
import org.objectweb.asm.tree.TypeInsnNode;
import org.objectweb.asm.tree.VarInsnNode;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/** Moves proven independent client-behaviour construction before early visual/render access. */
public final class ClientBehaviourRelocation {
    private static final String SMART =
            "com/zurrtum/create/foundation/blockEntity/SmartBlockEntity";
    private static final String BEHAVIOUR = "com/zurrtum/create/api/behaviour/BlockEntityBehaviour";
    private static final String KEY =
            "Lcom/zurrtum/create/foundation/blockEntity/behaviour/BehaviourType;";
    private static final String REGISTRATIONS =
            "com/zurrtum/create/client/AllBlockEntityBehaviours";
    private static final String SET_LEVEL = "(Lnet/minecraft/world/level/Level;)V";
    private static final String INSTALLED = "createBridge$earlyClientBehavioursInstalled";
    private static final String INSTALL = "createBridge$installClientBehaviour";
    private static final String TAKE = "createBridge$takeClientBehaviour";
    private static final String FACTORY = "createBridge$earlyClientBehaviour";
    private static final String ATTACH = "createBridge$installEarlyClientBehaviours";
    private static final String GET = "(" + KEY + ")L" + BEHAVIOUR + ";";

    private record Dependency(String blockEntity, FieldKey key) {}

    private record Registration(
            String owner,
            String method,
            String descriptor,
            int array,
            int store,
            int slot,
            FieldKey type,
            String blockEntity,
            FieldKey key,
            Handle factory) {}

    private final ClassIndex classes;
    private final ClientRegistrationTypes registrationTypes;
    private final Map<String, List<Registration>> installations = new TreeMap<>();
    private final Map<String, List<Registration>> factoryRewrites = new TreeMap<>();
    private final Map<String, List<String>> contracts = new TreeMap<>();
    private final Map<String, Boolean> renderers = new HashMap<>();
    private final Set<String> registrationHelpers = new HashSet<>();

    public static boolean requiresDefinitionRewrite(String name) {
        return name.equals(SMART) || name.equals(REGISTRATIONS);
    }

    public ClientBehaviourRelocation(ClassIndex classes) {
        this.classes = classes;
        registrationTypes = new ClientRegistrationTypes(classes);
        MethodNode add =
                classes.findMethod(
                        REGISTRATIONS,
                        "add",
                        "(Lnet/minecraft/world/level/block/entity/BlockEntityType;[Ljava/util/function/Function;)V");
        if (add != null) {
            byte[] reference = registrationBody(add);
            registrationHelpers.add(REGISTRATIONS + ".add" + add.desc);
            Set<String> mixinTargets = new HashSet<>();
            classes.classes()
                    .values()
                    .forEach(node -> mixinTargets.addAll(MixinFieldGuard.targets(node)));
            for (ClassNode node : classes.classes().values())
                for (MethodNode method : node.methods)
                    if ((method.access
                                            & (Opcodes.ACC_PRIVATE
                                                    | Opcodes.ACC_STATIC
                                                    | Opcodes.ACC_SYNCHRONIZED
                                                    | Opcodes.ACC_NATIVE
                                                    | Opcodes.ACC_ABSTRACT))
                                    == (Opcodes.ACC_PRIVATE | Opcodes.ACC_STATIC)
                            && method.desc.equals(add.desc)
                            && !mixinTargets.contains(node.name)
                            && method.tryCatchBlocks.isEmpty()
                            && Arrays.equals(reference, registrationBody(method)))
                        registrationHelpers.add(node.name + '.' + method.name + method.desc);
        }
        Set<Dependency> dependencies = new LinkedHashSet<>();
        for (ClassNode node : classes.classes().values()) {
            if (!renderer(node.name)) continue;
            for (MethodNode method : node.methods) {
                if (Arrays.stream(method.instructions.toArray())
                        .noneMatch(
                                i ->
                                        i instanceof MethodInsnNode call
                                                && call.name.equals("getBehaviour"))) continue;
                MethodSources sources = new MethodSources(node.name, method);
                for (AbstractInsnNode instruction : method.instructions) {
                    if (!(instruction instanceof MethodInsnNode get)
                            || !get.name.equals("getBehaviour")
                            || !get.desc.equals(GET)
                            || !classes.isSubclass(get.owner, SMART)) continue;
                    if (!unguardedUse(method, sources, get)) continue;
                    if (!SMART.equals(classes.methodOwner(get.owner, get.name, get.desc))) {
                        throw new IllegalArgumentException(
                                "Unproven early behaviour lookup override: " + get.owner);
                    }
                    AbstractInsnNode key = sources.origin(sources.argument(get, 0));
                    if (!(key instanceof FieldInsnNode field)
                            || field.getOpcode() != Opcodes.GETSTATIC) {
                        throw new IllegalArgumentException(
                                "Nonconstant early behaviour key in "
                                        + node.name
                                        + '.'
                                        + method.name);
                    }
                    dependencies.add(
                            new Dependency(
                                    get.owner, new FieldKey(field.owner, field.name, field.desc)));
                }
            }
        }
        if (dependencies.isEmpty()) return;
        List<Registration> registered = registrations();
        Set<FieldKey> clientKeys = new HashSet<>();
        registered.forEach(registration -> clientKeys.add(registration.key()));
        ClientBehaviourConstruction proof = new ClientBehaviourConstruction(classes);
        for (Dependency dependency : dependencies) {
            List<Registration> matches =
                    registered.stream()
                            .filter(
                                    registration ->
                                            registration.key().equals(dependency.key())
                                                    && classes.isSubclass(
                                                            registration.blockEntity(),
                                                            dependency.blockEntity()))
                            .toList();
            // Constructor/common and deferred-NBT behaviours are outside the client registry.
            if (matches.isEmpty()) {
                if (clientKeys.contains(dependency.key()))
                    throw new IllegalArgumentException(
                            "No fixed client registration for early behaviour access: "
                                    + dependency);
                continue;
            }
            for (Registration registration : matches) {
                List<Registration> plan =
                        installations.computeIfAbsent(
                                registration.blockEntity(), k -> new ArrayList<>());
                if (plan.contains(registration)) continue;
                if (plan.stream().anyMatch(r -> r.key().equals(registration.key()))) {
                    throw new IllegalArgumentException(
                            "Conflicting early client behaviours for " + dependency);
                }
                verifyBlockEntityType(registration);
                verifyRegistration(registration);
                if (registration.factory().getTag() != Opcodes.H_NEWINVOKESPECIAL
                        || Type.getArgumentTypes(registration.factory().getDesc()).length != 1
                        || !classes.isSubclass(registration.factory().getOwner(), BEHAVIOUR)
                        || Type.getArgumentTypes(registration.factory().getDesc())[0].getSort()
                                != Type.OBJECT
                        || !classes.isSubclass(
                                registration.blockEntity(),
                                Type.getArgumentTypes(registration.factory().getDesc())[0]
                                        .getInternalName())) {
                    throw new IllegalArgumentException(
                            "Early client behaviour requires a direct constructor factory: "
                                    + registration.factory());
                }
                try {
                    proof.verify(
                            registration.factory().getOwner(), registration.factory().getDesc());
                } catch (IllegalArgumentException failure) {
                    throw new IllegalArgumentException(
                            "Unsafe early client behaviour for "
                                    + registration.blockEntity()
                                    + ": "
                                    + registration.factory()
                                    + ": "
                                    + failure.getMessage(),
                            failure);
                }
                plan.add(registration);
                factoryRewrites
                        .computeIfAbsent(registration.owner(), k -> new ArrayList<>())
                        .add(registration);
            }
        }
        installations.forEach(
                (owner, plan) -> {
                    plan.sort(Comparator.comparing(r -> r.key().toString()));
                    contracts.put(
                            owner,
                            plan.stream()
                                    .map(r -> r.type() + " " + r.key() + " " + r.factory())
                                    .toList());
                });
        if (!installations.isEmpty()) verifyRegistryConsumers();
        factoryRewrites.forEach(
                (owner, plan) ->
                        contracts.put(
                                owner,
                                plan.stream()
                                        .map(
                                                r ->
                                                        r.method()
                                                                + r.descriptor()
                                                                + " "
                                                                + r.store()
                                                                + " "
                                                                + r.factory())
                                        .sorted()
                                        .toList()));
    }

    public Map<String, List<String>> contracts() {
        return Map.copyOf(contracts);
    }

    private static byte[] registrationBody(MethodNode method) {
        ClassWriter writer = new ClassWriter(0);
        writer.visit(
                Opcodes.V25, Opcodes.ACC_PUBLIC, "RegistryHelper", null, "java/lang/Object", null);
        MethodVisitor visitor =
                writer.visitMethod(Opcodes.ACC_STATIC, "add", method.desc, null, null);
        visitor.visitCode();
        method.instructions.accept(
                new MethodVisitor(Opcodes.ASM9, visitor) {
                    @Override
                    public void visitLineNumber(int line, Label start) {}

                    @Override
                    public void visitFrame(
                            int type, int numLocal, Object[] local, int numStack, Object[] stack) {}
                });
        visitor.visitMaxs(0, 0);
        visitor.visitEnd();
        writer.visitEnd();
        return writer.toByteArray();
    }

    private boolean registrationHelper(MethodInsnNode call) {
        return call.getOpcode() == Opcodes.INVOKESTATIC
                && registrationHelpers.contains(call.owner + '.' + call.name + call.desc);
    }

    private void verifyRegistryConsumers() {
        for (ClassNode node : classes.classes().values())
            for (MethodNode method : node.methods) {
                MethodSources sources = null;
                for (AbstractInsnNode instruction : method.instructions) {
                    if (instruction instanceof MethodInsnNode call
                            && (call.owner.equals(BEHAVIOUR) && call.name.equals("addClient")
                                    || registrationHelper(call)
                                            && !call.owner.equals(REGISTRATIONS))) {
                        if (sources == null) sources = new MethodSources(node.name, method);
                        verifyAdditionalRegistration(node.name, method, sources, call);
                    }
                    if (!(instruction instanceof FieldInsnNode field)
                            || field.getOpcode() != Opcodes.GETSTATIC
                            || !field.name.equals("CLIENT_REGISTRY")) continue;
                    FieldKey key =
                            classes.resolveField(new FieldKey(field.owner, field.name, field.desc));
                    if (!key.owner().equals(BEHAVIOUR)) continue;
                    if (node.name.equals(SMART) && method.name.equals("initialize")
                            || node.name.equals(BEHAVIOUR) && method.name.equals("addClient")
                            || registrationHelpers.contains(
                                    node.name + '.' + method.name + method.desc)) continue;
                    if (sources == null) sources = new MethodSources(node.name, method);
                    for (AbstractInsnNode use : method.instructions) {
                        if (use instanceof MethodInsnNode call) {
                            if (call.getOpcode() != Opcodes.INVOKESTATIC
                                    && sources.origins(sources.receiver(call)).contains(field)) {
                                if (!call.owner.equals(
                                                "com/zurrtum/create/api/registry/SimpleRegistry$Multi")
                                        || !call.name.equals("add")) {
                                    throw new IllegalArgumentException(
                                            "Unproven client registry consumer during relocation: "
                                                    + node.name
                                                    + '.'
                                                    + method.name);
                                }
                                verifyAdditionalRegistration(node.name, method, sources, call);
                            }
                            for (int argument = 0;
                                    argument < Type.getArgumentTypes(call.desc).length;
                                    argument++) {
                                if (sources.origins(sources.argument(call, argument))
                                        .contains(field)) {
                                    throw new IllegalArgumentException(
                                            "Escaping client registry during relocation: "
                                                    + node.name
                                                    + '.'
                                                    + method.name);
                                }
                            }
                        } else if (use.getOpcode() == Opcodes.PUTSTATIC
                                || use.getOpcode() == Opcodes.PUTFIELD
                                || use.getOpcode() == Opcodes.AASTORE
                                || use.getOpcode() == Opcodes.ARETURN) {
                            var frame = sources.before(use);
                            if (sources.origins(frame.getStack(frame.getStackSize() - 1))
                                    .contains(field)) {
                                throw new IllegalArgumentException(
                                        "Escaping client registry during relocation: "
                                                + node.name
                                                + '.'
                                                + method.name);
                            }
                        }
                    }
                }
            }
    }

    private void verifyAdditionalRegistration(
            String owner, MethodNode method, MethodSources sources, MethodInsnNode call) {
        List<Registration> affected = new ArrayList<>();
        for (FieldKey type :
                registrationTypes.fields(owner, method, sources, sources.argument(call, 0))) {
            String entity = registrationTypes.entity(type);
            if (entity == null)
                throw new IllegalArgumentException(
                        "Unknown additional client registration type during relocation: " + owner);
            installations.forEach(
                    (blockEntity, registrations) -> {
                        if (classes.isSubclass(entity, blockEntity)
                                || classes.isSubclass(blockEntity, entity))
                            affected.addAll(registrations);
                    });
        }
        if (affected.isEmpty()) return;
        AbstractInsnNode factory = sources.origin(sources.argument(call, 1));
        if (registrationHelper(call)) {
            if (!(factory instanceof TypeInsnNode array) || array.getOpcode() != Opcodes.ANEWARRAY)
                throw new IllegalArgumentException(
                        "Unproven additional client factory array: " + owner);
            for (AbstractInsnNode store : method.instructions) {
                if (store.getOpcode() != Opcodes.AASTORE) continue;
                var frame = sources.before(store);
                if (sources.origin(frame.getStack(frame.getStackSize() - 3)) != array) continue;
                if (affected.stream()
                        .anyMatch(
                                entry ->
                                        entry.owner().equals(owner)
                                                && entry.method().equals(method.name)
                                                && entry.descriptor().equals(method.desc)
                                                && entry.store()
                                                        == method.instructions.indexOf(store)))
                    continue;
                verifyAdditionalFactory(
                        owner, sources.origin(frame.getStack(frame.getStackSize() - 1)), affected);
            }
            return;
        }
        verifyAdditionalFactory(owner, factory, affected);
    }

    private void verifyAdditionalFactory(
            String owner, AbstractInsnNode factory, List<Registration> affected) {
        if (!(factory instanceof InvokeDynamicInsnNode lambda)
                || !(lambda.bsmArgs[1] instanceof Handle handle)
                || handle.getTag() != Opcodes.H_NEWINVOKESPECIAL) {
            throw new IllegalArgumentException(
                    "Unproven additional client factory during relocation: " + owner);
        }
        MethodNode getter = classes.findMethod(handle.getOwner(), "getType", "()" + KEY);
        AbstractInsnNode[] code = getter == null ? new AbstractInsnNode[0] : executable(getter);
        if (code.length != 2
                || !(code[0] instanceof FieldInsnNode key)
                || key.getOpcode() != Opcodes.GETSTATIC
                || code[1].getOpcode() != Opcodes.ARETURN) {
            throw new IllegalArgumentException(
                    "Nonconstant additional client behaviour key during relocation: " + owner);
        }
        if (affected.stream()
                .anyMatch(
                        entry -> entry.key().equals(new FieldKey(key.owner, key.name, key.desc)))) {
            throw new IllegalArgumentException(
                    "Additional factory conflicts with relocated client behaviour: " + owner);
        }
    }

    private void verifyRegistration(Registration registration) {
        MethodNode method =
                classes.findMethod(
                        registration.owner(), registration.method(), registration.descriptor());
        MethodSources sources = new MethodSources(registration.owner(), method);
        AbstractInsnNode array = method.instructions.get(registration.array());
        MethodInsnNode registrationCall = null;
        for (AbstractInsnNode instruction : method.instructions) {
            if (instruction instanceof MethodInsnNode call) {
                for (int argument = 0;
                        argument < Type.getArgumentTypes(call.desc).length;
                        argument++) {
                    if (!sources.origins(sources.argument(call, argument)).contains(array))
                        continue;
                    if (registrationCall != null || !registrationHelper(call) || argument != 1) {
                        throw new IllegalArgumentException(
                                "Shared or escaping client factory array: " + registration.owner());
                    }
                    registrationCall = call;
                }
            } else if (instruction.getOpcode() == Opcodes.PUTFIELD
                    || instruction.getOpcode() == Opcodes.PUTSTATIC
                    || instruction.getOpcode() == Opcodes.ARETURN
                    || instruction.getOpcode() == Opcodes.AASTORE) {
                var frame = sources.before(instruction);
                if (sources.origins(frame.getStack(frame.getStackSize() - 1)).contains(array)) {
                    throw new IllegalArgumentException(
                            "Escaping client factory array: " + registration.owner());
                }
            }
        }
        Set<AbstractInsnNode> visited = new HashSet<>();
        Deque<AbstractInsnNode> pending = new ArrayDeque<>();
        pending.add(method.instructions.getFirst());
        while (!pending.isEmpty()) {
            AbstractInsnNode instruction = pending.removeFirst();
            if (instruction == registrationCall || !visited.add(instruction)) continue;
            int opcode = instruction.getOpcode();
            if (opcode >= Opcodes.IRETURN && opcode <= Opcodes.RETURN) {
                throw new IllegalArgumentException(
                        "Conditional client behaviour registration: "
                                + registration.owner()
                                + '.'
                                + registration.method());
            }
            if (instruction instanceof JumpInsnNode jump) {
                pending.add(jump.label);
                if (opcode != Opcodes.GOTO) pending.add(instruction.getNext());
            } else if (instruction instanceof TableSwitchInsnNode branch) {
                pending.add(branch.dflt);
                pending.addAll(branch.labels);
            } else if (instruction instanceof LookupSwitchInsnNode branch) {
                pending.add(branch.dflt);
                pending.addAll(branch.labels);
            } else if (opcode != Opcodes.ATHROW && instruction.getNext() != null)
                pending.add(instruction.getNext());
            for (TryCatchBlockNode handler : method.tryCatchBlocks) {
                int position = method.instructions.indexOf(instruction);
                if (position >= method.instructions.indexOf(handler.start)
                        && position < method.instructions.indexOf(handler.end))
                    pending.add(handler.handler);
            }
        }
    }

    private boolean renderer(String name) {
        if (name.equals(NamespaceRemapper.EMBEDDED + "api/visual/Visual")
                || name.equals(NamespaceRemapper.NATIVE + "api/visual/Visual")
                || name.equals("net/minecraft/client/renderer/blockentity/BlockEntityRenderer"))
            return true;
        Boolean cached = renderers.get(name);
        if (cached != null) return cached;
        ClassNode node = classes.classes().get(name);
        boolean result =
                node != null
                        && (node.superName != null && renderer(node.superName)
                                || node.interfaces.stream().anyMatch(this::renderer));
        renderers.put(name, result);
        return result;
    }

    private static boolean unguardedUse(
            MethodNode method, MethodSources sources, MethodInsnNode get) {
        Set<AbstractInsnNode> uses = new HashSet<>();
        Set<AbstractInsnNode> nonnullEdges = new HashSet<>();
        for (AbstractInsnNode instruction : method.instructions) {
            if (instruction instanceof MethodInsnNode call
                    && call.getOpcode() != Opcodes.INVOKESTATIC
                    && sources.origins(sources.receiver(call)).contains(get)) uses.add(instruction);
            if (instruction instanceof MethodInsnNode call) {
                for (int argument = 0;
                        argument < Type.getArgumentTypes(call.desc).length;
                        argument++) {
                    if (sources.origins(sources.argument(call, argument)).contains(get))
                        uses.add(instruction);
                }
            } else if (instruction instanceof FieldInsnNode field
                    && (field.getOpcode() == Opcodes.GETFIELD
                            || field.getOpcode() == Opcodes.PUTFIELD)) {
                var frame = sources.before(field);
                int receiver =
                        frame.getStackSize() - (field.getOpcode() == Opcodes.PUTFIELD ? 2 : 1);
                if (sources.origins(frame.getStack(receiver)).contains(get)
                        || field.getOpcode() == Opcodes.PUTFIELD
                                && sources.origins(frame.getStack(frame.getStackSize() - 1))
                                        .contains(get)) uses.add(instruction);
            }
            if (instruction instanceof JumpInsnNode branch
                    && (branch.getOpcode() == Opcodes.IFNULL
                            || branch.getOpcode() == Opcodes.IFNONNULL)) {
                var frame = sources.before(branch);
                if (sources.origins(frame.getStack(frame.getStackSize() - 1)).equals(Set.of(get))) {
                    nonnullEdges.add(branch);
                }
            }
        }
        if (uses.isEmpty()) return false;
        Set<AbstractInsnNode> visited = new HashSet<>();
        Deque<AbstractInsnNode> pending = new ArrayDeque<>();
        pending.add(get.getNext());
        while (!pending.isEmpty()) {
            AbstractInsnNode instruction = pending.removeFirst();
            if (!visited.add(instruction)) continue;
            if (uses.contains(instruction)) return true;
            int opcode = instruction.getOpcode();
            if (instruction instanceof JumpInsnNode branch) {
                if (!nonnullEdges.contains(branch) || opcode == Opcodes.IFNULL)
                    pending.add(branch.label);
                if (opcode != Opcodes.GOTO
                        && (!nonnullEdges.contains(branch) || opcode == Opcodes.IFNONNULL)
                        && instruction.getNext() != null) pending.add(instruction.getNext());
            } else if (instruction instanceof TableSwitchInsnNode branch) {
                pending.add(branch.dflt);
                pending.addAll(branch.labels);
            } else if (instruction instanceof LookupSwitchInsnNode branch) {
                pending.add(branch.dflt);
                pending.addAll(branch.labels);
            } else if (!(opcode >= Opcodes.IRETURN && opcode <= Opcodes.RETURN)
                    && opcode != Opcodes.ATHROW
                    && instruction.getNext() != null) pending.add(instruction.getNext());
            for (TryCatchBlockNode handler : method.tryCatchBlocks) {
                int position = method.instructions.indexOf(instruction);
                if (position >= method.instructions.indexOf(handler.start)
                        && position < method.instructions.indexOf(handler.end)) {
                    pending.add(handler.handler);
                }
            }
        }
        return false;
    }

    private List<Registration> registrations() {
        List<Registration> result = new ArrayList<>();
        for (ClassNode node : classes.classes().values())
            for (MethodNode method : node.methods) {
                if (Arrays.stream(method.instructions.toArray())
                        .noneMatch(
                                i -> i instanceof MethodInsnNode call && registrationHelper(call)))
                    continue;
                MethodSources sources = new MethodSources(node.name, method);
                for (AbstractInsnNode instruction : method.instructions) {
                    if (!(instruction instanceof MethodInsnNode call) || !registrationHelper(call))
                        continue;
                    AbstractInsnNode type =
                            ClientRegistrationTypes.origin(sources, sources.argument(call, 0));
                    if (!(type instanceof FieldInsnNode field)
                            || field.getOpcode() != Opcodes.GETSTATIC) continue;
                    var declaration = classes.findField(field.owner, field.name, field.desc);
                    if (declaration == null || declaration.signature == null) continue;
                    String blockEntity =
                            registrationTypes.entity(
                                    new FieldKey(field.owner, field.name, field.desc));
                    if (blockEntity == null || !classes.isSubclass(blockEntity, SMART)) continue;
                    AbstractInsnNode array = sources.origin(sources.argument(call, 1));
                    if (!(array instanceof TypeInsnNode allocation)
                            || array.getOpcode() != Opcodes.ANEWARRAY) continue;
                    for (AbstractInsnNode store : method.instructions) {
                        if (store.getOpcode() != Opcodes.AASTORE) continue;
                        var frame = sources.before(store);
                        int size = frame.getStackSize();
                        if (sources.origin(frame.getStack(size - 3)) != array) continue;
                        AbstractInsnNode value = sources.origin(frame.getStack(size - 1));
                        if (!(value instanceof InvokeDynamicInsnNode factory)
                                || !factory.desc.equals("()Ljava/util/function/Function;")
                                || !factory.bsm
                                        .getOwner()
                                        .equals("java/lang/invoke/LambdaMetafactory")
                                || !(factory.bsmArgs[1] instanceof Handle constructor)) continue;
                        String behaviour =
                                constructor.getTag() == Opcodes.H_NEWINVOKESPECIAL
                                        ? constructor.getOwner()
                                        : Type.getReturnType(constructor.getDesc()).getSort()
                                                        == Type.OBJECT
                                                ? Type.getReturnType(constructor.getDesc())
                                                        .getInternalName()
                                                : "";
                        MethodNode keyMethod = classes.findMethod(behaviour, "getType", "()" + KEY);
                        if (keyMethod == null) continue;
                        AbstractInsnNode[] keyCode = executable(keyMethod);
                        if (keyCode.length != 2
                                || !(keyCode[0] instanceof FieldInsnNode key)
                                || key.getOpcode() != Opcodes.GETSTATIC
                                || keyCode[1].getOpcode() != Opcodes.ARETURN) continue;
                        int slot = (int) sources.literal(frame.getStack(size - 2));
                        result.add(
                                new Registration(
                                        node.name,
                                        method.name,
                                        method.desc,
                                        method.instructions.indexOf(allocation),
                                        method.instructions.indexOf(store),
                                        slot,
                                        new FieldKey(field.owner, field.name, field.desc),
                                        blockEntity,
                                        new FieldKey(key.owner, key.name, key.desc),
                                        constructor));
                    }
                }
            }
        return result;
    }

    private void verifyBlockEntityType(Registration registration) {
        ClassNode node = classes.classes().get(registration.blockEntity());
        for (MethodNode method : node.methods) {
            if (!method.name.equals("<init>")) continue;
            MethodSources sources = new MethodSources(node.name, method);
            boolean found = false;
            for (AbstractInsnNode instruction : method.instructions) {
                if (!(instruction instanceof MethodInsnNode call)
                        || !call.name.equals("<init>")
                        || !call.owner.equals(node.superName)) continue;
                Type[] args = Type.getArgumentTypes(call.desc);
                if (args.length == 0
                        || !args[0].getDescriptor()
                                .equals("Lnet/minecraft/world/level/block/entity/BlockEntityType;"))
                    break;
                AbstractInsnNode type = sources.origin(sources.argument(call, 0));
                found =
                        type instanceof FieldInsnNode field
                                && field.getOpcode() == Opcodes.GETSTATIC
                                && new FieldKey(field.owner, field.name, field.desc)
                                        .equals(registration.type());
                break;
            }
            if (!found)
                throw new IllegalArgumentException(
                        "Early client behaviour requires a fixed block-entity type: "
                                + node.name
                                + method.desc);
        }
    }

    public ClassNode rewrite(ClassNode input) {
        if (!input.name.equals(SMART)
                && !installations.containsKey(input.name)
                && !factoryRewrites.containsKey(input.name)) return input;
        ClassNode output = new ClassNode(Opcodes.ASM9);
        input.accept(output);
        if (output.name.equals(SMART)) addInstaller(output);
        if (installations.containsKey(output.name)) attach(output, installations.get(output.name));
        if (factoryRewrites.containsKey(output.name))
            rewriteFactories(output, factoryRewrites.get(output.name));
        return output;
    }

    private static void addInstaller(ClassNode node) {
        if (node.methods.stream().anyMatch(m -> m.name.equals(INSTALL) || m.name.equals(TAKE)))
            throw new IllegalArgumentException("Existing early behaviour installer: " + node.name);
        MethodNode install =
                new MethodNode(
                        Opcodes.ACC_PROTECTED | Opcodes.ACC_FINAL | Opcodes.ACC_SYNTHETIC,
                        INSTALL,
                        "(" + KEY + "L" + BEHAVIOUR + ";)V",
                        null,
                        null);
        install.instructions.add(new VarInsnNode(Opcodes.ALOAD, 0));
        install.instructions.add(
                new FieldInsnNode(Opcodes.GETFIELD, SMART, "behaviours", "Ljava/util/Map;"));
        install.instructions.add(new VarInsnNode(Opcodes.ALOAD, 1));
        install.instructions.add(new VarInsnNode(Opcodes.ALOAD, 2));
        install.instructions.add(
                new MethodInsnNode(
                        Opcodes.INVOKEINTERFACE,
                        "java/util/Map",
                        "put",
                        "(Ljava/lang/Object;Ljava/lang/Object;)Ljava/lang/Object;",
                        true));
        install.instructions.add(new InsnNode(Opcodes.POP));
        install.instructions.add(new InsnNode(Opcodes.RETURN));
        install.maxLocals = 3;
        install.maxStack = 3;
        node.methods.add(install);
        MethodNode take =
                new MethodNode(
                        Opcodes.ACC_PROTECTED | Opcodes.ACC_FINAL | Opcodes.ACC_SYNTHETIC,
                        TAKE,
                        "(" + KEY + ")L" + BEHAVIOUR + ";",
                        null,
                        null);
        take.instructions.add(new VarInsnNode(Opcodes.ALOAD, 0));
        take.instructions.add(
                new FieldInsnNode(Opcodes.GETFIELD, SMART, "behaviours", "Ljava/util/Map;"));
        take.instructions.add(new VarInsnNode(Opcodes.ALOAD, 1));
        take.instructions.add(
                new MethodInsnNode(
                        Opcodes.INVOKEINTERFACE,
                        "java/util/Map",
                        "remove",
                        "(Ljava/lang/Object;)Ljava/lang/Object;",
                        true));
        take.instructions.add(new TypeInsnNode(Opcodes.CHECKCAST, BEHAVIOUR));
        take.instructions.add(new InsnNode(Opcodes.ARETURN));
        take.maxLocals = 2;
        take.maxStack = 2;
        node.methods.add(take);
    }

    private static void attach(ClassNode node, List<Registration> plan) {
        if (node.fields.stream().anyMatch(f -> f.name.equals(INSTALLED))
                || node.methods.stream().anyMatch(m -> m.name.equals(ATTACH))) {
            throw new IllegalArgumentException(
                    "Existing early client behaviour installation: " + node.name);
        }
        node.fields.add(
                new FieldNode(
                        Opcodes.ACC_PRIVATE | Opcodes.ACC_SYNTHETIC, INSTALLED, "Z", null, null));
        MethodNode installer =
                new MethodNode(
                        Opcodes.ACC_PRIVATE | Opcodes.ACC_SYNTHETIC, ATTACH, SET_LEVEL, null, null);
        LabelNode done = new LabelNode();
        installer.instructions.add(new VarInsnNode(Opcodes.ALOAD, 1));
        installer.instructions.add(
                new MethodInsnNode(
                        Opcodes.INVOKEVIRTUAL,
                        "net/minecraft/world/level/Level",
                        "isClientSide",
                        "()Z",
                        false));
        installer.instructions.add(new JumpInsnNode(Opcodes.IFEQ, done));
        installer.instructions.add(new VarInsnNode(Opcodes.ALOAD, 0));
        installer.instructions.add(new FieldInsnNode(Opcodes.GETFIELD, node.name, INSTALLED, "Z"));
        installer.instructions.add(new JumpInsnNode(Opcodes.IFNE, done));
        for (Registration registration : plan) {
            installer.instructions.add(new VarInsnNode(Opcodes.ALOAD, 0));
            FieldKey key = registration.key();
            installer.instructions.add(
                    new FieldInsnNode(
                            Opcodes.GETSTATIC, key.owner(), key.name(), key.descriptor()));
            Handle factory = registration.factory();
            installer.instructions.add(new TypeInsnNode(Opcodes.NEW, factory.getOwner()));
            installer.instructions.add(new InsnNode(Opcodes.DUP));
            installer.instructions.add(new VarInsnNode(Opcodes.ALOAD, 0));
            installer.instructions.add(
                    new MethodInsnNode(
                            Opcodes.INVOKESPECIAL,
                            factory.getOwner(),
                            "<init>",
                            factory.getDesc(),
                            false));
            String factoryName = FACTORY + plan.indexOf(registration);
            if (node.methods.stream().anyMatch(m -> m.name.equals(factoryName)))
                throw new IllegalArgumentException(
                        "Existing early client factory: " + node.name + '.' + factoryName);
            MethodNode reuse =
                    new MethodNode(
                            Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC | Opcodes.ACC_SYNTHETIC,
                            factoryName,
                            factoryDescriptor(registration),
                            null,
                            null);
            reuse.instructions.add(new VarInsnNode(Opcodes.ALOAD, 0));
            if (!Type.getArgumentTypes(factory.getDesc())[0].getInternalName().equals(node.name)) {
                reuse.instructions.add(new TypeInsnNode(Opcodes.CHECKCAST, node.name));
            }
            reuse.instructions.add(
                    new FieldInsnNode(
                            Opcodes.GETSTATIC, key.owner(), key.name(), key.descriptor()));
            reuse.instructions.add(
                    new MethodInsnNode(
                            Opcodes.INVOKEVIRTUAL,
                            SMART,
                            TAKE,
                            "(" + KEY + ")L" + BEHAVIOUR + ";",
                            false));
            reuse.instructions.add(new TypeInsnNode(Opcodes.CHECKCAST, factory.getOwner()));
            reuse.instructions.add(new InsnNode(Opcodes.ARETURN));
            reuse.maxLocals = 1;
            reuse.maxStack = 2;
            node.methods.add(reuse);
            installer.instructions.add(
                    new MethodInsnNode(
                            Opcodes.INVOKEVIRTUAL,
                            SMART,
                            INSTALL,
                            "(" + KEY + "L" + BEHAVIOUR + ";)V",
                            false));
        }
        installer.instructions.add(new VarInsnNode(Opcodes.ALOAD, 0));
        installer.instructions.add(new InsnNode(Opcodes.ICONST_1));
        installer.instructions.add(new FieldInsnNode(Opcodes.PUTFIELD, node.name, INSTALLED, "Z"));
        installer.instructions.add(done);
        installer.instructions.add(new FrameNode(Opcodes.F_SAME, 0, null, 0, null));
        installer.instructions.add(new InsnNode(Opcodes.RETURN));
        installer.maxLocals = 2;
        installer.maxStack = 5;
        node.methods.add(installer);
        MethodNode attach =
                node.methods.stream()
                        .filter(m -> m.name.equals("setLevel") && m.desc.equals(SET_LEVEL))
                        .findFirst()
                        .orElse(null);
        if (attach == null) {
            attach = new MethodNode(Opcodes.ACC_PUBLIC, "setLevel", SET_LEVEL, null, null);
            attach.instructions.add(new VarInsnNode(Opcodes.ALOAD, 0));
            attach.instructions.add(new VarInsnNode(Opcodes.ALOAD, 1));
            attach.instructions.add(
                    new MethodInsnNode(
                            Opcodes.INVOKESPECIAL, node.superName, "setLevel", SET_LEVEL, false));
            attach.instructions.add(new InsnNode(Opcodes.RETURN));
            attach.maxLocals = 2;
            attach.maxStack = 2;
            node.methods.add(attach);
        }
        int hooks = 0;
        for (AbstractInsnNode instruction : attach.instructions.toArray()) {
            if (instruction instanceof MethodInsnNode call
                    && call.getOpcode() == Opcodes.INVOKESPECIAL
                    && call.owner.equals(node.superName)
                    && call.name.equals("setLevel")
                    && call.desc.equals(SET_LEVEL)) {
                InsnList install = new InsnList();
                install.add(new VarInsnNode(Opcodes.ALOAD, 0));
                install.add(new VarInsnNode(Opcodes.ALOAD, 1));
                install.add(
                        new MethodInsnNode(
                                Opcodes.INVOKESPECIAL, node.name, ATTACH, SET_LEVEL, false));
                attach.instructions.insert(call, install);
                hooks++;
            }
        }
        if (hooks != 1)
            throw new IllegalArgumentException(
                    "Unsupported level attachment for early behaviours: " + node.name);
    }

    private void rewriteFactories(ClassNode node, List<Registration> plan) {
        for (MethodNode method : node.methods) {
            List<Registration> entries =
                    plan.stream()
                            .filter(
                                    r ->
                                            r.method().equals(method.name)
                                                    && r.descriptor().equals(method.desc))
                            .toList();
            if (entries.isEmpty()) continue;
            AbstractInsnNode[] original = method.instructions.toArray();
            for (Registration registration : entries) {
                if (!(previous(original[registration.store()])
                                instanceof InvokeDynamicInsnNode factory)
                        || !factory.bsmArgs[1].equals(registration.factory())) {
                    throw new IllegalArgumentException(
                            "Unsupported client factory site: " + node.name + '.' + method.name);
                }
                int index = installations.get(registration.blockEntity()).indexOf(registration);
                factory.bsmArgs = factory.bsmArgs.clone();
                factory.bsmArgs[1] =
                        new Handle(
                                Opcodes.H_INVOKESTATIC,
                                registration.blockEntity(),
                                FACTORY + index,
                                factoryDescriptor(registration),
                                false);
            }
        }
    }

    private static String factoryDescriptor(Registration registration) {
        return Type.getMethodDescriptor(
                Type.getObjectType(registration.factory().getOwner()),
                Type.getArgumentTypes(registration.factory().getDesc()));
    }

    static AbstractInsnNode[] executable(MethodNode method) {
        return Arrays.stream(method.instructions.toArray())
                .filter(i -> i.getOpcode() >= 0)
                .toArray(AbstractInsnNode[]::new);
    }
}
