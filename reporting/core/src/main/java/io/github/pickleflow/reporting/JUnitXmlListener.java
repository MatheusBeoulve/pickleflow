package io.github.pickleflow.reporting;

import io.github.pickleflow.interchange.events.Failure;
import io.github.pickleflow.interchange.events.NodeCompleted;
import io.github.pickleflow.interchange.events.Plan;
import io.github.pickleflow.interchange.events.PlanNode;
import io.github.pickleflow.interchange.events.Published;
import io.github.pickleflow.interchange.events.RunEvent;
import io.github.pickleflow.interchange.events.Status;
import io.github.pickleflow.reporting.api.RunListener;
import org.jspecify.annotations.Nullable;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/**
 * Writes a run as JUnit XML when it is closed: a {@code testsuite} for each feature and a {@code testcase} for each of
 * its scenarios. A feature that could not run is one failed case; a feature failing of itself, none of its scenarios
 * failing, adds a case for it; a run failing of itself, no feature failing, a suite of its own. Pending and skipped
 * scenarios are skipped cases. What was logged or attached in a scenario, or in what it holds, is its case's
 * {@code system-out}, bytes by their name, media type and size. Nothing is written for a run whose plan it was not told
 * of.
 *
 * @since 0.1.0
 */
public final class JUnitXmlListener implements RunListener {

    private final Appendable out;
    private final RunRecord run = new RunRecord();
    private final Map<String, List<String>> publishedLines = new HashMap<>();
    private final Map<String, List<String>> suitePublishedLines = new HashMap<>();
    private final List<String> runPublishedLines = new ArrayList<>();
    private @Nullable Instant planAt;
    private boolean closed;

    /**
     * @param out where to write the document, in one piece
     */
    public JUnitXmlListener(Appendable out) {
        this.out = Objects.requireNonNull(out, "out");
    }

    @Override
    public void on(RunEvent event) {
        run.on(event);
        if (event instanceof Plan plan && planAt == null) {
            planAt = plan.at();
        } else if (event instanceof Published told) {
            PublishedLines.line(told).ifPresent(line -> {
                Optional<PlanNode> scenario = run.scenario(told.node());
                if (scenario.isPresent()) {
                    publishedLines.computeIfAbsent(scenario.get().id(), id -> new ArrayList<>()).add(line);
                } else {
                    Optional<PlanNode> feature = run.feature(told.node());
                    if (feature.isPresent()) {
                        suitePublishedLines.computeIfAbsent(feature.get().id(), id -> new ArrayList<>()).add(line);
                    } else {
                        runPublishedLines.add(line);
                    }
                }
            });
        }
    }

    @Override
    public void close() {
        if (closed) {
            return;
        }
        closed = true;
        run.root().ifPresent(root -> Output.append(out, document(root)));
    }

    private String document(PlanNode root) {
        StringBuilder xml = new StringBuilder("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n<testsuites>\n");
        boolean failureShown = false;
        for (PlanNode feature : root.children()) {
            failureShown |= suite(xml, feature);
        }
        if (!failureShown && run.status(root) == Status.FAILED) {
            Duration duration = duration(root);
            String name = root.displayName();
            open(xml, name, 1, 1, 0, duration, planAt);
            testCase(xml, name, name, null, Status.FAILED, duration,
                    failure(root).or(() -> firstFailure(root)).orElse(null), runPublishedLines);
            xml.append("</testsuite>\n");
        }
        return xml.append("</testsuites>\n").toString();
    }

    /**
     * @return whether it shows a failure
     */
    private boolean suite(StringBuilder xml, PlanNode feature) {
        String name = feature.displayName();
        Duration duration = duration(feature);
        Failure own = failure(feature).orElse(null);
        List<String> featureOut = suitePublishedLines.getOrDefault(feature.id(), List.of());
        if (feature.leaf()) {
            Status status = own(feature);
            boolean skipped = status == Status.PENDING || status == Status.SKIPPED;
            open(xml, name, 1, status == Status.FAILED ? 1 : 0, skipped ? 1 : 0, duration, planAt);
            testCase(xml, name, name, feature.uri(), status, duration, own, featureOut);
            xml.append("</testsuite>\n");
            return status == Status.FAILED;
        }
        List<PlanNode> scenarios = run.scenarios(feature);
        int failed = 0;
        int skipped = 0;
        for (PlanNode scenario : scenarios) {
            Status status = own(scenario);
            failed += status == Status.FAILED ? 1 : 0;
            skipped += status == Status.PENDING || status == Status.SKIPPED ? 1 : 0;
        }
        boolean ownCase = own != null && failed == 0;
        int failures = failed + (ownCase ? 1 : 0);
        open(xml, name, scenarios.size() + (ownCase ? 1 : 0), failures, skipped, duration, planAt);
        for (PlanNode scenario : scenarios) {
            testCase(xml, name, scenario.displayName(), scenario.uri(), own(scenario), duration(scenario),
                    failure(scenario).orElse(null), publishedLines.getOrDefault(scenario.id(), List.of()));
        }
        if (ownCase) {
            testCase(xml, name, name, feature.uri(), Status.FAILED, duration, own, featureOut);
        } else if (!featureOut.isEmpty()) {
            xml.append("<system-out>").append(text(String.join("\n", featureOut) + "\n")).append("</system-out>\n");
        }
        xml.append("</testsuite>\n");
        return failures > 0;
    }

