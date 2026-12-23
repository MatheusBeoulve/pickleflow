package io.github.pickleflow.glue.model.api;

import org.jspecify.annotations.Nullable;

import java.util.List;
import java.util.Objects;

/**
 * A JVM type as glue declares it, whatever a host read it from: a primitive, {@code void}, a class with its type
 * arguments, an array, a type variable or a wildcard. Two types are equal when they are the same type; annotations on
 * types are no part of it.
 *
 * <ul>
 *   <li>{@link Kind#PRIMITIVE}: {@code name} is the keyword, such as {@code int}.</li>
 *   <li>{@link Kind#VOID}: {@code name} is {@code void}.</li>
 *   <li>{@link Kind#CLASS}: {@code name} is the binary name, such as {@code com.acme.Cart$Line};
 *       {@code arguments} are its type arguments, empty when raw or not generic.</li>
 *   <li>{@link Kind#ARRAY}: {@code component} is the element type; {@code name} is empty.</li>
 *   <li>{@link Kind#TYPE_VARIABLE}: {@code name} is the variable's name; {@code arguments} are its bounds.</li>
 *   <li>{@link Kind#WILDCARD}: {@code name} is {@code ?}, {@code ? extends} or {@code ? super};
 *       {@code arguments} hold the bound, if any.</li>
 *   <li>{@link Kind#UNRESOLVED}: a type the host cannot resolve, such as one being typed; {@code name} is its text.
 *       It equals no other type.</li>
 * </ul>
 *
 * @param kind      what it is
 * @param name      its name, as its kind says
 * @param arguments its type arguments, bounds, or wildcard bound, as its kind says
 * @param component an array's element type, else {@code null}
 * @since 0.1.0
 */
public record JvmType(Kind kind, String name, List<JvmType> arguments, @Nullable JvmType component) {

    /** What a type is. */
    public enum Kind {
        /** A primitive type. */
        PRIMITIVE,
        /** {@code void}. */
        VOID,
        /** A class, interface, enum, record or annotation type. */
        CLASS,
        /** An array. */
        ARRAY,
        /** A type variable. */
        TYPE_VARIABLE,
        /** A wildcard type argument. */
        WILDCARD,
        /** A type that cannot be resolved. */
        UNRESOLVED
    }

    /**
     * @throws NullPointerException     if a component but {@code component} is {@code null}
     * @throws IllegalArgumentException if an array has no component, or another kind has one
     */
    public JvmType {
        Objects.requireNonNull(kind, "kind");
        Objects.requireNonNull(name, "name");
        arguments = List.copyOf(arguments);
        if ((kind == Kind.ARRAY && component == null) || (kind != Kind.ARRAY && component != null)) {
            throw new IllegalArgumentException(kind == Kind.ARRAY
                    ? "an array type needs its component type"
                    : "only an array type has a component type");
        }
    }
}
