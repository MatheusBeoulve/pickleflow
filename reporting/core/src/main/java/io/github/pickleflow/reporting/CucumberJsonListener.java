package io.github.pickleflow.reporting;

import io.github.pickleflow.interchange.events.AroundFinished;
import io.github.pickleflow.interchange.events.AroundPhase;
import io.github.pickleflow.interchange.events.Content;
import io.github.pickleflow.interchange.events.Failure;
import io.github.pickleflow.interchange.events.Kind;
import io.github.pickleflow.interchange.events.NodeCompleted;
import io.github.pickleflow.interchange.events.NodeStarted;
import io.github.pickleflow.interchange.events.Outcome;
import io.github.pickleflow.interchange.events.PlanAround;
import io.github.pickleflow.interchange.events.PlanBackground;
import io.github.pickleflow.interchange.events.PlanDocString;
import io.github.pickleflow.interchange.events.PlanMatch;
import io.github.pickleflow.interchange.events.PlanNode;
import io.github.pickleflow.interchange.events.PlanTag;
import io.github.pickleflow.interchange.events.Published;
import io.github.pickleflow.interchange.events.RunEvent;
import io.github.pickleflow.interchange.events.Status;
import io.github.pickleflow.interchange.events.Value;
import io.github.pickleflow.interchange.results.JsonLine;
import io.github.pickleflow.reporting.api.RunListener;
import org.jspecify.annotations.Nullable;

import java.net.URI;
import java.net.URISyntaxException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/**
 * Writes a run as Cucumber's JSON report, the {@code cucumber.json} that tools reading Cucumber's results take, when it
 * is closed: a feature for each feature, an element for each of its scenarios, those of its rules and outlines
 * included, the steps a scenario's background gave it as an element of their own before it, and each step's result,
 * with what was attached or logged while it ran. A retried scenario is written as its last attempt ran. Ids, outline
 * rows and timestamps are written as Cucumber 7 writes them.
 *
 * <p>It is written from the run's events alone: the plan tells how the feature file writes each element, its
 * keyword, description, tags, DocString and table, and the definition each step matched, a step with none being
 * {@code undefined}; Cucumber's hooks are the arounds with phase {@code before} or {@code after}, written as
 * {@code before} and {@code after} hooks of their scenario or step, each with its own result, time and what it
 * attached or logged, told from how its around ended and how what it wrapped did; a hook that did not run is
 * {@code skipped}. A scenario
 * failing with none of its steps or hooks failing, as something else around it did, has its failure written as a
 * failed {@code before} hook when none of its steps ran, else as a failed {@code after} hook. The scenario's background
 * is an element of its own when its feature has one, holding the steps of its rule's background too, as Cucumber
 * writes them.</p>
 *
 * <p>Of a run whose plan does not tell how its feature file is written, a step's keyword is the first word of its
 * name, a scenario's is {@code Scenario}, or {@code Scenario Outline} for an outline's row, and a background's steps are
 * those of a scenario before the line it, or its outline, starts on, the background's line the one above its first
 * step.</p>
 *
 * <p>What failed outside every scenario, the run or a feature that could not run, is written as Cucumber writes a run
 * that failed: a feature of its own, {@code Test run failed}, with a failed step for each. Nothing is written for a run
 * whose plan it was not told of.</p>
 *
 * @since 0.1.0
 */
public final class CucumberJsonListener implements RunListener {

    private static final DateTimeFormatter TIMESTAMP =
            DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss.SSSXXX").withZone(ZoneOffset.UTC);

    private final Appendable out;
    private final @Nullable URI workingDirectory;
    private final RunRecord run = new RunRecord();
    /** When each scenario's last attempt started. */
    private final Map<String, Instant> started = new HashMap<>();
    /** The step each scenario's last attempt runs, or ran last. */
    private final Map<String, String> running = new HashMap<>();
    /** What was published while each step of a scenario's last attempt ran. */
    private final Map<String, List<Published>> published = new HashMap<>();
    /** How each around of a node's last attempt finished, by node, then its index in {@code node.arounds()}. */
    private final Map<String, Map<Integer, AroundFinished>> aroundsFinished = new HashMap<>();
    /** What was published while each around of a node's last attempt ran, by node, then its index. */
    private final Map<String, Map<Integer, List<Published>>> aroundPublished = new HashMap<>();
    private boolean closed;

