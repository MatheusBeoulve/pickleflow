package io.github.pickleflow.interchange.events;

import org.jspecify.annotations.Nullable;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.time.Duration;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * The events format: a run's {@link RunEvent}s as newline-delimited JSON, one event a line, as the schema at
 * {@value #SCHEMA} describes them. Writes and reads plain data, maps with text keys, lists, texts, numbers and
 * booleans, so any JSON library can do the parsing; durations are written to the millisecond.
 *
 * @since 0.1.0
 */
public final class RunEvents {

    /** The version of the format these events are in. */
    public static final int FORMAT = 1;

    /** The classpath resource of the events' JSON schema. */
    public static final String SCHEMA = "/io/github/pickleflow/interchange/events/events.schema.json";

    private static final BigDecimal LONG_MAX = BigDecimal.valueOf(Long.MAX_VALUE);

    private RunEvents() {}

    /**
     * @param event an event
     * @return it as one line of the format, plain data
     */
    public static Map<String, Object> write(RunEvent event) {
        Objects.requireNonNull(event, "event");
        Map<String, Object> line = new LinkedHashMap<>();
        switch (event) {
            case Plan plan -> {
                line.put("event", "plan");
                line.put("format", FORMAT);
                line.put("producer", plan.producer());
                line.put("root", node(plan.root()));
            }
            case NodeStarted started -> {
                line.put("event", "nodeStarted");
                line.put("node", started.node());
            }
            case NodeFinished finished -> {
                line.put("event", "nodeFinished");
                line.put("node", finished.node());
                line.put("outcome", outcome(finished.outcome()));
            }
            case NodeCompleted completed -> {
                line.put("event", "nodeCompleted");
                line.put("node", completed.node());
                line.put("outcome", outcome(completed.outcome()));
            }
            case AroundStarted started -> {
                line.put("event", "aroundStarted");
                line.put("node", started.node());
                line.put("around", started.around());
                line.put("kind", started.kind().name());
                if (started.index() >= 0) {
                    line.put("index", started.index());
                }
            }
            case AroundFinished finished -> {
                line.put("event", "aroundFinished");
                line.put("node", finished.node());
                line.put("around", finished.around());
                line.put("kind", finished.kind().name());
                if (finished.index() >= 0) {
                    line.put("index", finished.index());
                }
                line.put("outcome", outcome(finished.outcome()));
                Outcome wrapped = finished.wrapped();
                if (wrapped != null) {
                    line.put("wrapped", outcome(wrapped));
                }
            }
            case Published published -> {
                line.put("event", "published");
                line.put("node", published.node());
                if (published.around() >= 0) {
                    line.put("around", published.around());
                }
                line.put("type", published.type());
                if (!published.data().isEmpty()) {
                    line.put("data", fields(published.data()));
                }
                Content content = published.content();
                if (content != null) {
                    Map<String, Object> written = new LinkedHashMap<>();
                    written.put("mediaType", content.mediaType());
                    switch (content.body()) {
                        case Content.Text text -> written.put("text", text.value());
                        case Content.Base64 bytes -> written.put("base64", bytes.value());
                    }
                    line.put("content", written);
                }
            }
        }
        line.put("at", event.at().toString());
        return line;
    }

    private static Map<String, Object> node(PlanNode node) {
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("id", node.id());
        data.put("kind", node.kind().name());
        if (!node.name().isEmpty()) {
            data.put("name", node.name());
        }
        if (node.leaf()) {
            data.put("leaf", true);
        }
        if (!node.path().isEmpty()) {
            data.put("path", node.path());
        }
        if (node.uri() != null) {
            data.put("uri", node.uri());
        }
        if (node.line() > 0) {
            data.put("line", node.line());
        }
        if (node.column() > 0) {
            data.put("column", node.column());
        }
        if (!node.tags().isEmpty()) {
            data.put("tags", node.tags());
        }
        if (!node.policies().isEmpty()) {
            data.put("policies", node.policies().stream().map(RunEvents::policy).toList());
        }
        if (!node.arounds().isEmpty()) {
            data.put("arounds", node.arounds().stream().map(RunEvents::around).toList());
        }
        if (!node.children().isEmpty()) {
            data.put("children", node.children().stream().map(RunEvents::node).toList());
        }
        Map<String, Object> source = source(node.source());
        if (!source.isEmpty()) {
            data.put("source", source);
        }
        PlanMatch match = node.match();
        if (match != null) {
            data.put("match", match(match));
        }
        return data;
    }

    private static Map<String, Object> source(PlanSource source) {
        Map<String, Object> data = new LinkedHashMap<>();
        if (!source.keyword().isEmpty()) {
            data.put("keyword", source.keyword());
        }
        if (!source.description().isEmpty()) {
            data.put("description", source.description());
        }
        if (!source.tags().isEmpty()) {
            data.put("tags", source.tags().stream().map(RunEvents::tag).toList());
        }
        PlanDocString docString = source.docString();
        if (docString != null) {
            Map<String, Object> doc = new LinkedHashMap<>();
            doc.put("content", docString.content());
            if (docString.mediaType() != null) {
                doc.put("mediaType", docString.mediaType());
            }
            doc.put("delimiter", docString.delimiter());
            if (docString.line() > 0) {
                doc.put("line", docString.line());
            }
            data.put("docString", doc);
        }
        if (!source.rows().isEmpty()) {
            data.put("rows", source.rows());
        }
        if (source.backgroundStep()) {
            data.put("backgroundStep", true);
        }
        PlanBackground background = source.background();
        if (background != null) {
            data.put("background", background(background));
        }
        return data;
    }

    private static Map<String, Object> tag(PlanTag tag) {
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("name", tag.name());
        if (tag.line() > 0) {
            data.put("line", tag.line());
        }
        if (tag.column() > 0) {
            data.put("column", tag.column());
        }
        return data;
    }

    private static Map<String, Object> background(PlanBackground background) {
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("keyword", background.keyword());
        if (!background.name().isEmpty()) {
            data.put("name", background.name());
        }
        if (!background.description().isEmpty()) {
            data.put("description", background.description());
        }
        if (background.line() > 0) {
            data.put("line", background.line());
        }
        return data;
    }

    private static Map<String, Object> match(PlanMatch match) {
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("location", match.location());
        List<Map<String, Object>> arguments = new ArrayList<>();
        for (PlanMatch.Argument argument : match.arguments()) {
            Map<String, Object> took = new LinkedHashMap<>();
            if (argument.value() != null) {
                took.put("value", argument.value());
                took.put("offset", argument.offset());
            }
            arguments.add(took);
        }
        if (!arguments.isEmpty()) {
            data.put("arguments", arguments);
        }
        return data;
    }

    private static Map<String, Object> around(PlanAround around) {
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("name", around.name());
        data.put("kind", around.kind().name());
        if (around.phase() != AroundPhase.AROUND) {
            data.put("phase", around.phase().name());
        }
        if (!around.location().isEmpty()) {
            data.put("location", around.location());
        }
        return data;
    }

    private static Map<String, Object> policy(PlanPolicy policy) {
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("name", policy.name());
        if (!policy.attributes().isEmpty()) {
            data.put("attributes", fields(policy.attributes()));
        }
        return data;
    }

    private static Map<String, Object> fields(Map<String, Value> values) {
        Map<String, Object> data = new LinkedHashMap<>();
        values.forEach((name, value) -> data.put(name, value(value)));
        return data;
    }

    private static Object value(Value value) {
        return switch (value) {
            case Value.Text text -> text.value();
            case Value.Decimal decimal -> decimal.value();
            case Value.Flag flag -> flag.value();
            case Value.Items items -> items.values().stream().map(RunEvents::value).toList();
            case Value.Fields fields -> fields(fields.values());
        };
    }

    private static Map<String, Object> outcome(Outcome outcome) {
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("status", outcome.status().name());
        data.put("durationMs", outcome.duration().toMillis());
        Failure failure = outcome.failure();
        if (failure != null) {
            data.put("failure", failure(failure));
        }
        return data;
    }

    private static Map<String, Object> failure(Failure failure) {
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("id", failure.id());
        if (failure.message() != null) {
            data.put("message", failure.message());
        }
        data.put("type", failure.type());
        if (!failure.trace().isEmpty()) {
            data.put("trace", failure.trace());
        }
        if (failure.causeId() != null) {
            data.put("causeId", failure.causeId());
        }
        if (!failure.suppressed().isEmpty()) {
            data.put("suppressed", failure.suppressed().stream().map(RunEvents::failure).toList());
        }
        return data;
    }

    /**
     * What reading a run's events gave.
     *
     * @param events   the events read, in order
     * @param problems what could not be read, each with the line it is on; events of a later version of the format
     *                 are left out without one
     * @since 0.1.0
     */
    public record Reading(List<RunEvent> events, List<String> problems) {

        /**
         * @throws NullPointerException if a component is {@code null}
         */
        public Reading {
            events = List.copyOf(events);
            problems = List.copyOf(problems);
        }
    }

    /**
     * @param lines a run's events, each one line parsed as plain data
     * @return the events, and what was wrong with the lines that are not
     */
    public static Reading read(List<@Nullable Object> lines) {
        Objects.requireNonNull(lines, "lines");
        List<RunEvent> events = new ArrayList<>();
        List<String> problems = new ArrayList<>();
        for (int i = 0; i < lines.size(); i++) {
            try {
                RunEvent event = event(lines.get(i));
                if (event != null) {
                    events.add(event);
                }
            } catch (RuntimeException e) {
                problems.add("line " + (i + 1) + ": " + e.getMessage());
            }
        }
        return new Reading(events, problems);
    }

    private static @Nullable RunEvent event(@Nullable Object data) {
        Map<?, ?> line = object(data, "an event");
        Instant at = instant(line.get("at"));
        return switch (text(line.get("event"), "event")) {
            case "plan" -> {
                if (!(line.get("format") instanceof Number format) || format.doubleValue() != FORMAT) {
                    throw new IllegalArgumentException("not events of format " + FORMAT);
                }
                yield new Plan(text(line.get("producer"), "producer"), planNode(line.get("root"), 0), at);
            }
            case "nodeStarted" -> new NodeStarted(text(line.get("node"), "node"), at);
            case "nodeFinished" -> new NodeFinished(text(line.get("node"), "node"), outcome(line.get("outcome")), at);
            case "nodeCompleted" -> new NodeCompleted(text(line.get("node"), "node"),
                    outcome(line.get("outcome")), at);
            case "aroundStarted" -> new AroundStarted(text(line.get("node"), "node"),
                    text(line.get("around"), "around"), aroundKind(line.get("kind")),
                    optionalIndex(line.get("index"), "index"), at);
            case "aroundFinished" -> new AroundFinished(text(line.get("node"), "node"),
                    text(line.get("around"), "around"), aroundKind(line.get("kind")),
                    optionalIndex(line.get("index"), "index"), outcome(line.get("outcome")),
                    at, line.get("wrapped") == null ? null : outcome(line.get("wrapped")));
            case "published" -> new Published(text(line.get("node"), "node"),
                    optionalIndex(line.get("around"), "around"), text(line.get("type"), "type"),
                    fields(line.get("data"), "data", 0), content(line.get("content")), at);
            default -> null; // an event of a later version
        };
    }

    private static PlanNode planNode(@Nullable Object data, int depth) {
        if (depth > 64) {
            throw new IllegalArgumentException("the plan nests deeper than 64 nodes");
        }
        Map<?, ?> node = object(data, "a node");
        List<PlanNode> children = new ArrayList<>();
        for (Object child : list(node.get("children"), "children")) {
            children.add(planNode(child, depth + 1));
        }
        List<String> tags = new ArrayList<>();
        for (Object tag : list(node.get("tags"), "tags")) {
            tags.add(text(tag, "a tag"));
        }
        List<PlanPolicy> policies = new ArrayList<>();
        for (Object policy : list(node.get("policies"), "policies")) {
            Map<?, ?> read = object(policy, "a policy");
            policies.add(new PlanPolicy(text(read.get("name"), "name"), fields(read.get("attributes"), "attributes", 0)));
        }
        List<PlanAround> arounds = new ArrayList<>();
        for (Object around : list(node.get("arounds"), "arounds")) {
            Map<?, ?> read = object(around, "an around");
            arounds.add(new PlanAround(text(read.get("name"), "name"), aroundKind(read.get("kind")),
                    aroundPhase(read.get("phase")), optionalText(read.get("location"), "location")));
        }
        return new PlanNode(text(node.get("id"), "id"), kind(node.get("kind")), optionalText(node.get("name"), "name"),
                flag(node.get("leaf"), "leaf"), optionalText(node.get("path"), "path"),
                node.get("uri") == null ? null : text(node.get("uri"), "uri"), position(node.get("line"), "line"),
                position(node.get("column"), "column"), tags, policies, arounds, children,
                planSource(node.get("source")),
                node.get("match") == null ? null : planMatch(node.get("match")));
    }

    private static PlanSource planSource(@Nullable Object data) {
        if (data == null) {
            return PlanSource.NONE;
        }
        Map<?, ?> source = object(data, "a node's source");
        List<PlanTag> tags = new ArrayList<>();
        for (Object item : list(source.get("tags"), "a source's tags")) {
            Map<?, ?> tag = object(item, "a tag");
            tags.add(new PlanTag(text(tag.get("name"), "a tag's name"), position(tag.get("line"), "line"),
                    position(tag.get("column"), "column")));
        }
        PlanDocString docString = null;
        if (source.get("docString") != null) {
            Map<?, ?> doc = object(source.get("docString"), "a DocString");
            docString = new PlanDocString(optionalText(doc.get("content"), "content"),
                    doc.get("mediaType") == null ? null : text(doc.get("mediaType"), "mediaType"),
                    text(doc.get("delimiter"), "delimiter"), position(doc.get("line"), "line"));
        }
        List<List<String>> rows = new ArrayList<>();
        for (Object row : list(source.get("rows"), "rows")) {
            List<String> cells = new ArrayList<>();
            for (Object cell : list(row, "a row")) {
                cells.add(optionalText(cell, "a cell"));
            }
            rows.add(cells);
        }
        PlanBackground background = null;
        if (source.get("background") != null) {
            Map<?, ?> header = object(source.get("background"), "a background");
            background = new PlanBackground(text(header.get("keyword"), "keyword"),
                    optionalText(header.get("name"), "name"),
                    optionalText(header.get("description"), "description"),
                    position(header.get("line"), "line"));
        }
        return new PlanSource(optionalText(source.get("keyword"), "keyword"),
                optionalText(source.get("description"), "description"), tags, docString, rows,
                flag(source.get("backgroundStep"), "backgroundStep"), background);
    }

    private static PlanMatch planMatch(Object data) {
        Map<?, ?> match = object(data, "a match");
        List<PlanMatch.Argument> arguments = new ArrayList<>();
        for (Object item : list(match.get("arguments"), "arguments")) {
            Map<?, ?> argument = object(item, "an argument");
            arguments.add(argument.get("value") == null ? new PlanMatch.Argument(null, -1)
                    : new PlanMatch.Argument(optionalText(argument.get("value"), "value"),
                            count(argument.get("offset"), "offset")));
        }
        return new PlanMatch(text(match.get("location"), "location"), arguments);
    }

    /** Named values, absent being none, nesting at most 64 deep. */
    private static Map<String, Value> fields(@Nullable Object data, String what, int depth) {
        if (data == null) {
            return Map.of();
        }
        if (depth > 64) {
            throw new IllegalArgumentException(what + " nests deeper than 64 values");
        }
        Map<String, Value> values = new LinkedHashMap<>();
        for (Map.Entry<?, ?> entry : object(data, what).entrySet()) {
            String name = text(entry.getKey(), "a name in " + what);
            values.put(name, value(entry.getValue(), name, depth + 1));
        }
        return values;
    }

    private static Value value(@Nullable Object data, String what, int depth) {
        return switch (data) {
            case String text -> new Value.Text(text);
            case Boolean flag -> new Value.Flag(flag);
            case Number number -> new Value.Decimal(decimal(number, what));
            case List<?> items -> {
                if (depth > 64) {
                    throw new IllegalArgumentException(what + " nests deeper than 64 values");
                }
                List<Value> values = new ArrayList<>();
                for (Object item : items) {
                    values.add(value(item, what, depth + 1));
                }
                yield new Value.Items(values);
            }
            case Map<?, ?> fields -> new Value.Fields(fields(fields, what, depth));
            case null -> throw new IllegalArgumentException(what + " is null: what has no value is left out");
            default -> throw new IllegalArgumentException(what + " is not a JSON value");
        };
    }

    private static BigDecimal decimal(Number number, String what) {
        return switch (number) {
            case BigDecimal decimal -> decimal;
            case BigInteger integer -> new BigDecimal(integer);
            case Double real when real.isNaN() || real.isInfinite() ->
                    throw new IllegalArgumentException(what + " is not a finite number");
            case Float real when real.isNaN() || real.isInfinite() ->
                    throw new IllegalArgumentException(what + " is not a finite number");
            case Double real -> BigDecimal.valueOf(real);
            case Float real -> new BigDecimal(Float.toString(real));
            default -> BigDecimal.valueOf(number.longValue());
        };
    }

    private static @Nullable Content content(@Nullable Object data) {
        if (data == null) {
            return null;
        }
        Map<?, ?> content = object(data, "content");
        Object text = content.get("text");
        Object base64 = content.get("base64");
        if ((text == null) == (base64 == null)) {
            throw new IllegalArgumentException("content is one of text or base64");
        }
        return new Content(text(content.get("mediaType"), "mediaType"),
                text != null ? new Content.Text(optionalText(text, "text")) : new Content.Base64(base64Text(base64)));
    }

    private static String base64Text(@Nullable Object data) {
        if (data instanceof String text) {
            return text;
        }
        throw new IllegalArgumentException("base64 is a text");
    }

    private static Outcome outcome(@Nullable Object data) {
        Map<?, ?> outcome = object(data, "an outcome");
        Status status;
        try {
            status = Status.valueOf(text(outcome.get("status"), "status"));
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException("unknown status " + outcome.get("status"), e);
        }
        Object failure = outcome.get("failure");
        return new Outcome(status, Duration.ofMillis(millis(outcome.get("durationMs"), "durationMs")),
                failure == null ? null : failure(failure, 0));
    }

    private static Failure failure(Object data, int depth) {
        if (depth > 16) {
            throw new IllegalArgumentException("suppressed failures nest deeper than 16");
        }
        Map<?, ?> failure = object(data, "a failure");
        List<Failure> suppressed = new ArrayList<>();
        for (Object item : list(failure.get("suppressed"), "suppressed")) {
            suppressed.add(failure(Objects.requireNonNull(item, "a suppressed failure"), depth + 1));
        }
        return new Failure(text(failure.get("id"), "id"),
                failure.get("message") == null ? null : optionalText(failure.get("message"), "message"),
                text(failure.get("type"), "type"), optionalText(failure.get("trace"), "trace"),
                failure.get("causeId") == null ? null : text(failure.get("causeId"), "causeId"), suppressed);
    }

    private static Kind kind(@Nullable Object data) {
        try {
            return Kind.valueOf(text(data, "kind"));
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException("unknown kind " + data, e);
        }
    }

    /** An around's kind, {@link AroundKind#AROUND} when left out: the field came after the format's first events. */
    private static AroundKind aroundKind(@Nullable Object data) {
        if (data == null) {
            return AroundKind.AROUND;
        }
        try {
            return AroundKind.valueOf(text(data, "kind"));
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException("unknown around kind " + data, e);
        }
    }

    private static AroundPhase aroundPhase(@Nullable Object data) {
        if (data == null) {
            return AroundPhase.AROUND;
        }
        try {
            return AroundPhase.valueOf(text(data, "phase"));
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException("unknown around phase " + data, e);
        }
    }

    private static int optionalIndex(@Nullable Object data, String what) {
        return data == null ? -1 : count(data, what);
    }

    private static Instant instant(@Nullable Object data) {
        try {
            return Instant.parse(text(data, "at"));
        } catch (DateTimeParseException e) {
            throw new IllegalArgumentException("at is not a UTC date-time: " + data, e);
        }
    }

    private static Map<?, ?> object(@Nullable Object data, String what) {
        if (data instanceof Map<?, ?> map) {
            return map;
        }
        throw new IllegalArgumentException(what + " is a JSON object");
    }

    private static List<?> list(@Nullable Object data, String what) {
        if (data == null) {
            return List.of();
        }
        if (data instanceof List<?> items) {
            return items;
        }
        throw new IllegalArgumentException(what + " is an array");
    }

    private static String text(@Nullable Object data, String what) {
        if (data instanceof String text && !text.isBlank()) {
            return text;
        }
        throw new IllegalArgumentException(what + " is a non-blank text");
    }

    private static String optionalText(@Nullable Object data, String what) {
        if (data == null) {
            return "";
        }
        if (data instanceof String text) {
            return text;
        }
        throw new IllegalArgumentException(what + " is a text");
    }

    private static boolean flag(@Nullable Object data, String what) {
        if (data == null) {
            return false;
        }
        if (data instanceof Boolean flag) {
            return flag;
        }
        throw new IllegalArgumentException(what + " is a boolean");
    }

    private static int count(@Nullable Object data, String what) {
        return Math.toIntExact(whole(data, what));
    }

    private static int position(@Nullable Object data, String what) {
        return data == null ? 0 : count(data, what);
    }

    /**
     * A duration in milliseconds: a whole number from 0, as long as {@link Duration#toMillis()} writes, read exactly,
     * so a number past a {@code long} is refused rather than cut short.
     */
    private static long millis(@Nullable Object data, String what) {
        if (data == null) {
            return 0;
        }
        BigDecimal exact = switch (data) {
            case Integer number -> BigDecimal.valueOf(number);
            case Long number -> BigDecimal.valueOf(number);
            case Short number -> BigDecimal.valueOf(number);
            case Byte number -> BigDecimal.valueOf(number);
            case BigInteger number -> new BigDecimal(number);
            case BigDecimal number -> number;
            case Number number when Double.isFinite(number.doubleValue()) -> new BigDecimal(number.doubleValue());
            default -> null;
        };
        if (exact != null && exact.signum() >= 0 && exact.compareTo(LONG_MAX) <= 0
                && exact.stripTrailingZeros().scale() <= 0) {
            return exact.longValueExact();
        }
        throw new IllegalArgumentException(what + " is a whole number of milliseconds from 0");
    }

    private static long whole(@Nullable Object data, String what) {
        if (data instanceof Number number && number.doubleValue() >= 0 && number.doubleValue() == Math.rint(
                number.doubleValue()) && number.doubleValue() <= Integer.MAX_VALUE) {
            return number.longValue();
        }
        throw new IllegalArgumentException(what + " is a whole number from 0");
    }
}
