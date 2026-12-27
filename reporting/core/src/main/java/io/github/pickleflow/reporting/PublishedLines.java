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
     * @return it as a line of text: a text content as it is, bytes by their name, media type and size, content left
     *         out for its size by its name, media type and size too; empty for a type reports do not know, or one with no
     *         content
     */
    static Optional<String> line(Published published) {
        if (!(Published.LOG.equals(published.type()) || Published.ATTACHMENT.equals(published.type()))) {
            return Optional.empty();
        }
        Content content = published.content();
        if (content == null) {
            return omitted(published);
        }
        return Optional.of(switch (content.body()) {
            case Content.Text text -> text.value();
            case Content.Base64 bytes -> "[" + label(published) + "(" + content.mediaType() + ", "
                    + size(bytes.value()) + " bytes)]";
        });
    }

    /** The line of content left out of {@code published} for its size, if it was. */
    private static Optional<String> omitted(Published published) {
        if (!(published.data().get(Published.OMITTED) instanceof Value.Fields(var fields))) {
            return Optional.empty();
        }
        String mediaType = fields.get("mediaType") instanceof Value.Text(String text) ? text + ", " : "";
        String bytes = fields.get("bytes") instanceof Value.Decimal(var size) ? size.toPlainString() + " bytes, " : "";
        return Optional.of("[" + label(published) + "(" + mediaType + bytes + "left out for its size)]");
    }

    /** {@code attachment} or {@code log}, then the name it was given, if any. */
    private static String label(Published published) {
        String kind = Published.LOG.equals(published.type()) ? "log " : "attachment ";
        return kind + (published.data().get("name") instanceof Value.Text(String text) ? text + " " : "");
    }

    /** How many bytes {@code base64} holds, ignoring ASCII whitespace. */
    private static long size(String base64) {
        long chars = 0;
        char last = 0;
        char secondLast = 0;
        for (int i = 0; i < base64.length(); i++) {
            char c = base64.charAt(i);
            if (c == ' ' || c == '\t' || c == '\r' || c == '\n') {
                continue;
            }
            secondLast = last;
            last = c;
            chars++;
        }
        int padding = (last == '=' ? 1 : 0) + (secondLast == '=' ? 1 : 0);
        return Math.max(0, chars / 4 * 3 - padding);
    }
}