    /**
     * @param out              where to write the document, in one piece
     * @param workingDirectory the directory the run worked in, as an absolute {@code file:} URI ending in {@code /}, for
     *                         the feature files under it to be written relative to it, as Cucumber writes them;
     *                         {@code null} to write them as the run gives them
     */
    public CucumberJsonListener(Appendable out, @Nullable URI workingDirectory) {
        this.out = Objects.requireNonNull(out, "out");
        this.workingDirectory = workingDirectory;
    }

    @Override
    public void on(RunEvent event) {
        run.on(event);
        switch (event) {
            case NodeStarted start -> run.node(start.node()).ifPresent(node -> started(node, start.at()));
            case AroundFinished finish -> {
                int index = finish.index();
                if (index < 0) {
                    PlanNode node = run.node(finish.node()).orElse(null);
                    if (node == null) {
                        return;
                    }
                    index = findUnfinishedAround(node, finish.around());
                    if (index < 0) {
                        return;
                    }
                }
                aroundsFinished.computeIfAbsent(finish.node(), id -> new HashMap<>()).put(index, finish);
            }
            case Published told -> {
                if (told.around() >= 0) {
                    aroundPublished.computeIfAbsent(told.node(), id -> new HashMap<>())
                            .computeIfAbsent(told.around(), i -> new ArrayList<>()).add(told);
                } else {
                    run.node(told.node()).flatMap(this::stepOf).ifPresent(step ->
                            published.computeIfAbsent(step, id -> new ArrayList<>()).add(told));
                }
            }
            default -> {
                // the plan, completions, node endings and around starts: the plan and completions hold what is needed
            }
        }
    }

    /** Fallback for event streams omitting around indices: matches the last unfinished slot of {@code name}. */
    private int findUnfinishedAround(PlanNode node, String name) {
        Map<Integer, AroundFinished> finished = aroundsFinished.getOrDefault(node.id(), Map.of());
        for (int place = node.arounds().size() - 1; place >= 0; place--) {
            if (!finished.containsKey(place) && node.arounds().get(place).name().equals(name)) {
                return place;
            }
        }
        return -1;
    }

    private void started(PlanNode node, Instant at) {
        if (node.kind() == Kind.SCENARIO) {
            started.put(node.id(), at);
            running.remove(node.id());
            forget(node);
            node.children().forEach(step -> {
                published.remove(step.id());
                forget(step);
            });
        } else if (node.kind() == Kind.STEP) {
            run.scenario(node.id()).ifPresent(scenario -> running.put(scenario.id(), node.id()));
        }
    }

    /** Forgets the arounds of an attempt of {@code node} before it runs again. */
    private void forget(PlanNode node) {
        aroundsFinished.remove(node.id());
        aroundPublished.remove(node.id());
    }

    /** The step what was published on {@code node} goes with: the step, or the one its scenario runs, else its first. */
    private Optional<String> stepOf(PlanNode node) {
        if (node.kind() == Kind.STEP) {
            return Optional.of(node.id());
        }
        return run.scenario(node.id()).flatMap(scenario -> Optional.ofNullable(running.get(scenario.id()))
                .or(() -> scenario.children().stream().map(PlanNode::id).findFirst()));
    }

    @Override
    public void close() {
        if (closed) {
            return;
        }
        closed = true;
        run.root().ifPresent(root -> Output.append(out, JsonLine.write(document(root)) + "\n"));
    }

    private List<Object> document(PlanNode root) {
        List<Object> features = new ArrayList<>();
        List<Object> failures = new ArrayList<>();
        for (PlanNode feature : root.children()) {
            List<PlanNode> scenarios = run.scenarios(feature);
            if (feature.kind() == Kind.FEATURE && !feature.leaf()) {
                features.add(feature(feature, scenarios));
            }
            failed(feature, scenarios).ifPresent(failure -> failures.add(failedStep(feature.displayName(), failure)));
        }
        if (failures.isEmpty()) {
            failed(root, run.scenarios(root)).ifPresent(failure -> failures.add(failedStep(root.displayName(), failure)));
        }
        if (!failures.isEmpty()) {
            features.add(failedRun(failures));
        }
        return features;
    }

    /** How {@code node} failed of itself, outside every scenario, if it did. */
    private Optional<Failure> failed(PlanNode node, List<PlanNode> scenarios) {
        Outcome outcome = run.completed(node.id()).map(NodeCompleted::outcome).orElse(null);
        if (outcome == null || outcome.status() != Status.FAILED
                || scenarios.stream().anyMatch(scenario -> run.status(scenario) == Status.FAILED)) {
            return Optional.empty();
        }
        return Optional.ofNullable(outcome.failure());
    }

