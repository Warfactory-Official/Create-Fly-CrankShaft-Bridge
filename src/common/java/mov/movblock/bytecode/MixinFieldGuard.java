package mov.movblock.bytecode;

import org.objectweb.asm.Type;
import org.objectweb.asm.tree.AnnotationNode;
import org.objectweb.asm.tree.ClassNode;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** Generated Mixin field access must not bypass the native field or object-alias conversion. */
public final class MixinFieldGuard {
    public void verify(
            ClassNode node, ClassIndex classes, Map<FieldKey, NativeField> nativeFields) {
        List<String> targets = targets(node);
        if (targets.isEmpty()) {
            return;
        }
        verifyMembers(node, classes, nativeFields, targets);
    }

    public static List<String> targets(ClassNode node) {
        List<String> targets = new ArrayList<>();
        for (AnnotationNode annotation :
                annotations(node.visibleAnnotations, node.invisibleAnnotations)) {
            if (!annotation.desc.equals("Lorg/spongepowered/asm/mixin/Mixin;")) {
                continue;
            }
            for (Object value : values(annotation, "value")) {
                if (value instanceof Type type) {
                    targets.add(type.getInternalName());
                }
            }
            for (Object value : values(annotation, "targets")) {
                if (value instanceof String type) {
                    targets.add(type.replace('.', '/'));
                }
            }
        }
        return targets;
    }

    private static void verifyMembers(
            ClassNode node,
            ClassIndex classes,
            Map<FieldKey, NativeField> nativeFields,
            List<String> targets) {
        for (var field : node.fields) {
            for (var annotation :
                    annotations(field.visibleAnnotations, field.invisibleAnnotations)) {
                if (!annotation.desc.equals("Lorg/spongepowered/asm/mixin/Shadow;")) {
                    continue;
                }
                List<Object> prefixes = values(annotation, "prefix");
                String prefix = prefixes.isEmpty() ? "shadow$" : (String) prefixes.getFirst();
                String name =
                        field.name.startsWith(prefix)
                                ? field.name.substring(prefix.length())
                                : field.name;
                verify(node.name, targets, name, field.desc, classes, nativeFields);
                for (Object alias : values(annotation, "aliases")) {
                    verify(node.name, targets, (String) alias, field.desc, classes, nativeFields);
                }
            }
        }
        for (var method : node.methods) {
            for (var annotation :
                    annotations(method.visibleAnnotations, method.invisibleAnnotations)) {
                if (!annotation.desc.equals("Lorg/spongepowered/asm/mixin/gen/Accessor;")) {
                    continue;
                }
                List<Object> names = values(annotation, "value");
                String name =
                        names.isEmpty() || names.getFirst().equals("")
                                ? inferredName(method.name)
                                : (String) names.getFirst();
                Type result = Type.getReturnType(method.desc);
                String descriptor =
                        result.equals(Type.VOID_TYPE)
                                ? Type.getArgumentTypes(method.desc)[0].getDescriptor()
                                : result.getDescriptor();
                verify(
                        node.name + '.' + method.name,
                        targets,
                        name,
                        descriptor,
                        classes,
                        nativeFields);
            }
        }
    }

    private static void verify(
            String location,
            List<String> targets,
            String name,
            String descriptor,
            ClassIndex classes,
            Map<FieldKey, NativeField> nativeFields) {
        for (String target : targets) {
            FieldKey field = classes.resolveField(new FieldKey(target, name, descriptor));
            if (nativeFields.containsKey(field)) {
                throw new IllegalArgumentException(
                        "Mixin shadow/accessor needs native conversion at "
                                + location
                                + ": "
                                + field);
            }
        }
    }

    private static String inferredName(String method) {
        String name =
                method.startsWith("get") || method.startsWith("set")
                        ? method.substring(3)
                        : method.startsWith("is") ? method.substring(2) : "";
        if (name.isEmpty()) {
            throw new IllegalArgumentException("Cannot infer accessor field from " + method);
        }
        if (name.length() > 1
                && Character.isUpperCase(name.charAt(0))
                && Character.isUpperCase(name.charAt(1))) {
            return name;
        }
        return Character.toLowerCase(name.charAt(0)) + name.substring(1);
    }

    private static List<AnnotationNode> annotations(
            List<AnnotationNode> visible, List<AnnotationNode> invisible) {
        List<AnnotationNode> result = new ArrayList<>();
        if (visible != null) {
            result.addAll(visible);
        }
        if (invisible != null) {
            result.addAll(invisible);
        }
        return result;
    }

    private static List<Object> values(AnnotationNode annotation, String name) {
        if (annotation.values == null) {
            return List.of();
        }
        for (int i = 0; i < annotation.values.size(); i += 2) {
            if (annotation.values.get(i).equals(name)) {
                Object value = annotation.values.get(i + 1);
                if (value instanceof List<?> list) {
                    return List.copyOf(list);
                }
                return List.of(value);
            }
        }
        return List.of();
    }
}
