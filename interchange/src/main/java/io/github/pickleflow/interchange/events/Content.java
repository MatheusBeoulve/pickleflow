package io.github.pickleflow.interchange.events;

import java.util.Objects;

/**
 * What a {@link Published} event carries as a whole, such as a screenshot or a log line: text, or bytes in base64.
 *
 * @param mediaType what it is, such as {@code image/png} or {@code text/plain}
 * @param body      the text or the bytes
 * @since 0.1.0
 */
public record Content(String mediaType, Body body) {

    /**
     * @throws NullPointerException     if a component is {@code null}
     * @throws IllegalArgumentException if {@code mediaType} is blank
     */
    public Content {
        Objects.requireNonNull(mediaType, "mediaType");
        if (mediaType.isBlank()) {
            throw new IllegalArgumentException("content needs a media type");
        }
        Objects.requireNonNull(body, "body");
    }

    /**
     * Text, or bytes in base64.
     *
     * @since 0.1.0
     */
    public sealed interface Body permits Text, Base64 {
    }

    /**
     * A text.
     *
     * @param value the text
     * @since 0.1.0
     */
    public record Text(String value) implements Body {

        /**
         * @throws NullPointerException if {@code value} is {@code null}
         */
        public Text {
            Objects.requireNonNull(value, "value");
        }
    }

    /**
     * Bytes, in base64 as RFC 4648 gives it.
     *
     * @param value the bytes in base64
     * @since 0.1.0
     */
    public record Base64(String value) implements Body {

        /**
         * @throws NullPointerException     if {@code value} is {@code null}
         * @throws IllegalArgumentException if {@code value} is not base64
         */
        public Base64 {
            Objects.requireNonNull(value, "value");
            try {
                java.util.Base64.getDecoder().decode(value);
            } catch (IllegalArgumentException e) {
                throw new IllegalArgumentException("content is not base64", e);
            }
        }
    }
}