    private Map<String, Object> feature(PlanNode feature, List<PlanNode> scenarios) {
        Map<String, Object> json = new LinkedHashMap<>();
        json.put("uri", uri(feature.uri()));
        json.put("id", id(feature.name()));
        json.put("keyword", keyword(feature, "Feature"));
        json.put("name", feature.name());
        json.put("description", feature.source().description());
        json.put("line", feature.line());
        json.put("tags", feature.source().tags().isEmpty()
                ? feature.tags().stream().map(name -> featureTag(new PlanTag(name, 0, 0))).toList()
                : feature.source().tags().stream().map(CucumberJsonListener::featureTag).toList());
        List<Object> elements = new ArrayList<>();
        Map<String, Integer> exampleRows = new HashMap<>();
        for (PlanNode scenario : scenarios) {
            elements.addAll(elements(feature, scenario, exampleRows));
        }
        json.put("elements", elements);
        return json;
    }

    private static Object featureTag(PlanTag written) {
        Map<String, Object> tag = new LinkedHashMap<>();
        tag.put("name", written.name());
        tag.put("type", "Tag");
        if (written.line() > 0) {
            Map<String, Object> location = new LinkedHashMap<>();
            location.put("line", written.line());
            location.put("column", written.column());
            tag.put("location", location);
        }
        return tag;
    }

    /** Its keyword as written, else {@code fallback}. */
    private static String keyword(PlanNode node, String fallback) {
        return node.source().keyword().isEmpty() ? fallback : node.source().keyword();
    }

    /**
     * The scenario's background, if its feature has one, then the scenario, as Cucumber writes them: the background's
     * element holds the steps of the rule's background too, which go with the scenario's own when the feature has none.
     */
    private List<Object> elements(PlanNode feature, PlanNode scenario, Map<String, Integer> exampleRows) {
        Optional<PlanNode> outline = ancestor(scenario, Kind.OUTLINE);
        PlanBackground featureBackground = feature.source().background();
        boolean known = !scenario.source().keyword().isEmpty();
        int starts = outline.map(PlanNode::line).orElse(scenario.line());
        List<PlanNode> background = new ArrayList<>();
        List<PlanNode> own = new ArrayList<>();
        for (PlanNode step : scenario.children()) {
            boolean ofBackground = known ? step.source().backgroundStep() && featureBackground != null
                    : own.isEmpty() && step.line() < starts;
            (ofBackground ? background : own).add(step);
        }
        List<Object> elements = new ArrayList<>();
        if (featureBackground != null || !background.isEmpty()) {
            Map<String, Object> json = new LinkedHashMap<>();
            json.put("line", featureBackground != null ? featureBackground.line()
                    : Math.max(0, background.get(0).line() - 1));
            json.put("name", featureBackground != null ? featureBackground.name() : "");
            json.put("description", featureBackground != null ? featureBackground.description() : "");
            json.put("type", "background");
            json.put("keyword", featureBackground != null ? featureBackground.keyword() : "Background");
            json.put("steps", background.stream().map(this::step).toList());
            elements.add(json);
        }
        Map<String, Object> json = new LinkedHashMap<>();
        Instant at = started.get(scenario.id());
        if (at != null) {
            json.put("start_timestamp", TIMESTAMP.format(at));
        }
        json.put("line", scenario.line());
        json.put("name", scenario.name());
        json.put("description", scenario.source().description());
        json.put("id", outline.map(it -> rowId(feature, it, scenario, exampleRows))
                .orElseGet(() -> scenarioId(feature, scenario)));
        json.put("type", "scenario");
        json.put("keyword", keyword(scenario, outline.isPresent() ? "Scenario Outline" : "Scenario"));
        json.put("steps", own.stream().map(this::step).toList());
        List<Object> before = hooks(scenario, AroundPhase.BEFORE);
        List<Object> after = hooks(scenario, AroundPhase.AFTER);
        if (before.stream().noneMatch(CucumberJsonListener::failedHook)
                && after.stream().noneMatch(CucumberJsonListener::failedHook)) {
            hookFailure(scenario).ifPresent(failure -> (scenario.children().stream().anyMatch(step -> run
                    .completed(step.id()).filter(done -> done.outcome().status() != Status.SKIPPED).isPresent())
                    ? after : before).add(Map.of("result", failedResult(failure))));
        }
        if (!before.isEmpty()) {
            json.put("before", before);
        }
        if (!after.isEmpty()) {
            json.put("after", after);
        }
        if (!scenario.tags().isEmpty()) {
            json.put("tags", scenario.tags().stream().map(tag -> (Object) Map.of("name", tag)).toList());
        }
        elements.add(json);
        return elements;
    }

