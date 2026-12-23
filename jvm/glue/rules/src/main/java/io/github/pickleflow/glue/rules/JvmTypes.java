package io.github.pickleflow.glue.rules;

import io.github.pickleflow.glue.model.api.JvmType;

import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * Names of {@link JvmType}s as the glue rules compare and show them.
 *
 * @since 0.1.0
 */
public final class JvmTypes {

    private static final Map<String, String> BOXED = Map.of(
            "boolean", "java.lang.Boolean",
            "byte", "java.lang.Byte",
            "short", "java.lang.Short",
            "char", "java.lang.Character",
            "int", "java.lang.Integer",
            "long", "java.lang.Long",
            "float", "java.lang.Float",
            "double", "java.lang.Double");

    private JvmTypes() {}

    /**
     * @param name a primitive's keyword, such as {@code int}
     * @return the primitive type
     */
    public static JvmType primitive(String name) {
        return new JvmType(name.equals("void") ? JvmType.Kind.VOID : JvmType.Kind.PRIMITIVE, name, List.of(), null);
    }

    /**
     * @param binaryName a class's binary name
     * @param arguments  its type arguments
     * @return the class type
     */
    public static JvmType classType(String binaryName, List<JvmType> arguments) {
        return new JvmType(JvmType.Kind.CLASS, binaryName, arguments, null);
    }

    /**
     * @param component the element type
     * @return the array type
     */
    public static JvmType arrayOf(JvmType component) {
        return new JvmType(JvmType.Kind.ARRAY, "", List.of(), component);
    }

    /**
     * The erased type's canonical name: {@code java.util.List} for {@code List<String>}, {@code com.acme.Cart.Line}
     * for a nested class, {@code int[]}, a type variable's first bound.
     *
     * @param type a type
     * @return its erasure's canonical name
     */
    public static String erased(JvmType type) {
        return switch (type.kind()) {
            case CLASS -> type.name().replace('$', '.');
            case ARRAY -> erased(component(type)) + "[]";
            case PRIMITIVE, VOID, UNRESOLVED -> type.name();
            case TYPE_VARIABLE -> type.arguments().isEmpty() ? "java.lang.Object" : erased(type.arguments().get(0));
            case WILDCARD -> type.arguments().isEmpty() || type.name().equals("? super")
                    ? "java.lang.Object" : erased(type.arguments().get(0));
        };
    }

    /**
     * The name a person reads a type by: a class's simple name ({@code Line} for {@code com.acme.Cart$Line}), else
     * its {@link #erased erasure}.
     *
     * @param type a type
     * @return its simple name
     */
    public static String simple(JvmType type) {
        if (type.kind() != JvmType.Kind.CLASS) {
            return erased(type);
        }
        String full = type.name();
        int separator = Math.max(full.lastIndexOf('.'), full.lastIndexOf('$'));
        return separator >= 0 ? full.substring(separator + 1) : full;
    }

    /**
     * @param type a type
     * @return it as written in Java, with canonical names and type arguments, for messages
     */
    public static String display(JvmType type) {
        return switch (type.kind()) {
            case CLASS -> type.name().replace('$', '.') + (type.arguments().isEmpty() ? ""
                    : type.arguments().stream().map(JvmTypes::display).collect(Collectors.joining(", ", "<", ">")));
            case ARRAY -> display(component(type)) + "[]";
            case PRIMITIVE, VOID, UNRESOLVED, TYPE_VARIABLE -> type.name();
            case WILDCARD -> type.arguments().isEmpty() ? "?" : type.name() + " " + display(type.arguments().get(0));
        };
    }

    /**
     * @param type          a type
     * @param canonicalName a canonical class name, such as {@code java.lang.String}, or a primitive's keyword
     * @return whether the type's erasure is it
     */
    public static boolean is(JvmType type, String canonicalName) {
        return erased(type).equals(canonicalName);
    }

    /**
     * @param first  a type
     * @param second another
     * @return whether they are one type, or a primitive and its box, with the same type arguments
     */
    public static boolean sameOrBoxed(JvmType first, JvmType second) {
        String a = erased(first);
        String b = erased(second);
        if (!BOXED.getOrDefault(a, a).equals(BOXED.getOrDefault(b, b))) {
            return false;
        }
        return parameterized(first) == parameterized(second)
                && (!parameterized(first) || first.arguments().equals(second.arguments()));
    }

    /**
     * @param type a type
     * @return whether it is a class type with type arguments
     */
    public static boolean parameterized(JvmType type) {
        return type.kind() == JvmType.Kind.CLASS && !type.arguments().isEmpty();
    }

    private static JvmType component(JvmType array) {
        JvmType component = array.component();
        if (component == null) {
            throw new IllegalArgumentException("an array type without its component type");
        }
        return component;
    }
}
