package io.github.pickleflow.interchange.results;

import io.github.pickleflow.interchange.events.Published;
import io.github.pickleflow.interchange.events.RunEvents;
import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * The results of a run as newline-delimited JSON, one event a line, the shape {@code results.schema.json} publishes:
 * a {@code started} line, a {@code scenario} line as each scenario completes, a {@code failed} line for what failed
 * outside any scenario, and a {@code finished} line. A run cut short leaves the lines written so far, each whole.
 *
 * @since 0.1.0
 */
public final class RunResults {

    /** The version of the format written. */
    public static final int FORMAT = 1;

    /** Where the JSON schema of a line is, on the class path of this module. */
    public static final String SCHEMA = "/io/github/pickleflow/interchange/results/results.schema.json";

    /** The most characters of a failure's trace written. */
    public static final int MAX_TRACE = 8192;

    private RunResults() {}

    /** How a scenario, step or attempt ended. */
    public enum Status {
        /** It passed. */
        PASSED,
        /** It failed. */
        FAILED,
        /** It did not run. */
        SKIPPED,
        /** It ran into what is not implemented yet, such as a step no definition matches. */
        PENDING
    }

    /**
     * Why something did not pass.
     *
     * @param message what went wrong
     * @param type    the error's type, as the producer's language names it; empty when it has none
     * @param trace   where it went wrong, as the producer's language prints it, at most {@value #MAX_TRACE}
     *                characters; empty when not known
     */
    public record Failure(String message, String type, String trace) {

        /**
         * @throws NullPointerException if a component is {@code null}
         */
        public Failure {
            Objects.requireNonNull(message, "message");
            Objects.requireNonNull(type, "type");
            Objects.requireNonNull(trace, "trace");
            if (trace.length() > MAX_TRACE) {
                int end = Character.isHighSurrogate(trace.charAt(MAX_TRACE - 1)) ? MAX_TRACE - 1 : MAX_TRACE;
                trace = trace.substring(0, end);
            }
        }
    }

    /**
     * A step of a scenario's last attempt.
     *
     * @param name       its keyword and text
     * @param line       its 1-based line; 0 when not known
     * @param status     how it ended
     * @param durationMs how long it took
     * @param failure    why it did not pass, if it did not
     */
    public record Step(String name, int line, Status status, long durationMs, @Nullable Failure failure) {

        /**
         * @throws NullPointerException if the name or status is {@code null}
         */
        public Step {
            Objects.requireNonNull(name, "name");
            Objects.requireNonNull(status, "status");
        }
    }

    /**
     * An attempt at a scenario, retried ones included.
     *
     * @param status     how it ended
     * @param durationMs how long it took
     * @param failure    why it did not pass, if it did not
     * @param published  what was published in the scenario or a node within it since the attempt before it ended,
     *                   and after it for the last attempt, in order
     */
    public record Attempt(Status status, long durationMs, @Nullable Failure failure, List<Published> published) {

        /**
         * @throws NullPointerException if the status or the published list is {@code null}
         */
        public Attempt {
            Objects.requireNonNull(status, "status");
            published = List.copyOf(published);
        }

        /**
         * An attempt with nothing published.
         *
         * @param status     how it ended
         * @param durationMs how long it took
         * @param failure    why it did not pass, if it did not
         */
        public Attempt(Status status, long durationMs, @Nullable Failure failure) {
            this(status, durationMs, failure, List.of());
        }
    }

    /**
     * A scenario, or a row of an outline, once it completed.
     *
     * @param id         the run's id of it
     * @param name       its name
     * @param feature    its feature's name
     * @param uri        its feature file: relative to the results file, or absolute; empty when not known
     * @param line       its 1-based line, a row's for an outline's; 0 when not known
     * @param tags       its tags, inherited ones included, as written
     * @param status     how it ended, after retries
     * @param durationMs how long all its attempts took
     * @param failure    why it did not pass, if it did not
     * @param attempts   its attempts, in order
     * @param steps      the steps of its last attempt, in order
     */
    public record Scenario(String id, String name, String feature, String uri, int line, List<String> tags,
                           Status status, long durationMs, @Nullable Failure failure, List<Attempt> attempts,
                           List<Step> steps) {

        /**
         * @throws NullPointerException if a component but the failure is {@code null}
         */
        public Scenario {
            Objects.requireNonNull(id, "id");
            Objects.requireNonNull(name, "name");
            Objects.requireNonNull(feature, "feature");
            Objects.requireNonNull(uri, "uri");
            tags = List.copyOf(tags);
            Objects.requireNonNull(status, "status");
            attempts = List.copyOf(attempts);
            steps = List.copyOf(steps);
        }
    }

    /**
     * Counts of scenarios by how they ended.
     *
     * @param passed  those that passed
     * @param failed  those that failed
     * @param pending those pending
     * @param skipped those skipped
     */
    public record Counts(int passed, int failed, int pending, int skipped) {}

