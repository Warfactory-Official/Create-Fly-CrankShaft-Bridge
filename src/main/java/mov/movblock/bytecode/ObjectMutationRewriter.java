package mov.movblock.bytecode;

import org.objectweb.asm.ConstantDynamic;
import org.objectweb.asm.Handle;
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
import org.objectweb.asm.tree.LdcInsnNode;
import org.objectweb.asm.tree.LookupSwitchInsnNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;
import org.objectweb.asm.tree.TableSwitchInsnNode;
import org.objectweb.asm.tree.TypeInsnNode;
import org.objectweb.asm.tree.VarInsnNode;
import org.objectweb.asm.tree.analysis.SourceValue;

import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Collectors;

/** Writes owned JOML state at mutation sites; references that cannot be tracked are rejected. */
public final class ObjectMutationRewriter {
    private final ClassIndex classes;
    private final Map<FieldKey, NativeField> fields;
    private final ReadOnlyParameters readonly;
    private final Set<String> unprovenMixinTargets;

    public ObjectMutationRewriter(ClassIndex classes, Map<FieldKey, NativeField> fields) {
        this(classes, fields, Set.of());
    }

    public ObjectMutationRewriter(
            ClassIndex classes,
            Map<FieldKey, NativeField> fields,
            Set<String> unprovenMixinTargets) {
        this.classes = classes;
        this.fields = Map.copyOf(fields);
        readonly = new ReadOnlyParameters(classes);
        this.unprovenMixinTargets = Set.copyOf(unprovenMixinTargets);
        for (NativeField field : fields.values()) {
            if (!field.composite()) {
                continue;
            }
            ClassNode owner = classes.classes().get(field.key().owner());
            FieldNode declaration =
                    owner.fields.stream()
                            .filter(
                                    it ->
                                            it.name.equals(field.key().name())
                                                    && it.desc.equals(field.key().descriptor()))
                            .findFirst()
                            .orElseThrow();
            if ((declaration.access & (Opcodes.ACC_FINAL | Opcodes.ACC_STATIC))
                    != Opcodes.ACC_FINAL) {
                throw new IllegalArgumentException(
                        "Native object state must be final and owned by its instance: "
                                + field.key());
            }
        }
    }

