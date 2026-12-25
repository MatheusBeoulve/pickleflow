package io.github.pickleflow.platform.api;

import org.jspecify.annotations.Nullable;

import java.util.Arrays;
import java.util.Objects;

/**
 * What a {@link Published} event carries as a whole, such as a screenshot or a log line: text or bytes, of a media
 * type.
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
     * Text or bytes.
     *
     * @since 0.1.0
     */
    public sealed interface Body permits Text, Binary {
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
     * Bytes, copied in and out, so no one changes them once given.
     *
     * @since 0.1.0
     */
    public static final class Binary implements Body {

        private final byte[] bytes;

        /**
         * @param bytes the bytes
         * @throws NullPointerException if {@code bytes} is {@code null}
         */
        public Binary(byte[] bytes) {
            this.bytes = Objects.requireNonNull(bytes, "bytes").clone();
        }

        /**
         * @return how many bytes it holds
         */
        public int size() {
            return bytes.length;
        }

        /**
         * @return a copy of the bytes
         */
        public byte[] bytes() {
            return bytes.clone();
        }

        @Override
        public boolean equals(@Nullable Object other) {
            return other instanceof Binary binary && Arrays.equals(bytes, binary.bytes);
        }

        @Override
        public int hashCode() {
            return Arrays.hashCode(bytes);
        }

        @Override
        public String toString() {
            return "Binary[" + bytes.length + " bytes]";
        }
    }
}
