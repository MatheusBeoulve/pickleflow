package io.github.pickleflow.interchange.events;

import org.jspecify.annotations.Nullable;

import java.time.Instant;
import java.util.Map;
import java.util.Objects;

/**
 * Something told of while a node ran, belonging to the node's attempt running then: data of a type, and content, such
 * as a screenshot. Reports render the types they know and skip the rest.
 *
 * <p>A type starting with {@code pickleflow.} is one PickleFlow defines: {@value #ATTACHMENT}, content with an optional
 * {@code name} text, and {@value #LOG}, a text content.</p>
 *
 * @param node    the node's id
 * @param type    what it is
 * @param data    its data, by name, in the order given
 * @param content what it carries as a whole, or {@code null}
 * @param at      when
 * @since 0.1.0
 */
public record Published(String node, String type, Map<String, Value> data, @Nullable Content content, Instant at)
        implements RunEvent {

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
     * @throws NullPointerException     if a component but {@code content}, a name or a value is {@code null}
     * @throws IllegalArgumentException if a text is blank
     */
    public Published {
        Objects.requireNonNull(node, "node");
        if (node.isBlank()) {
            throw new IllegalArgumentException("node cannot be blank");
        }
        Objects.requireNonNull(type, "type");
        if (type.isBlank()) {
            throw new IllegalArgumentException("type cannot be blank");
        }
        data = new Value.Fields(data).values();
        Objects.requireNonNull(at, "at");
    }
}