    public ClassNode rewrite(ClassNode input) {
        ClassNode output = new ClassNode(Opcodes.ASM9);
        input.accept(output);
        FieldReceiverChecks fieldChecks =
                new FieldReceiverChecks(classes, output, unprovenMixinTargets);
        for (MethodNode method : output.methods) {
            if (method.instructions.size() == 0) {
                continue;
            }
            boolean readsObject = false;
            for (AbstractInsnNode instruction : method.instructions) {
                if (instruction instanceof FieldInsnNode field && storage(field) != null) {
                    readsObject = true;
                }
            }
            if (!readsObject) {
                continue;
            }
            MethodSources sources = new MethodSources(output.name, method);
            AbstractInsnNode[] original = method.instructions.toArray();
            Map<FieldInsnNode, Integer> owners = new IdentityHashMap<>();
            String location = output.name + '.' + method.name + method.desc;
            Map<AbstractInsnNode, Publication> publications = new IdentityHashMap<>();
            Map<MethodInsnNode, List<String>> checkedReceivers = new IdentityHashMap<>();
            Map<MethodInsnNode, Set<Integer>> checkedArguments = new IdentityHashMap<>();
            for (AbstractInsnNode instruction : original) {
                if (instruction instanceof FieldInsnNode field
                        && storage(field) != null
                        && field.getOpcode() == Opcodes.PUTFIELD) {
                    var frame = sources.before(field);
                    Set<AbstractInsnNode> values =
                            sources.origins(frame.getStack(frame.getStackSize() - 1));
                    if (!method.name.equals("<init>")
                            || values.size() != 1
                            || !(values.iterator().next() instanceof TypeInsnNode allocation)
                            || allocation.getOpcode() != Opcodes.NEW
                            || !field.desc.equals('L' + allocation.desc + ';')) {
                        throw new IllegalArgumentException(
                                "Native object initialization must allocate its own JOML state: "
                                        + location);
                    }
                    // ConstructorSeeds initializes these bytes after the instancer assigns storage.
                    if (classes.isNativeInstance(output.name)) {
                        continue;
                    }
                    int value = method.maxLocals++;
                    int owner = method.maxLocals++;
                    InsnList capture = new InsnList();
                    capture.add(new VarInsnNode(Opcodes.ASTORE, value));
                    capture.add(new InsnNode(Opcodes.DUP));
                    capture.add(new VarInsnNode(Opcodes.ASTORE, owner));
                    capture.add(new VarInsnNode(Opcodes.ALOAD, value));
                    method.instructions.insertBefore(field, capture);
                    method.instructions.insert(field, write(field, owner));
                    continue;
                }
                if (instruction instanceof FieldInsnNode component
                        && component.getOpcode() == Opcodes.PUTFIELD
                        && component.owner.startsWith("org/joml/")) {
                    var frame = sources.before(component);
                    FieldInsnNode receiver =
                            root(sources, frame.getStack(frame.getStackSize() - 2));
                    if (receiver != null) {
                        if (!component.desc.equals("F")
                                || !Set.of("x", "y", "z", "w").contains(component.name)
                                || !Set.of("Quaternionf", "Vector2f", "Vector3f", "Vector4f")
                                        .contains(storage(receiver).suffix())) {
                            throw new IllegalArgumentException(
                                    "Unsupported native object component store at " + location);
                        }
                        withinBlock(receiver, component, original, location);
                        publications.put(
                                component,
                                publication(
                                        receiver,
                                        captureOwner(method, receiver, owners),
                                        true,
                                        sources));
                        continue;
                    }
                }
                if (instruction instanceof MethodInsnNode call) {
                    FieldInsnNode receiver =
                            call.getOpcode() == Opcodes.INVOKESTATIC
                                    ? JomlOperations.primitiveTransform(call)
                                            ? root(sources, sources.argument(call, 0))
                                            : null
                                    : root(sources, sources.receiver(call));
                    Type[] arguments = Type.getArgumentTypes(call.desc);
                    for (int i = 0; i < arguments.length; i++) {
                        if (i == 0 && JomlOperations.primitiveTransform(call)) continue;
                        FieldInsnNode borrowed = root(sources, sources.argument(call, i));
                        if (borrowed != null && !readonly.accepts(call, i)) {
                            List<String> types = readonly.checkedReceiverTypes(call, i);
                            if (!types.isEmpty()) {
                                checkedArguments.computeIfAbsent(call, _ -> new TreeSet<>()).add(i);
                                checkedReceivers.merge(
                                        call,
                                        types,
                                        (before, after) ->
                                                before.stream().filter(after::contains).toList());
                                continue;
                            }
                            throw new IllegalArgumentException(
                                    "Native object escapes into an unverified argument at "
                                            + location
                                            + ": "
                                            + call.owner
                                            + '.'
                                            + call.name
                                            + call.desc);
                        }
                    }
                    if (receiver != null) {
                        if (JomlOperations.inPlace(call)) {
                            withinBlock(receiver, call, original, location);
                            publications.put(
                                    call,
                                    publication(
                                            receiver,
                                            captureOwner(method, receiver, owners),
                                            JomlOperations.primitiveTransform(call)
                                                    || Arrays.stream(arguments)
                                                            .allMatch(
                                                                    type ->
                                                                            type.getSort()
                                                                                    < Type.ARRAY),
                                            sources));
                        } else if (!JomlOperations.readonlyReceiver(call)) {
                            throw new IllegalArgumentException(
                                    "Unsupported native object operation at "
                                            + location
                                            + ": "
                                            + call.owner
                                            + '.'
                                            + call.name
                                            + call.desc);
                        }
                    }
                } else if (instruction instanceof FieldInsnNode field
                                && (field.getOpcode() == Opcodes.PUTFIELD
                                        || field.getOpcode() == Opcodes.PUTSTATIC)
                        || instruction.getOpcode() == Opcodes.ARETURN
                        || instruction.getOpcode() == Opcodes.AASTORE) {
                    var frame = sources.before(instruction);
                    FieldInsnNode alias = root(sources, frame.getStack(frame.getStackSize() - 1));
                    if (alias != null
                            && !(instruction instanceof FieldInsnNode field
                                    && InstanceTreeMutationPatch.allowsStore(
                                            output.name, method, field, alias))) {
                        throw new IllegalArgumentException(
                                "Native object alias escapes its tracked scope at " + location);
                    }
                } else if (instruction instanceof InvokeDynamicInsnNode lambda) {
                    var frame = sources.before(lambda);
                    int count = Type.getArgumentTypes(lambda.desc).length;
                    for (int i = 0; i < count; i++) {
                        if (root(sources, frame.getStack(frame.getStackSize() - count + i))
                                != null) {
                            throw new IllegalArgumentException(
                                    "Native object is captured by a lambda at " + location);
                        }
                    }
                }
            }
            coalesce(method, original, publications, sources);
            checkedReceivers.forEach(
                    (call, types) -> {
                        String operation =
                                'L'
                                        + call.owner
                                        + ';'
                                        + call.name
                                        + call.desc
                                        + '#'
                                        + checkedArguments.get(call).stream()
                                                .map(String::valueOf)
                                                .collect(Collectors.joining(","));
                        if (!fieldChecks.hoist(call, types, sources, operation))
                            guardReceiver(method, call, types, operation);
                    });
            discardUnusedCaptures(method, owners);
        }
        fieldChecks.install();
        return output;
    }