    /**
     * How the scenario failed when none of its steps did: something around them did, such as a hook, which Cucumber
     * writes as a failed hook.
     */
    private Optional<Failure> hookFailure(PlanNode scenario) {
        Outcome outcome = run.completed(scenario.id()).map(NodeCompleted::outcome).orElse(null);
        if (outcome == null || outcome.status() != Status.FAILED || scenario.children().stream()
                .anyMatch(step -> run.completed(step.id()).map(done -> done.outcome().status())
                        .orElse(Status.SKIPPED) == Status.FAILED)) {
            return Optional.empty();
        }
        return Optional.ofNullable(outcome.failure());
    }

    /**
     * The hooks of {@code node} that run in {@code phase}, before or after what they wrap, as Cucumber writes them, in
     * the order they run: each with its method, and its own result, without what it wrapped; one that did not run is
     * skipped.
     */
    private List<Object> hooks(PlanNode node, AroundPhase phase) {
        List<Object> hooks = new ArrayList<>();
        Map<Integer, List<Published>> publishedByAround = aroundPublished.getOrDefault(node.id(), Map.of());
        for (int place = 0; place < node.arounds().size(); place++) {
            PlanAround around = node.arounds().get(place);
            if (around.phase() != phase) {
                continue;
            }
            Map<String, Object> json = new LinkedHashMap<>();
            json.put("result", hookResult(node, place, phase == AroundPhase.BEFORE));
            if (!around.location().isEmpty()) {
                json.put("match", Map.of("location", around.location()));
            }
            List<Object> embeddings = new ArrayList<>();
            List<Object> output = new ArrayList<>();
            told(publishedByAround.getOrDefault(place, List.of()), embeddings, output);
            if (!embeddings.isEmpty()) {
                json.put("embeddings", embeddings);
            }
            if (!output.isEmpty()) {
                json.put("output", output);
            }
            hooks.add(json);
        }
        // a hook running after what it wraps runs as what it wraps ends: the innermost first
        return phase == AroundPhase.BEFORE ? hooks : hooks.reversed();
    }

    /**
     * How a hook's own code ended, told from how its around ended and how what it wrapped did: a hook before what it
     * wraps failed when its around did without proceeding; one after it, when its around failed otherwise than what it
     * wrapped did.
     */
    private Map<String, Object> hookResult(PlanNode node, int place, boolean before) {
        AroundFinished finish = aroundsFinished.getOrDefault(node.id(), Map.of()).get(place);
        if (finish == null) {
            return Map.of("status", "skipped");
        }
        Outcome wrapped = finish.wrapped();
        // a hook's own code runs either before what it wraps or after it: its time is the around's but what it wrapped
        Duration took = wrapped == null ? finish.outcome().duration()
                : finish.outcome().duration().minus(wrapped.duration());
        Failure failure = finish.outcome().failure();
        Failure passedThrough = wrapped == null ? null : wrapped.failure();
        boolean own = before ? wrapped == null
                : passedThrough == null || failure == null || !passedThrough.id().equals(failure.id());
        Map<String, Object> json = new LinkedHashMap<>();
        if (failure != null && own) {
            json.put("status", finish.outcome().status().name().toLowerCase(Locale.ROOT));
            json.put("error_message", failure.trace());
        } else {
            json.put("status", "passed");
        }
        if (!took.isNegative() && !took.isZero()) {
            json.put("duration", nanos(took));
        }
        return json;
    }

    private static boolean failedHook(Object hook) {
        return hook instanceof Map<?, ?> json && json.get("result") instanceof Map<?, ?> result
                && !"passed".equals(result.get("status")) && !"skipped".equals(result.get("status"));
    }

