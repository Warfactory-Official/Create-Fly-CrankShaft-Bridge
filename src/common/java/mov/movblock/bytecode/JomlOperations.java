package mov.movblock.bytecode;

import org.objectweb.asm.Opcodes;
import org.objectweb.asm.Type;
import org.objectweb.asm.tree.MethodInsnNode;

import java.util.Arrays;
import java.util.Set;

final class JomlOperations {
    static final String PRIMITIVE_TRANSFORMS = "mov/movblock/runtime/PrimitiveTransforms";

    static boolean primitiveTransform(MethodInsnNode call) {
        return call.getOpcode() == Opcodes.INVOKESTATIC
                && call.owner.equals(PRIMITIVE_TRANSFORMS)
                && call.name.equals("rotateTo")
                && call.desc.equals("(Lorg/joml/Matrix4f;FFFFFF)Lorg/joml/Matrix4f;");
    }

    private static final Set<String> IN_PLACE =
            Set.of(
                    "identity",
                    "zero",
                    "set",
                    "set3x3",
                    "set4x3",
                    "setTransposed",
                    "setFromUnnormalized",
                    "translation",
                    "translate",
                    "translateLocal",
                    "rotation",
                    "rotationX",
                    "rotationY",
                    "rotationZ",
                    "rotationXYZ",
                    "rotationYXZ",
                    "rotationZYX",
                    "rotate",
                    "rotateX",
                    "rotateY",
                    "rotateZ",
                    "rotateXYZ",
                    "rotateYXZ",
                    "rotateZYX",
                    "rotateAround",
                    "rotateLocal",
                    "rotateLocalX",
                    "rotateLocalY",
                    "rotateLocalZ",
                    "rotateTo",
                    "rotationTo",
                    "rotateAxis",
                    "rotationAxis",
                    "scale",
                    "scaleLocal",
                    "scaling",
                    "mul",
                    "mulLocal",
                    "mulAffine",
                    "mulAffineR",
                    "mulTranslationAffine",
                    "normalize",
                    "normalize3x3",
                    "invert",
                    "invertAffine",
                    "transpose",
                    "transpose3x3",
                    "conjugate",
                    "difference",
                    "premul");

    static boolean readonlyType(Type type) {
        return type.getSort() == Type.OBJECT
                && Set.of(
                                "org/joml/Matrix4fc",
                                "org/joml/Matrix3fc",
                                "org/joml/Quaternionfc",
                                "org/joml/Vector2fc",
                                "org/joml/Vector3fc",
                                "org/joml/Vector4fc")
                        .contains(type.getInternalName());
    }

    static boolean mutableType(Type type) {
        return type.getSort() == Type.OBJECT
                && Set.of(
                                "org/joml/Matrix4f",
                                "org/joml/Matrix3f",
                                "org/joml/Quaternionf",
                                "org/joml/Vector2f",
                                "org/joml/Vector3f",
                                "org/joml/Vector4f")
                        .contains(type.getInternalName());
    }

    static boolean inPlace(MethodInsnNode call) {
        if (primitiveTransform(call)) return true;
        Type result = Type.getReturnType(call.desc);
        return call.owner.startsWith("org/joml/")
                && IN_PLACE.contains(call.name)
                && mutableType(result)
                && Arrays.stream(Type.getArgumentTypes(call.desc))
                        .noneMatch(JomlOperations::mutableType);
    }

    static boolean readonlyReceiver(MethodInsnNode call) {
        Type result = Type.getReturnType(call.desc);
        return readonlyType(Type.getObjectType(call.owner))
                || call.owner.equals("org/joml/Matrix4f")
                        && Set.of("transformPosition", "transformDirection", "transformProject")
                                .contains(call.name)
                        && Set.of(
                                        "(FFFLorg/joml/Vector3f;)Lorg/joml/Vector3f;",
                                        "(Lorg/joml/Vector3fc;Lorg/joml/Vector3f;)Lorg/joml/Vector3f;",
                                        "(Lorg/joml/Vector3f;)Lorg/joml/Vector3f;")
                                .contains(call.desc)
                || call.owner.startsWith("org/joml/")
                        && Type.getArgumentTypes(call.desc).length == 0
                        && result.getSort() > Type.VOID
                        && result.getSort() < Type.ARRAY;
    }
}
