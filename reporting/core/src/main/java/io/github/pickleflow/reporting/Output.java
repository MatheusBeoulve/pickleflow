package io.github.pickleflow.reporting;

import java.io.IOException;
import java.io.UncheckedIOException;

/** Writing what a report writes to where its host gives. */
final class Output {

    private Output() {
    }

    /**
     * @param out  where to write
     * @param text what to write, in one piece, so that nothing else written there splits it
     * @throws UncheckedIOException if it cannot be written
     */
    static void append(Appendable out, CharSequence text) {
        try {
            out.append(text);
        } catch (IOException e) {
            throw new UncheckedIOException("cannot write the report", e);
        }
    }
}
