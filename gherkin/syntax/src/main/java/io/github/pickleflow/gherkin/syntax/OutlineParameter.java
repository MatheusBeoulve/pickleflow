package io.github.pickleflow.gherkin.syntax;

import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * A {@code <column>} of a Scenario Outline: replaced, in each scenario the outline expands to, by the column's value of
 * an Examples row. A parameter is anything between {@code <} and {@code >} on one line.
 *
 * @param name   the column it names
 * @param offset where its {@code <} is
 * @param end    where it ends, after its {@code >}
 * @since 0.1.0
 */
public record OutlineParameter(String name, int offset, int end) {

    /**
     * @throws IllegalArgumentException if the range is not one
     */
    public OutlineParameter {
        Objects.requireNonNull(name, "name");
        if (offset < 0 || end < offset) {
            throw new IllegalArgumentException("Not a range: " + offset + ".." + end);
        }
    }

    /**
     * @param text a name, step text, cell or DocString content
     * @return its parameters, in order, at offsets in {@code text}
     */
    public static List<OutlineParameter> find(CharSequence text) {
        Objects.requireNonNull(text, "text");
        List<OutlineParameter> found = scan(text, 0, text.length(), null);
        return found == null ? List.of() : found;
    }

    static void find(String source, int start, int end, List<OutlineParameter> out) {
        scan(source, start, end, out);
    }

    private static @Nullable List<OutlineParameter> scan(CharSequence text, int start, int end,
                                                         @Nullable List<OutlineParameter> out) {
        List<OutlineParameter> parameters = out;
        int open = -1;
        for (int i = start; i < end; i++) {
            char c = text.charAt(i);
            if (c == '<') {
                open = i;
            } else if (c == '\n') {
                open = -1;
            } else if (c == '>' && open >= 0) {
                if (i > open + 1) {
                    if (parameters == null) {
                        parameters = new ArrayList<>();
                    }
                    String name = text instanceof String s
                            ? s.substring(open + 1, i)
                            : text.subSequence(open + 1, i).toString();
                    parameters.add(new OutlineParameter(name, open, i + 1));
                }
                open = -1;
            }
        }
        return parameters;
    }
}
