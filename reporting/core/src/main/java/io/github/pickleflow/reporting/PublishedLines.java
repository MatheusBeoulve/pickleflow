package io.github.pickleflow.reporting;

import io.github.pickleflow.interchange.events.Content;
import io.github.pickleflow.interchange.events.Published;
import io.github.pickleflow.interchange.events.Value;

import java.util.Optional;

/** How reports write the published events they know, {@link Published#LOG} and {@link Published#ATTACHMENT}, as text. */
final class PublishedLines {

    private PublishedLines() {
    }

    /**
     * @param published an event told of while a node ran
     * @return it as a line of text: a text content as it is, bytes by their name, media type and size; empty for a type
     *         reports do not know, or one with no content
     */
    static Optional<String> line(Published published) {
        Content content = published.content();
        if (content == null || !(Published.LOG.equals(published.type())
                || Published.ATTACHMENT.equals(published.type()))) {
            return Optional.empty();
        }
        return Optional.of(switch (content.body()) {
            case Content.Text text -> text.value();
            case Content.Base64 bytes -> {
                String name = published.data().get("name") instanceof Value.Text(String text) ? text + " " : "";
                yield "[attachment " + name + "(" + content.mediaType() + ", " + size(bytes.value()) + " bytes)]";
            }
        });
    }

    /** How many bytes {@code base64} holds. */
    private static long size(String base64) {
        int padding = base64.endsWith("==") ? 2 : base64.endsWith("=") ? 1 : 0;
        return (long) base64.length() / 4 * 3 - padding;
    }
}
