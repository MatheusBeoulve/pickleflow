package io.github.pickleflow.platform.api;

import org.jspecify.annotations.Nullable;

import java.time.Instant;
import java.util.Map;
import java.util.Objects;

/**
 * Something a middleware told of while a node ran, through {@link Execution#publish}, belonging to the node's attempt
 * running then: data of a type, and content, such as a screenshot. Reports render the types they know and skip the
 * rest.
 *
 * <p>A type starting with {@code pickleflow.} is one PickleFlow defines: {@value #ATTACHMENT}, content with an optional
 * {@code name} text, and {@value #LOG}, a text content. A library names its own as it pleases, best qualified as
 * {@code com.acme.http.exchange} is.</p>
 *
 * @param node      the node
 * @param type      what it is
 * @param data      its data, by name, in the order given
 * @param content   what it carries as a whole, or {@code null}
 * @param timestamp when it was told of
 * @since 0.1.0
 */
public record Published(Node node, String type, Map<String, Value> data, @Nullable Content content,
                        Instant timestamp) implements Event {

    /** Content attached to the node, such as a screenshot, with an optional {@code name} text. */
    public static final String ATTACHMENT = "pickleflow.attachment";

    /** A line of text logged while the node ran, as {@code text/plain} content. */
    public static final String LOG = "pickleflow.log";

    /**
     * The data entry telling that content was left out of the event for its size, as {@link Value.Fields} of its
     * {@code mediaType} text and its size in {@code bytes}.
     */
    public static final String OMITTED = "pickleflow.omitted";

    /**
     * Validates and copies the event.
     *
     * @throws NullPointerException     if a component but {@code content}, a name or a value is {@code null}
     * @throws IllegalArgumentException if {@code type} or a name is blank
     */
    public Published {
        Objects.requireNonNull(node, "node");
        Objects.requireNonNull(type, "type");
        if (type.isBlank()) {
            throw new IllegalArgumentException("a published event needs a type");
        }
        data = Value.Fields.copy(data);
        Objects.requireNonNull(timestamp, "timestamp");
    }
}