    private static void discardUnusedCaptures(
            MethodNode method, Map<FieldInsnNode, Integer> owners) {
        if (owners.isEmpty()) return;
        Set<Integer> loaded = new HashSet<>();
        for (var instruction : method.instructions) {
            if (instruction instanceof VarInsnNode local && local.getOpcode() == Opcodes.ALOAD)
                loaded.add(local.var);
        }
        owners.forEach(
                (field, local) -> {
                    if (loaded.contains(local)) return;
                    var store = field.getPrevious();
                    var duplicate = store.getPrevious();
                    method.instructions.remove(store);
                    method.instructions.remove(duplicate);
                });
    }

    private static int captureOwner(
            MethodNode method, FieldInsnNode field, Map<FieldInsnNode, Integer> owners) {
        return owners.computeIfAbsent(
                field,
                _ -> {
                    int local = method.maxLocals++;
                    InsnList capture = new InsnList();
                    capture.add(new InsnNode(Opcodes.DUP));
                    capture.add(new VarInsnNode(Opcodes.ASTORE, local));
                    method.instructions.insertBefore(field, capture);
                    return local;
                });
    }

    private static void guardReceiver(
            MethodNode method, MethodInsnNode call, List<String> types, String operation) {
        if (types.isEmpty())
            throw new IllegalArgumentException(
                    "No verified borrowed JOML receiver: "
                            + call.owner
                            + '.'
                            + call.name
                            + call.desc);
        Type[] arguments = Type.getArgumentTypes(call.desc);
        int[] locals = new int[arguments.length];
        for (int i = 0; i < arguments.length; i++) {
            locals[i] = method.maxLocals;
            method.maxLocals += arguments[i].getSize();
        }
        InsnList check = new InsnList();
        for (int i = arguments.length - 1; i >= 0; i--) {
            check.add(new VarInsnNode(arguments[i].getOpcode(Opcodes.ISTORE), locals[i]));
        }
        check.add(new InsnNode(Opcodes.DUP));
        check.add(
                new MethodInsnNode(
                        Opcodes.INVOKEVIRTUAL,
                        "java/lang/Object",
                        "getClass",
                        "()Ljava/lang/Class;",
                        false));
        check.add(new LdcInsnNode(Type.getObjectType(call.owner)));
        check.add(
                new LdcInsnNode(
                        types.stream()
                                .map(type -> 'L' + type + ';')
                                .collect(Collectors.joining())));
        check.add(new LdcInsnNode(operation));
        check.add(
                new MethodInsnNode(
                        Opcodes.INVOKESTATIC,
                        "mov/movblock/runtime/BorrowedArguments",
                        "requireReceiver",
                        "(Ljava/lang/Class;Ljava/lang/Class;Ljava/lang/String;Ljava/lang/String;)V",
                        false));
        for (int i = 0; i < arguments.length; i++) {
            check.add(new VarInsnNode(arguments[i].getOpcode(Opcodes.ILOAD), locals[i]));
        }
        method.instructions.insertBefore(call, check);
    }

