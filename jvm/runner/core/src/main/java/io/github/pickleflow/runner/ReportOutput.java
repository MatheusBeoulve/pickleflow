package io.github.pickleflow.runner;

import org.jspecify.annotations.Nullable;

import java.io.BufferedWriter;
import java.io.Closeable;
import java.io.IOException;
import java.io.PrintStream;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Objects;

/** Where a report writes: standard output, a file written as it goes, or a file written whole when it is done. */
abstract class ReportOutput implements Appendable, Closeable {

    /**
     * @param stream where to write, flushed after each write and never closed
     * @return the output
     */
    static ReportOutput stdout(PrintStream stream) {
        Objects.requireNonNull(stream, "stream");
        return new ReportOutput() {
            @Override
            public Appendable append(CharSequence text) {
                stream.print(text);
                stream.flush();
                return this;
            }

            @Override
            public void close() {
                stream.flush();
            }
        };
    }

    /**
     * @param file the file, created with its directories when first written to, flushed after each write
     * @return the output
     */
    static ReportOutput stream(Path file) {
        Objects.requireNonNull(file, "file");
        return new ReportOutput() {
            private @Nullable Writer writer;

            @Override
            public Appendable append(CharSequence text) throws IOException {
                Writer out = writer;
                if (out == null) {
                    out = open(file);
                    writer = out;
                }
                out.append(text);
                out.flush();
                return this;
            }

            @Override
            public void close() throws IOException {
                Writer out = writer;
                if (out != null) {
                    out.close();
                }
            }
        };
    }

    /**
     * @param file the file, written beside it when first written to and moved in its place when closed, so that it
     *             is never seen half written; not written at all when nothing was
     * @return the output
     */
    static ReportOutput document(Path file) {
        Path target = Objects.requireNonNull(file, "file").toAbsolutePath().normalize();
        return new ReportOutput() {
            private @Nullable Path temp;
            private @Nullable Writer writer;

            @Override
            public Appendable append(CharSequence text) throws IOException {
                Writer out = writer;
                if (out == null) {
                    Path directory = Files.createDirectories(Objects.requireNonNull(target.getParent(), "parent"));
                    Path written = Files.createTempFile(directory, target.getFileName() + "-", ".tmp");
                    temp = written;
                    out = new BufferedWriter(Files.newBufferedWriter(written, StandardCharsets.UTF_8));
                    writer = out;
                }
                out.append(text);
                return this;
            }

            @Override
            public void close() throws IOException {
                Writer out = writer;
                Path temp = this.temp;
                if (out == null || temp == null) {
                    return;
                }
                writer = null;
                try {
                    out.close();
                    try {
                        Files.move(temp, target, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
                    } catch (AtomicMoveNotSupportedException e) {
                        Files.move(temp, target, StandardCopyOption.REPLACE_EXISTING);
                    }
                } finally {
                    Files.deleteIfExists(temp);
                }
            }
        };
    }

    private static Writer open(Path file) throws IOException {
        Path parent = file.toAbsolutePath().normalize().getParent();
        if (parent != null) {
            Files.createDirectories(parent);
        }
        return new BufferedWriter(Files.newBufferedWriter(file, StandardCharsets.UTF_8));
    }

    @Override
    public final Appendable append(CharSequence text, int start, int end) throws IOException {
        return append(text.subSequence(start, end));
    }

    @Override
    public final Appendable append(char c) throws IOException {
        return append(String.valueOf(c));
    }

    /**
     * Writes nothing more, and lets go of what it holds.
     *
     * @throws IOException if what it wrote cannot be finished
     */
    @Override
    public abstract void close() throws IOException;
}
