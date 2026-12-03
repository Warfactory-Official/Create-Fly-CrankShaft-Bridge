package mov.movblock.bytecode;

import org.objectweb.asm.Opcodes;
import org.objectweb.asm.Type;
import org.objectweb.asm.tree.AbstractInsnNode;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.FieldInsnNode;
import org.objectweb.asm.tree.FrameNode;
import org.objectweb.asm.tree.InsnList;
import org.objectweb.asm.tree.InsnNode;
import org.objectweb.asm.tree.InvokeDynamicInsnNode;
import org.objectweb.asm.tree.JumpInsnNode;
import org.objectweb.asm.tree.LabelNode;
import org.objectweb.asm.tree.LdcInsnNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;
import org.objectweb.asm.tree.TypeInsnNode;
import org.objectweb.asm.tree.VarInsnNode;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Set;

/** Specializes pinned helper operations while retaining virtual behavior for custom subclasses. */
final class TransformSpecializer {
    static boolean requiresDefinitionRewrite(String name) {
        return name.equals(SHIFT) || name.equals(INSTANCE);
    }

    private static final String INSTANCE =
            NamespaceRemapper.EMBEDDED + "lib/instance/TransformedInstance";
    private static final String ROTATE = NamespaceRemapper.EMBEDDED + "lib/transform/Rotate";
    private static final String TRANSLATE = NamespaceRemapper.EMBEDDED + "lib/transform/Translate";
    private static final String VEC = "net/minecraft/core/Vec3i";
    private static final String DIR = "net/minecraft/core/Direction";
    private static final String MATRIX = "org/joml/Matrix4f";
    private static final String MATRIX_DESC = 'L' + MATRIX + ';';
    private static final String SHIFT = "com/zurrtum/create/client/catnip/render/SpriteShiftEntry";
    private static final String STITCHED = "com/zurrtum/create/client/catnip/render/StitchedSprite";
    private static final String SPRITE = "net/minecraft/client/renderer/texture/TextureAtlasSprite";
    private static final String MACRO = "createBridge$translateCenterRotateTranslate";
    private static final String MACRO_DESC =
            "(L" + VEC + ";L" + DIR + ";L" + DIR + ";FFF)L" + INSTANCE + ';';
    private final ClassIndex classes;
    private final List<String> plain;

    TransformSpecializer(ClassIndex classes) {
        this.classes = classes;
        plain = new ArrayList<>();
        for (ClassNode node : classes.classes().values()) {
            if ((node.access & Opcodes.ACC_ABSTRACT) != 0
                    || !classes.isSubclass(node.name, INSTANCE)) continue;
            boolean custom = false;
            String owner = node.name;
            while (!owner.equals(INSTANCE)) {
                ClassNode current = classes.classes().get(owner);
                if (current.methods.stream()
                        .anyMatch(
                                method ->
                                        Set.of("translate", "center", "rotate", "rotateTo")
                                                .contains(method.name))) custom = true;
                owner = current.superName;
            }
            if (!custom) plain.add(node.name);
        }
        plain.sort(String::compareTo);
        if (plain.remove(INSTANCE)) plain.addFirst(INSTANCE);
    }

    ClassNode rewrite(ClassNode source) {
        ClassNode out = new ClassNode(Opcodes.ASM9);
        source.accept(out);
        if (out.name.equals(INSTANCE)) {
            out.methods.add(rotation());
            out.methods.add(macro());
        }
        if (out.name.equals(SHIFT)) out.methods.add(spriteGuard());
        for (MethodNode method : List.copyOf(out.methods)) {
            if (!method.name.startsWith("createBridge$")) fuse(method);
            position(out.name, method);
            spriteShift(out, method);
        }
        return out;
    }

