package io.github.pickleflow.gherkin.model.tag;

import org.jspecify.annotations.Nullable;

import java.util.List;
import java.util.Locale;
import java.util.Objects;

/**
 * The type of a {@link TagAttribute}, as data: one of the types a Java annotation attribute may have, or an array of
 * one.
 *
 * @param kind      what values it takes
 * @param array     whether it is an array of {@code kind}
 * @param name      the type as a schema writes it, without {@code []}: {@code int}, {@code String}, {@code Class}, an
 *                  enum's or a nested annotation's simple name
 * @param constants the constants of an {@link Kind#ENUM}, in declaration order; empty for other kinds
 * @param nested    the tag type of a {@link Kind#TAG}; {@code null} for other kinds
 * @since 0.1.0
 */
public record AttributeType(Kind kind, boolean array, String name, List<String> constants, @Nullable TagType nested) {

    /** What values an attribute takes. */
    public enum Kind {
        /** Text. */
        STRING,
        /** One character. */
        CHAR,
        /** {@code true} or {@code false}. */
        BOOLEAN,
        /** A whole number in the range of {@code byte}. */
        BYTE,
        /** A whole number in the range of {@code short}. */
        SHORT,
        /** A whole number in the range of {@code int}. */
        INT,
        /** A whole number in the range of {@code long}. */
        LONG,
        /** A number in the range of {@code float}. */
        FLOAT,
        /** A number in the range of {@code double}. */
        DOUBLE,
        /** One of the {@link AttributeType#constants() constants} of an enum. */
        ENUM,
        /** A class, by its qualified name. */
        CLASS,
        /** A nested tag of the {@link AttributeType#nested() nested} type. */
        TAG;

        /** @return whether its values are numbers */
        public boolean isNumber() {
            return switch (this) {
                case BYTE, SHORT, INT, LONG, FLOAT, DOUBLE -> true;
                default -> false;
            };
        }
    }

    /**
     * @throws NullPointerException     if a component but {@code nested} is {@code null}
     * @throws IllegalArgumentException if {@code constants} are given for a kind other than {@link Kind#ENUM}, or
     *                                  {@code nested} is given for a kind other than {@link Kind#TAG}, or missing
     */
    public AttributeType {
        Objects.requireNonNull(kind, "kind");
        Objects.requireNonNull(name, "name");
        constants = List.copyOf(constants);
        if (kind != Kind.ENUM && !constants.isEmpty()) {
            throw new IllegalArgumentException("only an enum has constants, not " + kind);
        }
        if ((kind == Kind.TAG) == (nested == null)) {
            throw new IllegalArgumentException("a nested tag type is given exactly for TAG, not " + kind);
        }
    }

    /**
     * @param kind a kind that needs no further description: not {@link Kind#ENUM} nor {@link Kind#TAG}
     * @return the type, named as Java writes it ({@code int}, {@code String}, {@code Class})
     * @throws IllegalArgumentException for {@link Kind#ENUM} or {@link Kind#TAG}
     */
    public static AttributeType of(Kind kind) {
        String name = switch (Objects.requireNonNull(kind, "kind")) {
            case STRING -> "String";
            case CLASS -> "Class";
            case ENUM, TAG -> throw new IllegalArgumentException(kind + " needs its constants or tag type");
            default -> kind.name().toLowerCase(Locale.ROOT);
        };
        return new AttributeType(kind, false, name, List.of(), null);
    }

    /**
     * @param name      the enum's simple name
     * @param constants its constants, in declaration order
     * @return the enum type
     */
    public static AttributeType enumOf(String name, List<String> constants) {
        return new AttributeType(Kind.ENUM, false, name, constants, null);
    }

    /**
     * @param name   the nested annotation's simple name
     * @param nested its tag type
     * @return the nested tag type
     */
    public static AttributeType tagOf(String name, TagType nested) {
        return new AttributeType(Kind.TAG, false, name, List.of(), Objects.requireNonNull(nested, "nested"));
    }

    /**
     * @return an array of this type
     */
    public AttributeType arrayOf() {
        return new AttributeType(kind, true, name, constants, nested);
    }

    /**
     * @return the type as a schema writes it: {@code int}, {@code String[]}, {@code Mode}
     */
    public String written() {
        return array ? name + "[]" : name;
    }
}
