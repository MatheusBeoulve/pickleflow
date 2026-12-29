package io.github.pickleflow.indexer.internal;

import io.github.pickleflow.glue.model.api.JvmType;
import io.github.pickleflow.glue.rules.JvmTypes;
import org.jboss.jandex.ArrayType;
import org.jboss.jandex.ClassType;
import org.jboss.jandex.DotName;
import org.jboss.jandex.ParameterizedType;
import org.jboss.jandex.PrimitiveType;
import org.jboss.jandex.Type;
import org.jboss.jandex.TypeVariable;
import org.jboss.jandex.VoidType;
import org.jboss.jandex.WildcardType;

import java.util.ArrayList;
import java.util.List;

/**
 * Converts between Jandex {@link Type}s and the glue model's {@link JvmType}s.
 */
final class JandexTypes {

    private JandexTypes() {}

    /**
     * @param type a Jandex type
     * @return the same type, without its type annotations
     */
    static JvmType jvm(Type type) {
        return switch (type.kind()) {
            case VOID -> JvmTypes.primitive("void");
            case PRIMITIVE -> JvmTypes.primitive(type.asPrimitiveType().name().toString());
            case CLASS -> JvmTypes.classType(type.name().toString(), List.of());
            case PARAMETERIZED_TYPE -> JvmTypes.classType(type.name().toString(),
                    jvm(type.asParameterizedType().arguments()));
            case ARRAY -> {
                JvmType array = jvm(type.asArrayType().constituent());
                for (int i = 0; i < type.asArrayType().dimensions(); i++) {
                    array = JvmTypes.arrayOf(array);
                }
                yield array;
            }
            case TYPE_VARIABLE -> new JvmType(JvmType.Kind.TYPE_VARIABLE, type.asTypeVariable().identifier(),
                    jvm(type.asTypeVariable().bounds()), null);
            case TYPE_VARIABLE_REFERENCE -> new JvmType(JvmType.Kind.TYPE_VARIABLE,
                    type.asTypeVariableReference().identifier(), List.of(), null);
            case UNRESOLVED_TYPE_VARIABLE -> new JvmType(JvmType.Kind.TYPE_VARIABLE,
                    type.asUnresolvedTypeVariable().identifier(), List.of(), null);
            case WILDCARD_TYPE -> {
                WildcardType wildcard = type.asWildcardType();
                Type superBound = wildcard.superBound();
                Type extendsBound = wildcard.extendsBound();
                if (superBound != null) {
                    yield new JvmType(JvmType.Kind.WILDCARD, "? super", List.of(jvm(superBound)), null);
                }
                yield extendsBound == null || extendsBound.name().equals(DotName.OBJECT_NAME)
                        ? new JvmType(JvmType.Kind.WILDCARD, "?", List.of(), null)
                        : new JvmType(JvmType.Kind.WILDCARD, "? extends", List.of(jvm(extendsBound)), null);
            }
        };
    }

    /**
     * @param type a glue model type
     * @return the same type for Jandex, the generated code's descriptors and casts are written from
     */
    static Type jandex(JvmType type) {
        return switch (type.kind()) {
            case VOID -> VoidType.VOID;
            case PRIMITIVE -> switch (type.name()) {
                case "boolean" -> PrimitiveType.BOOLEAN;
                case "byte" -> PrimitiveType.BYTE;
                case "short" -> PrimitiveType.SHORT;
                case "char" -> PrimitiveType.CHAR;
                case "int" -> PrimitiveType.INT;
                case "long" -> PrimitiveType.LONG;
                case "float" -> PrimitiveType.FLOAT;
                case "double" -> PrimitiveType.DOUBLE;
                default -> throw new IllegalArgumentException("not a primitive type: " + type.name());
            };
            case CLASS -> type.arguments().isEmpty() ? ClassType.create(DotName.createSimple(type.name()))
                    : ParameterizedType.create(DotName.createSimple(type.name()),
                            jandex(type.arguments()).toArray(Type[]::new), null);
            case ARRAY -> {
                JvmType component = type.component();
                if (component == null) {
                    throw new IllegalArgumentException("an array type without its component type");
                }
                yield ArrayType.create(jandex(component), 1);
            }
            case TYPE_VARIABLE -> {
                TypeVariable.Builder variable = TypeVariable.builder(type.name());
                for (Type bound : jandex(type.arguments())) {
                    variable.addBound(bound);
                }
                yield variable.build();
            }
            case WILDCARD -> type.arguments().isEmpty() ? WildcardType.UNBOUNDED
                    : type.name().equals("? super") ? WildcardType.createLowerBound(jandex(type.arguments().get(0)))
                    : WildcardType.createUpperBound(jandex(type.arguments().get(0)));
            case UNRESOLVED -> ClassType.OBJECT_TYPE;
        };
    }

    private static List<JvmType> jvm(List<Type> types) {
        List<JvmType> converted = new ArrayList<>(types.size());
        for (Type type : types) {
            converted.add(jvm(type));
        }
        return converted;
    }

    private static List<Type> jandex(List<JvmType> types) {
        List<Type> converted = new ArrayList<>(types.size());
        for (JvmType type : types) {
            converted.add(jandex(type));
        }
        return converted;
    }
}
