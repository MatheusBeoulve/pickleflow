package io.pickleflow.gherkin.syntax;

import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;

/**
 * A replacement of {@code text.substring(offset, end)} with {@code replacement}; an insertion has
 * {@code offset == end}, and a deletion has an empty {@code replacement}.
 *
 * @param offset      start offset in the source text, inclusive
 * @param end         end offset in the source text, exclusive
 * @param replacement text to put in place of {@code [offset, end)}
 * @since 1.0.0
 */
public record TextEdit(int offset, int end, String replacement) {

    /**
     * @throws IllegalArgumentException if {@code offset < 0} or {@code end < offset}
     */
    public TextEdit {
        Objects.requireNonNull(replacement, "replacement");
        if (offset < 0 || end < offset) {
            throw new IllegalArgumentException("Not a range: " + offset + ".." + end);
        }
    }

    /**
     * @param offset      insertion offset
     * @param replacement text to insert
     * @return an insertion edit
     */
    public static TextEdit insert(int offset, String replacement) {
        return new TextEdit(offset, offset, replacement);
    }

    /**
     * @param offset      start offset, inclusive
     * @param end         end offset, exclusive
     * @param replacement replacement text
     * @return a replacement edit
     */
    public static TextEdit replace(int offset, int end, String replacement) {
        return new TextEdit(offset, end, replacement);
    }

    /**
     * @param offset start offset, inclusive
     * @param end    end offset, exclusive
     * @return a deletion edit
     */
    public static TextEdit delete(int offset, int end) {
        return new TextEdit(offset, end, "");
    }

    /**
     * Applies non-overlapping edits to {@code text}; edits may be supplied in any order.
     *
     * @param text  the source text
     * @param edits the edits to apply
     * @return the updated text
     * @throws IllegalArgumentException if an edit exceeds {@code text.length()} or two edits overlap
     */
    public static String apply(String text, List<TextEdit> edits) {
        Objects.requireNonNull(text, "text");
        Objects.requireNonNull(edits, "edits");
        if (edits.isEmpty()) {
            return text;
        }
        List<TextEdit> sorted = new ArrayList<>(edits.size());
        for (TextEdit edit : edits) {
            Objects.requireNonNull(edit, "edit");
            if (edit.end() > text.length()) {
                throw new IllegalArgumentException(
                        "Edit " + edit.offset() + ".." + edit.end() + " exceeds text length " + text.length());
            }
            sorted.add(edit);
        }
        sorted.sort(Comparator.comparingInt(TextEdit::offset).thenComparingInt(TextEdit::end));
        StringBuilder out = new StringBuilder(text.length());
        int cursor = 0;
        @Nullable TextEdit previous = null;
        for (TextEdit edit : sorted) {
            if (previous != null && (edit.offset() < previous.end()
                    || (previous.offset() == previous.end() && edit.offset() == edit.end()
                            && edit.offset() == previous.offset()))) {
                throw new IllegalArgumentException("Overlapping edits: " + previous + " and " + edit);
            }
            out.append(text, cursor, edit.offset()).append(edit.replacement());
            cursor = edit.end();
            previous = edit;
        }
        out.append(text, cursor, text.length());
        return out.toString();
    }
}