    private static void open(StringBuilder xml, String name, int tests, int failures, int skipped, Duration time,
                             @Nullable Instant timestamp) {
        xml.append("<testsuite name=\"").append(attribute(name)).append("\" tests=\"").append(tests)
                .append("\" failures=\"").append(failures).append("\" errors=\"0\" skipped=\"").append(skipped)
                .append("\" time=\"").append(seconds(time)).append('"');
        if (timestamp != null) {
            xml.append(" timestamp=\"").append(attribute(timestamp.toString())).append('"');
        }
        xml.append(">\n");
    }

    private static void testCase(StringBuilder xml, String suite, String name, @Nullable String file, Status status,
                                 Duration time, @Nullable Failure failure, List<String> out) {
        xml.append("<testcase classname=\"").append(attribute(suite)).append("\" name=\"").append(attribute(name))
                .append('"');
        if (file != null) {
            xml.append(" file=\"").append(attribute(file)).append('"');
        }
        xml.append(" time=\"").append(seconds(time)).append("\">");
        switch (status) {
            case PASSED -> { }
            case FAILED -> {
                xml.append("<failure");
                if (failure != null) {
                    xml.append(" type=\"").append(attribute(failure.type())).append('"');
                    String message = failure.message();
                    if (message != null) {
                        xml.append(" message=\"").append(attribute(message)).append('"');
                    }
                    xml.append('>').append(text(failure.trace())).append("</failure>");
                } else {
                    xml.append("/>");
                }
            }
            case PENDING -> {
                String message = failure != null && failure.message() != null ? "pending: " + failure.message()
                        : "pending";
                xml.append("<skipped message=\"").append(attribute(message)).append("\"/>");
            }
            case SKIPPED -> xml.append("<skipped message=\"skipped\"/>");
        }
        if (!out.isEmpty()) {
            xml.append("<system-out>").append(text(String.join("\n", out) + "\n")).append("</system-out>");
        }
        xml.append("</testcase>\n");
    }

    /** The failure of the first node under {@code node} that failed with one, in the order of the plan. */
    private Optional<Failure> firstFailure(PlanNode node) {
        for (PlanNode child : node.children()) {
            Optional<Failure> failure = own(child) == Status.FAILED ? failure(child) : Optional.empty();
            failure = failure.or(() -> firstFailure(child));
            if (failure.isPresent()) {
                return failure;
            }
        }
        return Optional.empty();
    }

    private Status own(PlanNode node) {
        return run.completed(node.id()).map(done -> done.outcome().status()).orElse(Status.SKIPPED);
    }

    private Optional<Failure> failure(PlanNode node) {
        return run.completed(node.id()).map(NodeCompleted::outcome).map(outcome -> outcome.failure());
    }

    private Duration duration(PlanNode node) {
        return run.completed(node.id()).map(done -> done.outcome().duration()).orElse(Duration.ZERO);
    }

    /**
     * {@code duration} in seconds, to the millisecond, rounded half up: from its seconds and nanoseconds, as an
     * outcome read from events may last longer than nanoseconds count in a {@code long}.
     *
     * @throws IllegalArgumentException if {@code duration} is negative, as no outcome's is
     */
    static String seconds(Duration duration) {
        if (duration.isNegative()) {
            throw new IllegalArgumentException("duration cannot be negative: " + duration);
        }
        long whole = duration.getSeconds();
        int fraction = (duration.getNano() + 500_000) / 1_000_000;
        if (fraction == 1000) {
            whole++;
            fraction = 0;
        }
        // unsigned, so the longest duration's seconds, rounded up past Long.MAX_VALUE, still print right
        return Long.toUnsignedString(whole) + "." + (fraction < 100 ? "0" : "") + (fraction < 10 ? "0" : "")
                + fraction;
    }

    /** {@code value} as the value of an attribute, its line breaks and tabs kept. */
    private static String attribute(String value) {
        StringBuilder escaped = new StringBuilder();
        valid(value).codePoints().forEach(c -> {
            switch (c) {
                case '&' -> escaped.append("&amp;");
                case '<' -> escaped.append("&lt;");
                case '>' -> escaped.append("&gt;");
                case '"' -> escaped.append("&quot;");
                case '\t' -> escaped.append("&#9;");
                case '\n' -> escaped.append("&#10;");
                case '\r' -> escaped.append("&#13;");
                default -> escaped.appendCodePoint(c);
            }
        });
        return escaped.toString();
    }

    /** {@code value} as an element's text, its carriage returns kept. */
    private static String text(String value) {
        StringBuilder escaped = new StringBuilder();
        valid(value).codePoints().forEach(c -> {
            switch (c) {
                case '&' -> escaped.append("&amp;");
                case '<' -> escaped.append("&lt;");
                case '>' -> escaped.append("&gt;");
                case '\r' -> escaped.append("&#13;");
                default -> escaped.appendCodePoint(c);
            }
        });
        return escaped.toString();
    }

    /** {@code text} without what XML 1.0 cannot hold: control characters, unpaired surrogates and non-characters. */
    private static String valid(String text) {
        StringBuilder clean = new StringBuilder(text.length());
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (Character.isHighSurrogate(c) && i + 1 < text.length() && Character.isLowSurrogate(text.charAt(i + 1))) {
                clean.append(c).append(text.charAt(++i));
            } else if (c == 0x9 || c == 0xA || c == 0xD || (c >= 0x20 && c <= 0xD7FF) || (c >= 0xE000 && c <= 0xFFFD)) {
                clean.append(c);
            }
        }
        return clean.toString();
    }
}