    private static MethodNode spriteGuard() {
        MethodNode method =
                new MethodNode(Opcodes.ACC_PUBLIC, "createBridge$stableSprites", "()Z", null, null);
        LabelNode no = new LabelNode();
        method.instructions.add(new VarInsnNode(Opcodes.ALOAD, 0));
        method.instructions.add(
                new MethodInsnNode(
                        Opcodes.INVOKEVIRTUAL,
                        "java/lang/Object",
                        "getClass",
                        "()Ljava/lang/Class;",
                        false));
        method.instructions.add(new LdcInsnNode(Type.getObjectType(SHIFT)));
        method.instructions.add(new JumpInsnNode(Opcodes.IF_ACMPNE, no));
        for (String field : List.of("original", "target")) {
            method.instructions.add(new VarInsnNode(Opcodes.ALOAD, 0));
            method.instructions.add(
                    new FieldInsnNode(Opcodes.GETFIELD, SHIFT, field, 'L' + STITCHED + ';'));
            method.instructions.add(new JumpInsnNode(Opcodes.IFNULL, no));
            method.instructions.add(new VarInsnNode(Opcodes.ALOAD, 0));
            method.instructions.add(
                    new FieldInsnNode(Opcodes.GETFIELD, SHIFT, field, 'L' + STITCHED + ';'));
            method.instructions.add(
                    new MethodInsnNode(
                            Opcodes.INVOKEVIRTUAL,
                            "java/lang/Object",
                            "getClass",
                            "()Ljava/lang/Class;",
                            false));
            method.instructions.add(new LdcInsnNode(Type.getObjectType(STITCHED)));
            method.instructions.add(new JumpInsnNode(Opcodes.IF_ACMPNE, no));
            method.instructions.add(new VarInsnNode(Opcodes.ALOAD, 0));
            method.instructions.add(
                    new FieldInsnNode(Opcodes.GETFIELD, SHIFT, field, 'L' + STITCHED + ';'));
            method.instructions.add(
                    new MethodInsnNode(
                            Opcodes.INVOKEVIRTUAL, STITCHED, "get", "()L" + SPRITE + ';', false));
            method.instructions.add(new JumpInsnNode(Opcodes.IFNULL, no));
            method.instructions.add(new VarInsnNode(Opcodes.ALOAD, 0));
            method.instructions.add(
                    new FieldInsnNode(Opcodes.GETFIELD, SHIFT, field, 'L' + STITCHED + ';'));
            method.instructions.add(
                    new MethodInsnNode(
                            Opcodes.INVOKEVIRTUAL, STITCHED, "get", "()L" + SPRITE + ';', false));
            method.instructions.add(
                    new MethodInsnNode(
                            Opcodes.INVOKEVIRTUAL,
                            "java/lang/Object",
                            "getClass",
                            "()Ljava/lang/Class;",
                            false));
            method.instructions.add(new LdcInsnNode(Type.getObjectType(SPRITE)));
            method.instructions.add(new JumpInsnNode(Opcodes.IF_ACMPNE, no));
        }
        method.instructions.add(new InsnNode(Opcodes.ICONST_1));
        method.instructions.add(new InsnNode(Opcodes.IRETURN));
        same(method.instructions, no);
        method.instructions.add(new InsnNode(Opcodes.ICONST_0));
        method.instructions.add(new InsnNode(Opcodes.IRETURN));
        method.maxLocals = 1;
        method.maxStack = 4;
        return method;
    }

