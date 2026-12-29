package io.github.pickleflow.cli.workspace;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Runs the commands {@code pickleflow.json} configures, producers' and runners', through the platform's shell in the
 * workspace root: within its time limit, keeping at most its output limit.
 */
final class ShellCommands {

    private static final Pattern RUNNER_PLACEHOLDER = Pattern.compile("\\{(query|path|results)}");

    /**
     * What a command did.
     *
     * @param exitCode its exit code
     * @param output   its standard output and error, combined, cut at the output limit
     */
    record CommandResult(int exitCode, String output) {}

    private final WorkspaceConfig config;

    ShellCommands(WorkspaceConfig config) {
        this.config = config;
    }

    CommandResult run(String label, String command) {
        return run(label, command, Map.of());
    }

    /**
     * Runs {@code command}, with {@code environment} added to this process's.
     *
     * @param label what the command is, as failures name it
     * @throws IllegalStateException if it times out, or the run is interrupted
     * @throws UncheckedIOException  if it cannot be started
     */
    CommandResult run(String label, String command, Map<String, String> environment) {
        boolean windows = isWindows();
        ProcessBuilder builder = windows
                ? new ProcessBuilder("cmd.exe", "/c", command)
                : new ProcessBuilder("/bin/sh", "-c", command);
        builder.environment().putAll(environment);
        builder.directory(config.workspaceRoot().toFile());
        builder.redirectErrorStream(true);
        Process process = null;
        try {
            process = builder.start();
            process.getOutputStream().close();
            BoundedOutput output = new BoundedOutput(config.maxCommandOutputBytes());
            Process running = process;
            Thread reader = Thread.ofVirtual().name("pickleflow-command-output")
                    .start(() -> copyOutput(running, output));
            boolean finished = process.waitFor(config.commandTimeoutSeconds(), TimeUnit.SECONDS);
            if (!finished) {
                stop(process);
                reader.join(1000);
                throw new IllegalStateException("The " + label + " command timed out after "
                        + config.commandTimeoutSeconds() + " seconds");
            }
            reader.join(5000);
            if (reader.isAlive()) {
                process.getInputStream().close();
                reader.join(1000);
            }
            return new CommandResult(process.exitValue(), output.text());
        } catch (IOException e) {
            if (process != null) {
                stop(process);
            }
            throw new UncheckedIOException("Failed running " + label, e);
        } catch (InterruptedException e) {
            stop(process);
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Interrupted while running " + label, e);
        }
    }

    private static void copyOutput(Process process, BoundedOutput output) {
        try (InputStream in = process.getInputStream()) {
            byte[] chunk = new byte[8192];
            int read;
            while ((read = in.read(chunk)) >= 0) {
                output.append(chunk, read);
            }
        } catch (IOException ignored) {
            // The stream closes with the process or after a timeout; partial output still stands.
        }
    }

    /** A runner's command template with its {@code {query}}, {@code {path}} and {@code {results}} filled in. */
    static String substituteRunnerPlaceholders(String template, String query, String path, String results) {
        Matcher matcher = RUNNER_PLACEHOLDER.matcher(template);
        StringBuilder out = new StringBuilder(template.length());
        while (matcher.find()) {
            String replacement = switch (matcher.group(1)) {
                case "query" -> query;
                case "path" -> path;
                case "results" -> results;
                default -> matcher.group(0);
            };
            matcher.appendReplacement(out, Matcher.quoteReplacement(replacement));
        }
        matcher.appendTail(out);
        return out.toString();
    }

    private static void stop(Process process) {
        process.destroy();
        try {
            process.waitFor(2, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        if (process.isAlive()) {
            process.destroyForcibly();
        }
    }

    /** Combined command output, keeping at most {@code maxBytes} bytes. */
    private static final class BoundedOutput {

        private final long maxBytes;
        private final ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        private boolean truncated;

        BoundedOutput(long maxBytes) {
            this.maxBytes = maxBytes;
        }

        synchronized void append(byte[] chunk, int length) {
            long room = maxBytes - bytes.size();
            int keep = (int) Math.min(length, Math.max(0, room));
            if (keep > 0) {
                bytes.write(chunk, 0, keep);
            }
            if (keep < length) {
                truncated = true;
            }
        }

        synchronized String text() {
            String text = bytes.toString(StandardCharsets.UTF_8);
            return truncated ? text + "\n... (output truncated at " + maxBytes + " bytes)" : text;
        }
    }

    /** Whether commands run through {@code cmd.exe}. */
    static boolean isWindows() {
        return System.getProperty("os.name", "")
                .toLowerCase(Locale.ROOT)
                .contains("win");
    }

    /**
     * Quotes a runner placeholder value for the shell used to execute the command.
     *
     * <p>POSIX shells accept single-quoted strings in which every character is literal; an embedded single quote is
     * written by closing the string, escaping the quote and reopening it. On Windows, values that cmd.exe would
     * expand or treat specially cannot be interpolated safely and are rejected. The rest are double-quoted, with the
     * backslashes they end in doubled: a program splitting its command line as the Microsoft C runtime does reads
     * backslashes before a quote as escaping it, so {@code "C:\work\"} would run into the next argument.</p>
     *
     * @param value   placeholder value
     * @param windows whether the command runs through {@code cmd.exe}
     * @return the value as a single shell word
     */
    static String quoteForShell(String value, boolean windows) {
        if (windows) {
            for (int i = 0; i < value.length(); i++) {
                char ch = value.charAt(i);
                if (ch == '%' || ch == '!' || ch == '"' || ch == '\r' || ch == '\n' || ch == '\0') {
                    throw new IllegalArgumentException(
                            "Runner query/path value cannot be quoted safely for cmd.exe: it must not contain "
                                    + "'%', '!', '\"', or line breaks");
                }
            }
            int trailing = 0;
            while (trailing < value.length() && value.charAt(value.length() - 1 - trailing) == '\\') {
                trailing++;
            }
            return '"' + value + "\\".repeat(trailing) + '"';
        }
        return "'" + value.replace("'", "'\\''") + "'";
    }
}