    /**
     * How the step's own code ended: when arounds wrap it, as the innermost that ran told what it wrapped ended, the
     * step skipped when that did not proceed; else as the step did.
     */
    private Optional<Outcome> stepOutcome(PlanNode step) {
        Optional<Outcome> outcome = run.completed(step.id()).map(NodeCompleted::outcome);
        Map<Integer, AroundFinished> finished = aroundsFinished.getOrDefault(step.id(), Map.of());
        for (int place = step.arounds().size() - 1; place >= 0; place--) {
            AroundFinished finish = finished.get(place);
            if (finish != null) {
                Outcome wrapped = finish.wrapped();
                return Optional.of(wrapped == null ? new Outcome(Status.SKIPPED, Duration.ZERO, null) : wrapped);
            }
        }
        return outcome;
    }

    /** As Cucumber gives it: the feature's id and the scenario's, a scenario of a rule with no feature id. */
    private String scenarioId(PlanNode feature, PlanNode scenario) {
        return parentId(feature, scenario) + ";" + id(scenario.name());
    }

    /** As Cucumber gives it: the outline's, its examples' and the row's place in its table, the header being 1. */
    private String rowId(PlanNode feature, PlanNode outline, PlanNode row, Map<String, Integer> exampleRows) {
        PlanNode examples = run.parent(row.id()).orElseThrow();
        int rowNumber = exampleRows.merge(examples.id(), 2, (current, ignored) -> current + 1);
        return parentId(feature, outline) + ";" + id(outline.name()) + ";" + id(examples.name()) + ";" + rowNumber;
    }

    private String parentId(PlanNode feature, PlanNode node) {
        return ancestor(node, Kind.RULE).isPresent() ? "" : id(feature.name());
    }

    private Optional<PlanNode> ancestor(PlanNode node, Kind kind) {
        for (PlanNode parent = run.parent(node.id()).orElse(null); parent != null;
             parent = run.parent(parent.id()).orElse(null)) {
            if (parent.kind() == kind) {
                return Optional.of(parent);
            }
        }
        return Optional.empty();
    }

    private Map<String, Object> step(PlanNode step) {
        Map<String, Object> json = new LinkedHashMap<>();
        String keyword = step.source().keyword();
        int space = keyword.isEmpty() ? step.name().indexOf(' ') : keyword.length();
        json.put("line", step.line());
        json.put("keyword", space < 0 ? "" : step.name().substring(0, space) + " ");
        json.put("name", space < 0 ? step.name() : step.name().substring(Math.min(space + 1, step.name().length())));
        PlanDocString docString = step.source().docString();
        if (docString != null) {
            Map<String, Object> doc = new LinkedHashMap<>();
            doc.put("value", docString.content());
            doc.put("line", docString.line());
            if (docString.mediaType() != null) {
                doc.put("content_type", docString.mediaType());
            }
            json.put("doc_string", doc);
        }
        if (!step.source().rows().isEmpty()) {
            json.put("rows", step.source().rows().stream().map(row -> (Object) Map.of("cells", row)).toList());
        }
        PlanMatch match = step.match();
        // a step of a known source with no match is one no definition matches: Cucumber's undefined, whatever ran
        boolean undefined = match == null && !keyword.isEmpty();
        if (match != null) {
            json.put("match", match(match));
        } else if (undefined) {
            json.put("match", Map.of());
        }
        json.put("result", undefined ? Map.of("status", "undefined") : stepOutcome(step)
                .map(CucumberJsonListener::result).orElseGet(() -> Map.of("status", "skipped")));
        List<Object> before = hooks(step, AroundPhase.BEFORE);
        if (!before.isEmpty()) {
            json.put("before", before);
        }
        List<Object> after = hooks(step, AroundPhase.AFTER);
        if (!after.isEmpty()) {
            json.put("after", after);
        }
        List<Object> embeddings = new ArrayList<>();
        List<Object> output = new ArrayList<>();
        told(published.getOrDefault(step.id(), List.of()), embeddings, output);
        if (!embeddings.isEmpty()) {
            json.put("embeddings", embeddings);
        }
        if (!output.isEmpty()) {
            json.put("output", output);
        }
        return json;
    }