    private void spriteShift(ClassNode owner, MethodNode method) {
        if (!classes.isNativeInstance(owner.name)
                || (method.access & Opcodes.ACC_STATIC) != 0
                || !Type.getReturnType(method.desc).equals(Type.getObjectType(owner.name))
                || !method.name.equals("setSpriteShift")
                || !method.desc.startsWith("(L" + SHIFT + ";F")
                || !spriteReads(owner.name, method)) return;
        MethodNode stable =
                new MethodNode(
                        Opcodes.ACC_PRIVATE,
                        "createBridge$stableSpriteShift",
                        method.desc,
                        null,
                        method.exceptions.toArray(String[]::new));
        method.accept(stable);
        stable.access = Opcodes.ACC_PRIVATE;
        stable.name = "createBridge$stableSpriteShift";
        owner.methods.add(stable);
        InsnList prefix = new InsnList();
        LabelNode original = new LabelNode();
        prefix.add(new VarInsnNode(Opcodes.ALOAD, 1));
        prefix.add(new JumpInsnNode(Opcodes.IFNULL, original));
        prefix.add(new VarInsnNode(Opcodes.ALOAD, 1));
        prefix.add(
                new MethodInsnNode(
                        Opcodes.INVOKEVIRTUAL, SHIFT, "createBridge$stableSprites", "()Z", false));
        prefix.add(new JumpInsnNode(Opcodes.IFEQ, original));
        prefix.add(new VarInsnNode(Opcodes.ALOAD, 0));
        int local = 1;
        for (Type argument : Type.getArgumentTypes(method.desc)) {
            prefix.add(new VarInsnNode(argument.getOpcode(Opcodes.ILOAD), local));
            local += argument.getSize();
        }
        prefix.add(
                new MethodInsnNode(
                        Opcodes.INVOKESPECIAL, owner.name, stable.name, stable.desc, false));
        prefix.add(new InsnNode(Opcodes.ARETURN));
        same(prefix, original);
        method.instructions.insert(prefix);
        method.maxStack = Math.max(method.maxStack, local + 2);
    }

    private boolean spriteReads(String owner, MethodNode method) {
        MethodSources sources = new MethodSources(owner, method);
        for (AbstractInsnNode instruction : method.instructions) {
            if (instruction instanceof InvokeDynamicInsnNode
                    || instruction instanceof FieldInsnNode field
                            && (field.getOpcode() == Opcodes.PUTSTATIC
                                    || field.getOpcode() == Opcodes.PUTFIELD
                                            && !classes.isNativeInstance(field.owner)))
                return false;
            if (!(instruction instanceof MethodInsnNode call)) continue;
            if (spriteEntryGetter(call)) {
                if (!spriteParameter(sources, call)) return false;
            } else if (call.owner.equals(SPRITE)
                    && Set.of("getU0", "getU1", "getV0", "getV1").contains(call.name)
                    && call.getOpcode() == Opcodes.INVOKEVIRTUAL
                    && call.desc.equals("()F")) {
                var origins = sources.origins(sources.receiver(call));
                if (origins.size() != 1
                        || !(origins.iterator().next() instanceof MethodInsnNode getter)
                        || !spriteEntryGetter(getter)
                        || !spriteParameter(sources, getter)) return false;
            } else return false;
        }
        return true;
    }

    private static boolean spriteEntryGetter(MethodInsnNode call) {
        return call.getOpcode() == Opcodes.INVOKEVIRTUAL
                && call.owner.equals(SHIFT)
                && (call.name.equals("getOriginal") || call.name.equals("getTarget"))
                && call.desc.equals("()L" + SPRITE + ';');
    }

    private static boolean spriteParameter(MethodSources sources, MethodInsnNode call) {
        var origins = sources.origins(sources.receiver(call));
        return origins.size() == 1
                && origins.iterator().next() instanceof VarInsnNode local
                && local.getOpcode() == Opcodes.ALOAD
                && local.var == 1
                && sources.before(local).getLocal(1).insns.isEmpty();
    }