    private record Publication(
            FieldInsnNode field, int owner, boolean primitive, Object identity) {}

    private record OwnedField(FieldKey field, Object receiver) {}

    private Publication publication(
            FieldInsnNode field, int owner, boolean primitive, MethodSources sources) {
        return new Publication(field, owner, primitive, identity(field, sources));
    }

    private Object identity(FieldInsnNode field, MethodSources sources) {
        var frame = sources.before(field);
        Set<AbstractInsnNode> origins = sources.origins(frame.getStack(frame.getStackSize() - 1));
        if (origins.size() != 1) return field;
        AbstractInsnNode origin = origins.iterator().next();
        Object receiver =
                origin instanceof VarInsnNode local
                                && local.getOpcode() == Opcodes.ALOAD
                                && sources.before(origin).getLocal(local.var).insns.isEmpty()
                        ? local.var
                        : origin;
        return new OwnedField(
                classes.resolveField(new FieldKey(field.owner, field.name, field.desc)), receiver);
    }

    private void coalesce(
            MethodNode method,
            AbstractInsnNode[] original,
            Map<AbstractInsnNode, Publication> publications,
            MethodSources sources) {
        MethodFlow flow = new MethodFlow(method);
        AbstractInsnNode pending = null;
        Publication state = null;
        for (AbstractInsnNode instruction : original) {
            Publication current = publications.get(instruction);
            if (current != null) {
                if (pending != null
                        && (!current.primitive() || !state.identity().equals(current.identity()))) {
                    method.instructions.insert(pending, write(state.field(), state.owner()));
                }
                if (current.primitive()) {
                    pending = instruction;
                    state = current;
                } else {
                    method.instructions.insert(
                            instruction, write(current.field(), current.owner()));
                    pending = null;
                }
            } else if (pending != null
                    && (instruction instanceof MethodInsnNode
                            || instruction instanceof InvokeDynamicInsnNode
                            || flow.boundary(instruction)
                            || instruction instanceof LdcInsnNode constant
                                    && (constant.cst instanceof ConstantDynamic
                                            || constant.cst instanceof Type
                                            || constant.cst instanceof Handle)
                            || instruction instanceof FieldInsnNode field
                                    && !(field.getOpcode() == Opcodes.GETFIELD
                                            && storage(field) != null
                                            && state.identity().equals(identity(field, sources)))
                            || instruction instanceof TypeInsnNode
                            || instruction.getOpcode() == Opcodes.NEWARRAY
                            || instruction.getOpcode() == Opcodes.MULTIANEWARRAY
                            || instruction.getOpcode() == Opcodes.ARRAYLENGTH
                            || instruction.getOpcode() >= Opcodes.IALOAD
                                    && instruction.getOpcode() <= Opcodes.SALOAD
                            || instruction.getOpcode() == Opcodes.IDIV
                            || instruction.getOpcode() == Opcodes.IREM
                            || instruction.getOpcode() == Opcodes.LDIV
                            || instruction.getOpcode() == Opcodes.LREM
                            || instruction.getOpcode() >= Opcodes.IASTORE
                                    && instruction.getOpcode() <= Opcodes.SASTORE
                            || instruction.getOpcode() == Opcodes.MONITORENTER
                            || instruction.getOpcode() == Opcodes.MONITOREXIT)) {
                method.instructions.insert(pending, write(state.field(), state.owner()));
                pending = null;
            }
        }
        if (pending != null)
            method.instructions.insert(pending, write(state.field(), state.owner()));
    }

