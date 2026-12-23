package io.github.pickleflow.gherkin.model.tag;

import org.jspecify.annotations.Nullable;

import java.net.URI;

/**
 * A tag that does not satisfy its {@code @Meta} schema, found by {@code MetaTagValidator}.
 *
 * @param kind    what is wrong
 * @param tag     the tag's name, without {@code @}
 * @param target  the kind of element carrying it, or missing it for {@link Kind#MISSING}
 * @param source  the file of that element, or {@code null} if unknown
 * @param line    the 1-based line of the tag's {@code @}, or of its element for a tag built in code and for
 *                {@link Kind#MISSING}
 * @param column  the 1-based column of the tag's {@code @} (of the element's keyword for {@link Kind#MISSING}), or
 *                {@code 0} if unknown
 * @param message a description of the problem
 * @since 0.1.0
 */
public record MetaTagViolation(Kind kind, String tag, MetaTarget target, @Nullable URI source, int line, int column,
                               String message) {

    /** What is wrong with a tag. */
    public enum Kind {
        /** A tag that no known {@code @Meta} type declares; strict mode only. */
        UNKNOWN,
        /** A tag attribute its {@code @Meta} type does not declare, such as a misspelled name. */
        UNKNOWN_ATTRIBUTE,
        /** A tag on an element its {@link TagType#targets() targets} do not allow. */
        NOT_ALLOWED_HERE,
        /** A tag that is not {@link TagType#repeatable() repeatable} given twice on one element. */
        REPEATED,
        /** A tag name or alias declared by more than one {@code @Meta} type. */
        AMBIGUOUS,
        /** A tag whose attributes do not bind: a required attribute is missing or a value has the wrong type. */
        INVALID,
        /** A tag whose {@code @Meta} type is {@link TagType#deprecatedReason() deprecated}. */
        DEPRECATED,
        /** A tag {@link TagType#required() required} on an element that neither it nor an enclosing one carries; the
         * violation is at the element. */
        MISSING
    }

    @Override
    public String toString() {
        return (source != null ? source + ":" : "line ") + line + (column > 0 ? ":" + column : "") + ": @" + tag
                + " (" + kind + "): " + message;
    }
}