    /**
     * @param producer what ran, such as {@code pickleflow-jvm}
     * @param at       when, as an ISO-8601 instant
     * @return the line a run starts with
     */
    public static Map<String, Object> started(String producer, String at) {
        Map<String, Object> line = new LinkedHashMap<>();
        line.put("event", "started");
        line.put("format", FORMAT);
        line.put("producer", Objects.requireNonNull(producer, "producer"));
        line.put("at", Objects.requireNonNull(at, "at"));
        return line;
    }

    /**
     * @param scenario a completed scenario
     * @return its line
     */
    public static Map<String, Object> scenario(Scenario scenario) {
        Map<String, Object> line = new LinkedHashMap<>();
        line.put("event", "scenario");
        line.put("id", scenario.id());
        line.put("name", scenario.name());
        line.put("feature", scenario.feature());
        if (!scenario.uri().isEmpty()) {
            line.put("uri", scenario.uri());
        }
        if (scenario.line() > 0) {
            line.put("line", scenario.line());
        }
        if (!scenario.tags().isEmpty()) {
            line.put("tags", scenario.tags());
        }
        line.put("status", scenario.status().name());
        line.put("durationMs", scenario.durationMs());
        putFailure(line, scenario.failure());
        line.put("attempts", scenario.attempts().stream().map(attempt -> {
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("status", attempt.status().name());
            item.put("durationMs", attempt.durationMs());
            putFailure(item, attempt.failure());
            if (!attempt.published().isEmpty()) {
                item.put("published", attempt.published().stream().map(RunResults::published).toList());
            }
            return item;
        }).toList());
        line.put("steps", scenario.steps().stream().map(step -> {
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("name", step.name());
            if (step.line() > 0) {
                item.put("line", step.line());
            }
            item.put("status", step.status().name());
            item.put("durationMs", step.durationMs());
            putFailure(item, step.failure());
            return item;
        }).toList());
        return line;
    }

    /** {@code published} as an attempt holds it: as the events format writes it, without its {@code event}. */
    private static Map<String, Object> published(Published published) {
        Map<String, Object> item = new LinkedHashMap<>(RunEvents.write(published));
        item.remove("event");
        return item;
    }

    /**
     * @param kind    what failed, such as {@code feature} or {@code run}
     * @param name    its name
     * @param uri     its file, as a scenario's; empty when not known
     * @param failure why
     * @return the line of something failing outside any scenario, such as a feature file that cannot run
     */
    public static Map<String, Object> failed(String kind, String name, String uri, Failure failure) {
        Map<String, Object> line = new LinkedHashMap<>();
        line.put("event", "failed");
        line.put("kind", Objects.requireNonNull(kind, "kind"));
        line.put("name", Objects.requireNonNull(name, "name"));
        if (!uri.isEmpty()) {
            line.put("uri", uri);
        }
        putFailure(line, Objects.requireNonNull(failure, "failure"));
        return line;
    }

    /**
     * @param status     how the run ended
     * @param durationMs how long it took
     * @param counts     its scenarios by how they ended
     * @return the line a run ends with
     */
    public static Map<String, Object> finished(Status status, long durationMs, Counts counts) {
        Map<String, Object> line = new LinkedHashMap<>();
        line.put("event", "finished");
        line.put("status", status.name());
        line.put("durationMs", durationMs);
        Map<String, Object> byStatus = new LinkedHashMap<>();
        byStatus.put("passed", counts.passed());
        byStatus.put("failed", counts.failed());
        byStatus.put("pending", counts.pending());
        byStatus.put("skipped", counts.skipped());
        line.put("counts", byStatus);
        return line;
    }

    private static void putFailure(Map<String, Object> line, @Nullable Failure failure) {
        if (failure == null) {
            return;
        }
        Map<String, Object> item = new LinkedHashMap<>();
        item.put("message", failure.message());
        if (!failure.type().isEmpty()) {
            item.put("type", failure.type());
        }
        if (!failure.trace().isEmpty()) {
            item.put("trace", failure.trace());
        }
        line.put("failure", item);
    }

    /**
     * A run read back.
     *
     * @param producer  what ran; empty when the run's {@code started} line is missing
     * @param scenarios its scenarios, in the order they completed
     * @param failures  what failed outside any scenario, as written
     * @param finished  its {@code finished} line, as written; {@code null} when the run was cut short
     * @param problems  what could not be read, one entry a line, such as {@code "line 3: ..."}
     */
    public record Reading(String producer, List<Scenario> scenarios, List<Map<?, ?>> failures,
                          @Nullable Map<?, ?> finished, List<String> problems) {

        /**
         * @throws NullPointerException if a component but {@code finished} is {@code null}
         */
        public Reading {
            Objects.requireNonNull(producer, "producer");
            scenarios = List.copyOf(scenarios);
            failures = List.copyOf(failures);
            problems = List.copyOf(problems);
        }
    }