    private MethodNode rotation() {
        MethodNode method =
                new MethodNode(
                        Opcodes.ACC_PUBLIC, "rotateTo", "(FFFFFF)L" + ROTATE + ';', null, null);
        LabelNode fast = new LabelNode();
        guard(method.instructions, plain, 0, fast);
        method.instructions.add(new VarInsnNode(Opcodes.ALOAD, 0));
        method.instructions.add(new TypeInsnNode(Opcodes.NEW, "org/joml/Quaternionf"));
        method.instructions.add(new InsnNode(Opcodes.DUP));
        method.instructions.add(
                new MethodInsnNode(
                        Opcodes.INVOKESPECIAL, "org/joml/Quaternionf", "<init>", "()V", false));
        floats(method.instructions, 1, 6);
        method.instructions.add(
                new MethodInsnNode(
                        Opcodes.INVOKEVIRTUAL,
                        "org/joml/Quaternionf",
                        "rotationTo",
                        "(FFFFFF)Lorg/joml/Quaternionf;",
                        false));
        method.instructions.add(
                new MethodInsnNode(
                        Opcodes.INVOKEVIRTUAL,
                        INSTANCE,
                        "rotate",
                        "(Lorg/joml/Quaternionfc;)L" + INSTANCE + ';',
                        false));
        method.instructions.add(new InsnNode(Opcodes.ARETURN));
        same(method.instructions, fast);
        pose(method.instructions);
        floats(method.instructions, 1, 6);
        rotationCall(method.instructions);
        method.instructions.add(new InsnNode(Opcodes.POP));
        method.instructions.add(new VarInsnNode(Opcodes.ALOAD, 0));
        method.instructions.add(new InsnNode(Opcodes.ARETURN));
        method.maxLocals = 7;
        method.maxStack = 16;
        return method;
    }

    private MethodNode macro() {
        MethodNode method = new MethodNode(Opcodes.ACC_PUBLIC, MACRO, MACRO_DESC, null, null);
        LabelNode knownOwner = new LabelNode(), fast = new LabelNode(), original = new LabelNode();
        guard(method.instructions, plain, 0, knownOwner);
        method.instructions.add(new JumpInsnNode(Opcodes.GOTO, original));
        same(method.instructions, knownOwner);
        method.instructions.add(new VarInsnNode(Opcodes.ALOAD, 2));
        method.instructions.add(new JumpInsnNode(Opcodes.IFNULL, original));
        method.instructions.add(new VarInsnNode(Opcodes.ALOAD, 3));
        method.instructions.add(new JumpInsnNode(Opcodes.IFNULL, original));
        guard(
                method.instructions,
                List.of(
                        "net/minecraft/core/BlockPos",
                        VEC,
                        "net/minecraft/core/BlockPos$MutableBlockPos"),
                1,
                fast);
        same(method.instructions, original);
        method.instructions.add(new VarInsnNode(Opcodes.ALOAD, 0));
        method.instructions.add(new VarInsnNode(Opcodes.ALOAD, 1));
        method.instructions.add(
                new MethodInsnNode(
                        Opcodes.INVOKEVIRTUAL,
                        INSTANCE,
                        "translate",
                        "(L" + VEC + ";)L" + TRANSLATE + ';',
                        false));
        method.instructions.add(new TypeInsnNode(Opcodes.CHECKCAST, INSTANCE));
        method.instructions.add(
                new MethodInsnNode(
                        Opcodes.INVOKEVIRTUAL, INSTANCE, "center", "()L" + TRANSLATE + ';', false));
        method.instructions.add(new TypeInsnNode(Opcodes.CHECKCAST, INSTANCE));
        method.instructions.add(new VarInsnNode(Opcodes.ALOAD, 2));
        method.instructions.add(new VarInsnNode(Opcodes.ALOAD, 3));
        method.instructions.add(
                new MethodInsnNode(
                        Opcodes.INVOKEVIRTUAL,
                        INSTANCE,
                        "rotateTo",
                        "(L" + DIR + ";L" + DIR + ";)L" + ROTATE + ';',
                        false));
        method.instructions.add(new TypeInsnNode(Opcodes.CHECKCAST, INSTANCE));
        floats(method.instructions, 4, 3);
        method.instructions.add(
                new MethodInsnNode(
                        Opcodes.INVOKEVIRTUAL,
                        INSTANCE,
                        "translate",
                        "(FFF)L" + INSTANCE + ';',
                        false));
        method.instructions.add(new InsnNode(Opcodes.ARETURN));
        same(method.instructions, fast);
        // Enum and exact vanilla coordinate getters are evaluated before mutating the pose.
        String[] coordinates = {"getX", "getY", "getZ"};
        for (int i = 0; i < 3; i++) {
            method.instructions.add(new VarInsnNode(Opcodes.ALOAD, 1));
            method.instructions.add(
                    new MethodInsnNode(Opcodes.INVOKEVIRTUAL, VEC, coordinates[i], "()I", false));
            method.instructions.add(new InsnNode(Opcodes.I2F));
            method.instructions.add(new VarInsnNode(Opcodes.FSTORE, 7 + i));
        }
        String[] steps = {"getStepX", "getStepY", "getStepZ"};
        for (int owner = 2; owner <= 3; owner++)
            for (int i = 0; i < 3; i++) {
                method.instructions.add(new VarInsnNode(Opcodes.ALOAD, owner));
                method.instructions.add(
                        new MethodInsnNode(Opcodes.INVOKEVIRTUAL, DIR, steps[i], "()I", false));
                method.instructions.add(new InsnNode(Opcodes.I2F));
                method.instructions.add(new VarInsnNode(Opcodes.FSTORE, 10 + (owner - 2) * 3 + i));
            }
        pose(method.instructions);
        floats(method.instructions, 7, 3);
        matrixCall(method.instructions, "translate", "(FFF)" + MATRIX_DESC);
        for (int i = 0; i < 3; i++) method.instructions.add(new LdcInsnNode(0.5f));
        matrixCall(method.instructions, "translate", "(FFF)" + MATRIX_DESC);
        floats(method.instructions, 10, 6);
        rotationCall(method.instructions);
        floats(method.instructions, 4, 3);
        matrixCall(method.instructions, "translate", "(FFF)" + MATRIX_DESC);
        method.instructions.add(new InsnNode(Opcodes.POP));
        method.instructions.add(new VarInsnNode(Opcodes.ALOAD, 0));
        method.instructions.add(new InsnNode(Opcodes.ARETURN));
        method.maxLocals = 16;
        method.maxStack = 20;
        return method;
    }

