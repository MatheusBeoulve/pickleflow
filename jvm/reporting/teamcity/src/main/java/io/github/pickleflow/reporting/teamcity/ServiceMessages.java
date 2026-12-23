package io.github.pickleflow.reporting.teamcity;

import io.github.pickleflow.platform.api.Descriptor;
import io.github.pickleflow.reporting.api.ReportSessions;
import org.jspecify.annotations.Nullable;

import java.io.PrintStream;
import java.io.PrintWriter;
import java.io.StringWriter;

/** Writing TeamCity service messages ({@code ##teamcity[...]}), shared by the reporter's sessions. */
final class ServiceMessages {

    /** Protocol prefix for IntelliJ {@code SMTestLocator} navigation back to source feature files. */
    static final String LOCATION_PROTOCOL = "pickleflow://";

    private ServiceMessages() {
    }

    /**
     * Writes message {@code messageName} with attributes given as name and value pairs, leaving out empty values.
     *
     * @param out          where to write
     * @param messageName  the message, such as {@code testStarted}
     * @param kvPairs      attribute names and values, alternating
     */
    static void emit(PrintStream out, String messageName, String... kvPairs) {
        StringBuilder sb = new StringBuilder(128);
        // Frame with leading and trailing newlines so interleaved stdout cannot corrupt parsing.
        sb.append('\n').append("##teamcity[").append(messageName);
        for (int i = 0; i < kvPairs.length; i += 2) {
            String value = kvPairs[i + 1];
            if (!value.isEmpty()) {
                sb.append(' ').append(kvPairs[i]).append("='").append(escape(value)).append('\'');
            }
        }
        sb.append(']').append('\n');
        out.print(sb);
        out.flush();
    }

    static String locationHint(Descriptor descriptor) {
        String path = ReportSessions.resourcePath(descriptor);
        if (path.isBlank()) {
            return "";
        }
        int line = descriptor.location().line();
        return line > 0 ? LOCATION_PROTOCOL + path + ":" + line : LOCATION_PROTOCOL + path;
    }

    static String escape(String value) {
        StringBuilder sb = new StringBuilder(value.length() + 16);
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            switch (c) {
                case '|' -> sb.append("||");
                case '\'' -> sb.append("|'");
                case '\n' -> sb.append("|n");
                case '\r' -> sb.append("|r");
                case '[' -> sb.append("|[");
                case ']' -> sb.append("|]");
                case '\u0085' -> sb.append("|x");
                case '\u2028' -> sb.append("|l");
                case '\u2029' -> sb.append("|p");
                default -> sb.append(c);
            }
        }
        return sb.toString();
    }

    static String messageOf(@Nullable Throwable failure) {
        return messageOf(failure, "Failed");
    }

    static String messageOf(@Nullable Throwable failure, String fallback) {
        if (failure == null) {
            return fallback;
        }
        String message = failure.getMessage();
        return (message == null || message.isBlank()) ? failure.getClass().getName() : message;
    }

    static String stackTraceOf(@Nullable Throwable failure) {
        if (failure == null) {
            return "";
        }
        StringWriter buffer = new StringWriter();
        failure.printStackTrace(new PrintWriter(buffer));
        return buffer.toString();
    }
}