    /**
     * Reads a run as a tool does: a line it cannot read is told of and skipped, fields it does not know are ignored,
     * and so are events of kinds it does not know, as a later version of the same {@value #FORMAT} format may add
     * them.
     *
     * @param lines each line, as a JSON library parsed it; {@code null} for a line that is not JSON
     * @return the run
     */
    public static Reading read(List<@Nullable Object> lines) {
        String producer = "";
        List<Scenario> scenarios = new ArrayList<>();
        List<Map<?, ?>> failures = new ArrayList<>();
        Map<?, ?> finished = null;
        List<String> problems = new ArrayList<>();
        for (int i = 0; i < lines.size(); i++) {
            Object data = lines.get(i);
            try {
                if (!(data instanceof Map<?, ?> line)) {
                    throw new IllegalArgumentException("not a JSON object");
                }
                if (!(line.get("event") instanceof String event)) {
                    throw new IllegalArgumentException("event is a text");
                }
                switch (event) {
                    case "started" -> {
                        if (!(line.get("format") instanceof Number format) || format.doubleValue() != FORMAT) {
                            throw new IllegalArgumentException("not results of format " + FORMAT);
                        }
                        producer = text(line.get("producer"), "producer");
                    }
                    case "scenario" -> scenarios.add(scenarioOf(line));
                    case "failed" -> failures.add(line);
                    case "finished" -> finished = line;
                    default -> {
                        // an event of a later version
                    }
                }
            } catch (RuntimeException e) {
                problems.add("line " + (i + 1) + ": " + e.getMessage());
            }
        }
        return new Reading(producer, scenarios, failures, finished, problems);
    }

    private static Scenario scenarioOf(Map<?, ?> line) {
        List<Attempt> attempts = new ArrayList<>();
        for (Object item : list(line.get("attempts"))) {
            Map<?, ?> attempt = object(item, "an attempt");
            List<Published> published = new ArrayList<>();
            for (Object entry : list(attempt.get("published"))) {
                published.add(publishedOf(entry));
            }
            attempts.add(new Attempt(status(attempt.get("status")), number(attempt.get("durationMs")),
                    failureOf(attempt.get("failure")), published));
        }
        List<Step> steps = new ArrayList<>();
        for (Object item : list(line.get("steps"))) {
            Map<?, ?> step = object(item, "a step");
            steps.add(new Step(text(step.get("name"), "a step's name"), (int) number(step.get("line")),
                    status(step.get("status")), number(step.get("durationMs")), failureOf(step.get("failure"))));
        }
        List<String> tags = new ArrayList<>();
        for (Object tag : list(line.get("tags"))) {
            tags.add(text(tag, "a tag"));
        }
        return new Scenario(text(line.get("id"), "id"), text(line.get("name"), "name"),
                text(line.get("feature"), "feature"), optionalText(line.get("uri")), (int) number(line.get("line")),
                tags, status(line.get("status")), number(line.get("durationMs")), failureOf(line.get("failure")),
                attempts, steps);
    }

    /** What an attempt holds as published, read as the events format reads a {@code published} line. */
    private static Published publishedOf(@Nullable Object data) {
        Map<Object, Object> line = new LinkedHashMap<>(object(data, "a published entry"));
        line.put("event", "published");
        RunEvents.Reading read = RunEvents.read(List.of(line));
        if (!read.problems().isEmpty()) {
            throw new IllegalArgumentException("a published entry: "
                    + read.problems().get(0).replaceFirst("^line 1: ", ""));
        }
        return (Published) read.events().get(0);
    }

    private static @Nullable Failure failureOf(@Nullable Object data) {
        if (data == null) {
            return null;
        }
        Map<?, ?> failure = object(data, "a failure");
        return new Failure(text(failure.get("message"), "a failure's message"), optionalText(failure.get("type")),
                optionalText(failure.get("trace")));
    }

    private static Status status(@Nullable Object data) {
        return Status.valueOf(text(data, "status"));
    }

    private static long number(@Nullable Object data) {
        return data instanceof Number number ? number.longValue() : 0;
    }

    private static List<?> list(@Nullable Object data) {
        return data instanceof List<?> list ? list : List.of();
    }

    private static Map<?, ?> object(@Nullable Object data, String what) {
        if (data instanceof Map<?, ?> map) {
            return map;
        }
        throw new IllegalArgumentException(what + " is an object");
    }

    private static String text(@Nullable Object data, String what) {
        if (data instanceof String text) {
            return text;
        }
        throw new IllegalArgumentException(what + " is a text");
    }

    private static String optionalText(@Nullable Object data) {
        return data instanceof String text ? text : "";
    }
}