    private void fuse(MethodNode method) {
        MethodFlow flow = null;
        for (AbstractInsnNode instruction : method.instructions.toArray()) {
            if (!(instruction instanceof MethodInsnNode translate)
                    || !classes.isSubclass(translate.owner, INSTANCE)
                    || !translate.name.equals("translate")
                    || !translate.desc.equals("(L" + VEC + ";)L" + TRANSLATE + ';')) continue;
            if (flow == null) flow = new MethodFlow(method);
            List<AbstractInsnNode> middle = new ArrayList<>();
            AbstractInsnNode cursor = flow.nextExecutable(translate);
            if (!(cursor instanceof TypeInsnNode cast)
                    || cast.getOpcode() != Opcodes.CHECKCAST
                    || !cast.desc.equals(INSTANCE)) continue;
            middle.add(cursor);
            cursor = flow.nextExecutable(cursor);
            if (!(cursor instanceof MethodInsnNode center)
                    || !center.owner.equals(INSTANCE)
                    || !center.name.equals("center")) continue;
            middle.add(cursor);
            cursor = flow.nextExecutable(cursor);
            if (!(cursor instanceof TypeInsnNode cast2)
                    || cast2.getOpcode() != Opcodes.CHECKCAST
                    || !cast2.desc.equals(INSTANCE)) continue;
            middle.add(cursor);
            cursor = flow.nextExecutable(cursor);
            while (cursor != null && pureArgument(cursor)) cursor = flow.nextExecutable(cursor);
            if (!(cursor instanceof MethodInsnNode rotate)
                    || !rotate.owner.equals(INSTANCE)
                    || !rotate.name.equals("rotateTo")
                    || !rotate.desc.equals("(L" + DIR + ";L" + DIR + ";)L" + ROTATE + ';'))
                continue;
            middle.add(cursor);
            cursor = flow.nextExecutable(cursor);
            if (!(cursor instanceof TypeInsnNode cast3)
                    || cast3.getOpcode() != Opcodes.CHECKCAST
                    || !cast3.desc.equals(INSTANCE)) continue;
            middle.add(cursor);
            cursor = flow.nextExecutable(cursor);
            while (cursor != null && pureArgument(cursor)) cursor = flow.nextExecutable(cursor);
            if (!(cursor instanceof MethodInsnNode end)
                    || !end.owner.equals(INSTANCE)
                    || !end.name.equals("translate")
                    || !end.desc.equals("(FFF)L" + INSTANCE + ';')) continue;
            method.instructions.remove(translate);
            for (AbstractInsnNode remove : middle) method.instructions.remove(remove);
            end.name = MACRO;
            end.desc = MACRO_DESC;
            method.maxStack += 8;
        }
    }