    private NativeField storage(FieldInsnNode field) {
        NativeField storage =
                fields.get(classes.resolveField(new FieldKey(field.owner, field.name, field.desc)));
        return storage != null && storage.composite() ? storage : null;
    }

    private FieldInsnNode root(MethodSources sources, SourceValue value) {
        Set<FieldInsnNode> roots = Collections.newSetFromMap(new IdentityHashMap<>());
        roots(sources, value, Collections.newSetFromMap(new IdentityHashMap<>()), roots);
        if (roots.size() > 1) {
            throw new IllegalArgumentException(
                    "Merged native object aliases require explicit conversion");
        }
        return roots.isEmpty() ? null : roots.iterator().next();
    }

    private void roots(
            MethodSources sources,
            SourceValue value,
            Set<AbstractInsnNode> visited,
            Set<FieldInsnNode> roots) {
        for (AbstractInsnNode origin : sources.origins(value)) {
            if (!visited.add(origin)) {
                continue;
            }
            if (origin instanceof FieldInsnNode field
                    && field.getOpcode() == Opcodes.GETFIELD
                    && storage(field) != null) {
                roots.add(field);
            } else if (origin instanceof MethodInsnNode call && JomlOperations.inPlace(call)) {
                roots(
                        sources,
                        JomlOperations.primitiveTransform(call)
                                ? sources.argument(call, 0)
                                : sources.receiver(call),
                        visited,
                        roots);
            }
        }
    }

    private static void withinBlock(
            FieldInsnNode root,
            AbstractInsnNode call,
            AbstractInsnNode[] original,
            String location) {
        boolean started = false;
        for (AbstractInsnNode instruction : original) {
            if (instruction == root) {
                started = true;
            }
            if (instruction == call && started) {
                return;
            }
            if (started
                    && (instruction instanceof FrameNode
                            || instruction instanceof JumpInsnNode
                            || instruction instanceof TableSwitchInsnNode
                            || instruction instanceof LookupSwitchInsnNode)) {
                throw new IllegalArgumentException(
                        "Native object alias crosses control flow at " + location);
            }
        }
        throw new IllegalArgumentException(
                "Native object mutation precedes its owner capture at " + location);
    }

    private InsnList write(FieldInsnNode field, int owner) {
        NativeField storage = storage(field);
        InsnList code = new InsnList();
        code.add(new VarInsnNode(Opcodes.ALOAD, owner));
        NativePointerAccess.emit(code, classes, field.owner);
        if (storage.offset() != 0) {
            code.add(new LdcInsnNode((long) storage.offset()));
            code.add(new InsnNode(Opcodes.LADD));
        }
        code.add(new VarInsnNode(Opcodes.ALOAD, owner));
        code.add(new FieldInsnNode(Opcodes.GETFIELD, field.owner, field.name, field.desc));
        code.add(
                new MethodInsnNode(
                        Opcodes.INVOKESTATIC,
                        NamespaceRemapper.NATIVE + "lib/util/ExtraMemoryOps",
                        "put" + storage.suffix(),
                        "(JLorg/joml/" + storage.suffix() + "c;)V",
                        false));
        return code;
    }
}