    /** What was published, as Cucumber writes it: attachments as embeddings, logs as output. */
    private static void told(List<Published> published, List<Object> embeddings, List<Object> output) {
        for (Published told : published) {
            Content content = told.content();
            if (content == null) {
                continue;
            }
            if (Published.LOG.equals(told.type()) && content.body() instanceof Content.Text(String text)) {
                output.add(text);
            } else if (Published.ATTACHMENT.equals(told.type())) {
                Map<String, Object> embedding = new LinkedHashMap<>();
                embedding.put("data", switch (content.body()) {
                    case Content.Base64(String bytes) -> bytes;
                    case Content.Text(String text) ->
                            Base64.getEncoder().encodeToString(text.getBytes(StandardCharsets.UTF_8));
                });
                embedding.put("mime_type", content.mediaType());
                if (told.data().get("name") instanceof Value.Text(String name)) {
                    embedding.put("name", name);
                }
                embeddings.add(embedding);
            }
        }
    }

    private static Map<String, Object> match(PlanMatch match) {
        Map<String, Object> json = new LinkedHashMap<>();
        List<Object> arguments = new ArrayList<>();
        for (PlanMatch.Argument argument : match.arguments()) {
            Map<String, Object> took = new LinkedHashMap<>();
            if (argument.value() != null) {
                took.put("val", argument.value());
                took.put("offset", argument.offset());
            }
            arguments.add(took);
        }
        if (!arguments.isEmpty()) {
            json.put("arguments", arguments);
        }
        json.put("location", match.location());
        return json;
    }

    private static Map<String, Object> result(Outcome outcome) {
        Map<String, Object> json = new LinkedHashMap<>();
        json.put("status", outcome.status().name().toLowerCase(Locale.ROOT));
        Failure failure = outcome.failure();
        if (failure != null) {
            json.put("error_message", failure.trace());
        }
        // as Cucumber writes it: a skipped step always has its time, the time skipping it took, which may be zero
        if (!outcome.duration().isZero() || outcome.status() == Status.SKIPPED) {
            json.put("duration", nanos(outcome.duration()));
        }
        return json;
    }

    /** {@code duration} in nanoseconds, the longest a {@code long} counts when it lasts longer. */
    static long nanos(Duration duration) {
        try {
            return duration.toNanos();
        } catch (ArithmeticException tooLong) {
            return Long.MAX_VALUE;
        }
    }

    private static Map<String, Object> failedRun(List<Object> steps) {
        Map<String, Object> scenario = new LinkedHashMap<>();
        scenario.put("line", 0);
        scenario.put("name", "Failure while executing PickleFlow");
        scenario.put("description", "");
        scenario.put("id", "failure;failure-while-executing-pickleflow");
        scenario.put("type", "scenario");
        scenario.put("keyword", "Scenario");
        scenario.put("steps", steps);
        Map<String, Object> feature = new LinkedHashMap<>();
        feature.put("line", 0);
        feature.put("elements", List.of(scenario));
        feature.put("name", "Test run failed");
        feature.put("description", "There were errors during the execution");
        feature.put("id", "failure");
        feature.put("keyword", "Feature");
        feature.put("uri", "pickleflow:failure");
        feature.put("tags", List.of());
        return feature;
    }

    private static Map<String, Object> failedStep(String name, Failure failure) {
        Map<String, Object> step = new LinkedHashMap<>();
        step.put("line", 0);
        step.put("keyword", "Then ");
        step.put("name", name);
        step.put("result", failedResult(failure));
        return step;
    }

    private static Map<String, Object> failedResult(Failure failure) {
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("status", "failed");
        result.put("error_message", failure.trace());
        return result;
    }

    /** {@code name} as Cucumber makes an id of it. */
    static String id(String name) {
        StringBuilder out = new StringBuilder(name.length());
        for (int i = 0; i < name.length(); i++) {
            char c = name.charAt(i);
            if (c == ' ' || c == '\t' || c == '\n' || c == '\r' || c == '\f' || c == 0x0B
                    || c == '\'' || c == '_' || c == ',' || c == '!') {
                out.append('-');
            } else {
                out.append(c);
            }
        }
        return out.toString().toLowerCase(Locale.ROOT);
    }

    /** {@code uri} as Cucumber writes it: a file under the working directory relative to it. */
    private String uri(@Nullable String uri) {
        if (uri == null) {
            return "";
        }
        if (workingDirectory == null) {
            return uri;
        }
        try {
            URI place = new URI(uri);
            if (!"file".equals(place.getScheme())) {
                return uri;
            }
            URI relative = workingDirectory.relativize(place);
            return relative.isAbsolute() ? uri
                    : new URI("file", relative.getSchemeSpecificPart(), relative.getFragment()).toString();
        } catch (URISyntaxException e) {
            return uri;
        }
    }
}
