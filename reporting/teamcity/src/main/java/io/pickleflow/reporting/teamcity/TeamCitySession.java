package io.pickleflow.reporting.teamcity;

import io.pickleflow.platform.api.Completed;
import io.pickleflow.platform.api.Container;
import io.pickleflow.platform.api.Descriptor;
import io.pickleflow.platform.api.Event;
import io.pickleflow.platform.api.Node;
import io.pickleflow.platform.api.Result;
import io.pickleflow.platform.api.Started;
import io.pickleflow.platform.api.Status;
import io.pickleflow.reporting.api.ReportSession;
import org.jspecify.annotations.Nullable;

import java.io.PrintStream;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Emits hierarchical TeamCity service messages for a single PickleFlow run.
 *
 * <p>Features, Rules, Outlines, and Examples map to {@code testSuiteStarted}/{@code testSuiteFinished}, while
 * Scenarios (and broken Feature leaves) map to {@code testStarted}/{@code testFinished} so retries inside a scenario
 * report a single clean lifecycle.</p>
 */
final class TeamCitySession implements ReportSession {

    /** Protocol prefix for IntelliJ {@code SMTestLocator} navigation back to source feature files. */
    static final String LOCATION_PROTOCOL = "pickleflow://";

    private static final String ROOT_NODE_ID = "0";
    private static final Pattern ID_SUFFIX = Pattern.compile(":\\d+(?:@\\d+)?(?:#\\d+)?$");

    private final PrintStream out;
    private final Map<String, String> parentIds = new HashMap<>();
    private final Set<String> startedIds = new HashSet<>();

    TeamCitySession(PrintStream out) {
        this.out = Objects.requireNonNull(out, "out");
    }

    @Override
    public void on(Event event) {
        Node node = event.node();
        Descriptor descriptor = node.descriptor();
        Descriptor.Kind kind = descriptor.kind();

        if (kind == Descriptor.Kind.RUN) {
            if (event instanceof Started) {
                indexTree(node, ROOT_NODE_ID);
            }
            return;
        }
        if (kind == Descriptor.Kind.STEP) {
            return;
        }

        String nodeId = descriptor.id();
        String parentId = parentIds.getOrDefault(nodeId, ROOT_NODE_ID);
        String name = descriptor.name().isBlank() ? nodeId : descriptor.name();
        boolean isTest = kind == Descriptor.Kind.SCENARIO || !(node instanceof Container);
        String locationHint = locationHint(descriptor);

        if (event instanceof Started) {
            if (startedIds.add(nodeId)) {
                emitStart(isTest, nodeId, parentId, name, locationHint);
            }
        } else if (event instanceof Completed completed) {
            Result result = completed.result();
            if (isTest) {
                completeTest(nodeId, parentId, name, locationHint, result);
            } else {
                completeSuite(nodeId, parentId, name, locationHint, result);
            }
        }
    }

    private void completeTest(String nodeId, String parentId, String name, String locationHint, Result result) {
        Status status = result.status();
        long durationMs = result.duration().toMillis();
        if (status == Status.SKIPPED && !startedIds.contains(nodeId)) {
            emit("testIgnored",
                    "nodeId", nodeId,
                    "parentNodeId", parentId,
                    "name", name,
                    "message", "Skipped",
                    "locationHint", locationHint);
            return;
        }
        if (startedIds.add(nodeId)) {
            emitStart(true, nodeId, parentId, name, locationHint);
        }
        if (status == Status.FAILED) {
            Throwable failure = result.failure();
            emit("testFailed",
                    "nodeId", nodeId,
                    "parentNodeId", parentId,
                    "name", name,
                    "message", messageOf(failure),
                    "details", stackTraceOf(failure),
                    "duration", Long.toString(durationMs));
        } else if (status == Status.PENDING || status == Status.SKIPPED) {
            emit("testIgnored",
                    "nodeId", nodeId,
                    "parentNodeId", parentId,
                    "name", name,
                    "message", status == Status.PENDING ? messageOf(result.failure(), "Pending") : "Skipped");
        }
        emit("testFinished",
                "nodeId", nodeId,
                "parentNodeId", parentId,
                "name", name,
                "duration", Long.toString(durationMs));
    }

    private void completeSuite(String nodeId, String parentId, String name, String locationHint, Result result) {
        if (startedIds.add(nodeId)) {
            emitStart(false, nodeId, parentId, name, locationHint);
        }
        emit("testSuiteFinished",
                "nodeId", nodeId,
                "parentNodeId", parentId,
                "name", name,
                "duration", Long.toString(result.duration().toMillis()));
    }

    private void emitStart(boolean isTest, String nodeId, String parentId, String name, String locationHint) {
        if (isTest) {
            emit("testStarted",
                    "nodeId", nodeId,
                    "parentNodeId", parentId,
                    "name", name,
                    "captureStandardOutput", "false",
                    "locationHint", locationHint);
        } else {
            emit("testSuiteStarted",
                    "nodeId", nodeId,
                    "parentNodeId", parentId,
                    "name", name,
                    "locationHint", locationHint);
        }
    }

    private void indexTree(Node node, String parentId) {
        String id = node.descriptor().id();
        String nextParent = node.descriptor().kind() == Descriptor.Kind.RUN ? ROOT_NODE_ID : id;
        if (node.descriptor().kind() != Descriptor.Kind.RUN) {
            parentIds.put(id, parentId);
        }
        if (node instanceof Container container) {
            for (Node child : container.children()) {
                indexTree(child, nextParent);
            }
        }
    }

    private void emit(String messageName, String... kvPairs) {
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
        String path = ID_SUFFIX.matcher(descriptor.id()).replaceFirst("").replace('\\', '/');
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

    private static String messageOf(@Nullable Throwable failure) {
        return messageOf(failure, "Failed");
    }

    private static String messageOf(@Nullable Throwable failure, String fallback) {
        if (failure == null) {
            return fallback;
        }
        String message = failure.getMessage();
        return (message == null || message.isBlank()) ? failure.getClass().getName() : message;
    }

    private static String stackTraceOf(@Nullable Throwable failure) {
        if (failure == null) {
            return "";
        }
        StringWriter buffer = new StringWriter();
        failure.printStackTrace(new PrintWriter(buffer));
        return buffer.toString();
    }
}