    private static boolean pureArgument(AbstractInsnNode node) {
        int op = node.getOpcode();
        if (node instanceof VarInsnNode) return op >= Opcodes.ILOAD && op <= Opcodes.ALOAD;
        if (node instanceof LdcInsnNode value) return value.cst instanceof Number;
        if (node instanceof FieldInsnNode field)
            return op == Opcodes.GETSTATIC
                    && field.owner.equals(DIR)
                    && field.desc.equals('L' + DIR + ';');
        return op >= Opcodes.ICONST_M1 && op <= Opcodes.DCONST_1
                || op == Opcodes.FADD
                || op == Opcodes.FSUB
                || op == Opcodes.FMUL
                || op == Opcodes.FNEG;
    }

    private void position(String owner, MethodNode method) {
        if (!method.name.equals("position")
                || !method.desc.equals("(L" + VEC + ";)L" + owner + ';')
                || !classes.isNativeInstance(owner)
                || !coordinateStores(owner, method)) return;
        InsnList prefix = new InsnList();
        LabelNode fast = new LabelNode(), body = new LabelNode();
        LabelNode knownOwner = new LabelNode();
        guard(prefix, List.of(owner), 0, knownOwner);
        prefix.add(new JumpInsnNode(Opcodes.GOTO, body));
        same(prefix, knownOwner);
        guard(
                prefix,
                List.of(
                        "net/minecraft/core/BlockPos",
                        VEC,
                        "net/minecraft/core/BlockPos$MutableBlockPos"),
                1,
                fast);
        prefix.add(new JumpInsnNode(Opcodes.GOTO, body));
        same(prefix, fast);
        prefix.add(new VarInsnNode(Opcodes.ALOAD, 0));
        for (String coord : List.of("getX", "getY", "getZ")) {
            prefix.add(new VarInsnNode(Opcodes.ALOAD, 1));
            prefix.add(new MethodInsnNode(Opcodes.INVOKEVIRTUAL, VEC, coord, "()I", false));
            prefix.add(new InsnNode(Opcodes.I2F));
        }
        prefix.add(
                new MethodInsnNode(
                        Opcodes.INVOKEVIRTUAL, owner, "position", "(FFF)L" + owner + ';', false));
        prefix.add(new InsnNode(Opcodes.ARETURN));
        same(prefix, body);
        method.instructions.insert(prefix);
        method.maxStack = Math.max(method.maxStack, 8);
    }

    private boolean coordinateStores(String owner, MethodNode method) {
        MethodNode floats = classes.findMethod(owner, "position", "(FFF)L" + owner + ';');
        if (floats == null
                || (method.access
                                & (Opcodes.ACC_STATIC | Opcodes.ACC_NATIVE | Opcodes.ACC_ABSTRACT))
                        != 0
                || (floats.access
                                & (Opcodes.ACC_STATIC | Opcodes.ACC_NATIVE | Opcodes.ACC_ABSTRACT))
                        != 0
                || (floats.access & Opcodes.ACC_PUBLIC) == 0
                || ((method.access | floats.access) & Opcodes.ACC_SYNCHRONIZED) != 0
                || !method.tryCatchBlocks.isEmpty()
                || !floats.tryCatchBlocks.isEmpty()) return false;
        AbstractInsnNode[] coordinates = executable(method);
        AbstractInsnNode[] scalars = executable(floats);
        if (coordinates.length != 17 || scalars.length != 11) return false;
        String[] getters = {"getX", "getY", "getZ"};
        for (int i = 0; i < 3; i++) {
            int coordinate = i * 5, scalar = i * 3;
            if (!load(coordinates[coordinate], Opcodes.ALOAD, 0)
                    || !load(coordinates[coordinate + 1], Opcodes.ALOAD, 1)
                    || !(coordinates[coordinate + 2] instanceof MethodInsnNode getter)
                    || getter.getOpcode() != Opcodes.INVOKEVIRTUAL
                    || !getter.owner.equals(VEC)
                    || !getter.name.equals(getters[i])
                    || !getter.desc.equals("()I")
                    || coordinates[coordinate + 3].getOpcode() != Opcodes.I2F
                    || !load(scalars[scalar], Opcodes.ALOAD, 0)
                    || !load(scalars[scalar + 1], Opcodes.FLOAD, i + 1)
                    || !(coordinates[coordinate + 4] instanceof FieldInsnNode first)
                    || first.getOpcode() != Opcodes.PUTFIELD
                    || !first.desc.equals("F")
                    || !(scalars[scalar + 2] instanceof FieldInsnNode second)
                    || second.getOpcode() != Opcodes.PUTFIELD
                    || !classes.resolveField(new FieldKey(first.owner, first.name, first.desc))
                            .equals(
                                    classes.resolveField(
                                            new FieldKey(second.owner, second.name, second.desc))))
                return false;
        }
        return load(coordinates[15], Opcodes.ALOAD, 0)
                && coordinates[16].getOpcode() == Opcodes.ARETURN
                && load(scalars[9], Opcodes.ALOAD, 0)
                && scalars[10].getOpcode() == Opcodes.ARETURN;
    }

    private static AbstractInsnNode[] executable(MethodNode method) {
        return Arrays.stream(method.instructions.toArray())
                .filter(instruction -> instruction.getOpcode() >= 0)
                .toArray(AbstractInsnNode[]::new);
    }

    private static boolean load(AbstractInsnNode instruction, int opcode, int local) {
        return instruction instanceof VarInsnNode variable
                && variable.getOpcode() == opcode
                && variable.var == local;
    }

    private static void guard(InsnList out, List<String> types, int local, LabelNode target) {
        for (String type : types) {
            out.add(new VarInsnNode(Opcodes.ALOAD, local));
            out.add(
                    new MethodInsnNode(
                            Opcodes.INVOKEVIRTUAL,
                            "java/lang/Object",
                            "getClass",
                            "()Ljava/lang/Class;",
                            false));
            out.add(new LdcInsnNode(Type.getObjectType(type)));
            out.add(new JumpInsnNode(Opcodes.IF_ACMPEQ, target));
        }
    }

    private static void same(InsnList out, LabelNode label) {
        out.add(label);
        out.add(new FrameNode(Opcodes.F_SAME, 0, null, 0, null));
    }

    private static void pose(InsnList out) {
        out.add(new VarInsnNode(Opcodes.ALOAD, 0));
        out.add(new FieldInsnNode(Opcodes.GETFIELD, INSTANCE, "pose", MATRIX_DESC));
    }

    private static void floats(InsnList out, int first, int count) {
        for (int i = 0; i < count; i++) out.add(new VarInsnNode(Opcodes.FLOAD, first + i));
    }

    private static void rotationCall(InsnList out) {
        out.add(
                new MethodInsnNode(
                        Opcodes.INVOKESTATIC,
                        JomlOperations.PRIMITIVE_TRANSFORMS,
                        "rotateTo",
                        "(" + MATRIX_DESC + "FFFFFF)" + MATRIX_DESC,
                        false));
    }

    private static void matrixCall(InsnList out, String name, String desc) {
        out.add(new MethodInsnNode(Opcodes.INVOKEVIRTUAL, MATRIX, name, desc, false));
    }
}
