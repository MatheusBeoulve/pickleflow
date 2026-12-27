package io.github.pickleflow.platform.interchange;

import io.github.pickleflow.gherkin.model.DataTable;
import io.github.pickleflow.gherkin.model.DocString;
import io.github.pickleflow.interchange.events.AroundFinished;
import io.github.pickleflow.interchange.events.AroundKind;
import io.github.pickleflow.interchange.events.AroundPhase;
import io.github.pickleflow.interchange.events.AroundStarted;
import io.github.pickleflow.interchange.events.Content;
import io.github.pickleflow.interchange.events.Failure;
import io.github.pickleflow.interchange.events.Kind;
import io.github.pickleflow.interchange.events.NodeCompleted;
import io.github.pickleflow.interchange.events.NodeFinished;
import io.github.pickleflow.interchange.events.NodeStarted;
import io.github.pickleflow.interchange.events.Outcome;
import io.github.pickleflow.interchange.events.Plan;
import io.github.pickleflow.interchange.events.PlanAround;
import io.github.pickleflow.interchange.events.PlanBackground;
import io.github.pickleflow.interchange.events.PlanDocString;
import io.github.pickleflow.interchange.events.PlanMatch;
import io.github.pickleflow.interchange.events.PlanNode;
import io.github.pickleflow.interchange.events.PlanPolicy;
import io.github.pickleflow.interchange.events.PlanSource;
import io.github.pickleflow.interchange.events.PlanTag;
import io.github.pickleflow.interchange.events.Published;
import io.github.pickleflow.interchange.events.RunEvent;
import io.github.pickleflow.interchange.events.Status;
import io.github.pickleflow.interchange.events.Value;
import io.github.pickleflow.platform.api.Around;
import io.github.pickleflow.platform.api.Completed;
import io.github.pickleflow.platform.api.Content.Binary;
import io.github.pickleflow.platform.api.Container;
import io.github.pickleflow.platform.api.Descriptor;
import io.github.pickleflow.platform.api.Event;
import io.github.pickleflow.platform.api.EventListener;
import io.github.pickleflow.platform.api.Finished;
import io.github.pickleflow.platform.api.Leaf;
import io.github.pickleflow.platform.api.Node;
import io.github.pickleflow.platform.api.Result;
import io.github.pickleflow.platform.api.Started;
import io.github.pickleflow.platform.api.Value.Decimal;
import io.github.pickleflow.platform.api.Value.Fields;
import io.github.pickleflow.platform.api.Value.Flag;
import io.github.pickleflow.platform.api.Value.Items;
import org.jspecify.annotations.Nullable;

import java.io.PrintWriter;
import java.io.StringWriter;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Consumer;
import java.util.regex.Pattern;

/**
 * A JVM run's {@link Event}s as the interchange {@link RunEvent}s they are, handed to whatever reads them, such as a
 * report: the run's {@link Plan} first, as soon as an event of the run's own node shows its tree, which is when the run
 * starts. Whoever reads the events is told nothing of when they end: a host closes what it handed them to itself.
 *
 * <p>Events of other nodes before then are held, and told of after the plan. A failure is told of with its
 * {@linkplain Throwable#printStackTrace() stack trace}; the same {@link Throwable}, told of again, keeps its id.</p>
 *
 * @since 0.1.0
 */
public final class InterchangeEvents implements EventListener {

    /** What the plans of JVM runs name as their producer. */
    public static final String PRODUCER = "pickleflow-jvm";

    /** The most bytes published content holds unless told otherwise: 10 MiB. */
    public static final long DEFAULT_MAX_CONTENT_BYTES = 10L * 1024 * 1024;

    private static final System.Logger LOG = System.getLogger(InterchangeEvents.class.getName());

    /** The line, example row and duplicate of a node's id, after its feature file. */
    private static final Pattern ID_SUFFIX = Pattern.compile(":\\d+(?:@\\d+)?(?:#\\d+)?$");

    private final Consumer<? super RunEvent> events;
    private final long maxContentBytes;
    private final IdentityHashMap<Throwable, String> failureIds = new IdentityHashMap<>();
    /** What happened before the plan was known, to tell of after it. */
    private final List<RunEvent> held = new ArrayList<>();
    private boolean planned;

    /**
     * @param events what reads the run's events, in order
     */
    public InterchangeEvents(Consumer<? super RunEvent> events) {
        this(events, DEFAULT_MAX_CONTENT_BYTES);
    }

    /**
     * @param events          what reads the run's events, in order
     * @param maxContentBytes the most bytes published content may hold, as bytes or as UTF-8 text; larger content is
     *                        left out of its event, which tells of it under {@value Published#OMITTED}
     * @throws IllegalArgumentException if {@code maxContentBytes} is negative
     */
    public InterchangeEvents(Consumer<? super RunEvent> events, long maxContentBytes) {
        this.events = Objects.requireNonNull(events, "events");
        if (maxContentBytes < 0) {
            throw new IllegalArgumentException("the most bytes content may hold cannot be negative: " + maxContentBytes);
        }
        this.maxContentBytes = maxContentBytes;
    }

    /**
     * @param descriptor a node's descriptor
     * @return the feature file it is in, relative to where the run reads features, with {@code /} between folders;
     *         empty for the run
     */
    public static String featurePath(Descriptor descriptor) {
        Objects.requireNonNull(descriptor, "descriptor");
        if (descriptor.kind() == Descriptor.Kind.RUN) {
            return "";
        }
        return ID_SUFFIX.matcher(descriptor.id()).replaceFirst("").replace('\\', '/');
    }

    @Override
    public void on(Event event) {
        Objects.requireNonNull(event, "event");
        List<RunEvent> translated = new ArrayList<>(2);
        synchronized (failureIds) {
            Node node = event.node();
            String id = node.descriptor().id();
            if (!planned && node.descriptor().kind() == Descriptor.Kind.RUN) {
                planned = true;
                translated.add(new Plan(PRODUCER, plan(node), event.timestamp()));
                translated.addAll(held);
                held.clear();
            }
            switch (event) {
                case Started started -> translated.add(new NodeStarted(id, started.timestamp()));
                case io.github.pickleflow.platform.api.AroundStarted started -> translated.add(
                        new AroundStarted(id, started.around().name(), kind(started.around()), started.index(),
                                started.timestamp()));
                case io.github.pickleflow.platform.api.AroundFinished finished -> translated.add(
                        new AroundFinished(id, finished.around().name(), kind(finished.around()), finished.index(),
                                outcome(finished.result()), finished.timestamp(),
                                finished.wrapped() == null ? null : outcome(finished.wrapped())));
                case Finished finished -> translated.add(
                        new NodeFinished(id, outcome(finished.result()), finished.timestamp()));
                case Completed completed -> translated.add(
                        new NodeCompleted(id, outcome(completed.result()), completed.timestamp()));
                case io.github.pickleflow.platform.api.Published published -> translated.add(published(id, published));
            }
            if (!planned) {
                held.addAll(translated);
                return;
            }
        }
        translated.forEach(events);
    }

    private static PlanNode plan(Node node) {
        Descriptor descriptor = node.descriptor();
        List<PlanNode> children = new ArrayList<>();
        if (node instanceof Container container) {
            for (Node child : container.children()) {
                children.add(plan(child));
            }
        }
        return new PlanNode(descriptor.id(), Kind.valueOf(descriptor.kind().name()), descriptor.name(),
                node instanceof Leaf, featurePath(descriptor),
                descriptor.uri() == null ? null : descriptor.uri().toString(), descriptor.location().line(),
                descriptor.location().column(), descriptor.tags().stream().map(tag -> tag.name()).toList(),
                node.policies().stream().map(policy -> new PlanPolicy(policy.name(), fields(policy.attributes())))
                        .toList(),
                node.arounds().stream().map(around -> new PlanAround(around.name(), kind(around),
                        phase(around.phase()), around.location())).toList(),
                children, source(descriptor.source()), match(descriptor.match()));
    }

    private static AroundPhase phase(Around.Phase phase) {
        return switch (phase) {
            case AROUND -> AroundPhase.AROUND;
            case BEFORE -> AroundPhase.BEFORE;
            case AFTER -> AroundPhase.AFTER;
        };
    }

    private static PlanSource source(Descriptor.Source source) {
        DocString docString = source.docString();
        DataTable table = source.dataTable();
        Descriptor.Heading background = source.background();
        return new PlanSource(source.keyword(), source.description(),
                source.tags().stream().map(tag -> new PlanTag(tag.name(), tag.line(), tag.column())).toList(),
                docString == null ? null : new PlanDocString(docString.content(), docString.contentType(),
                        docString.delimiter(), docString.line()),
                table == null ? List.of() : table.rows(), source.backgroundStep(),
                background == null ? null : new PlanBackground(background.keyword(), background.name(),
                        background.description(), background.line()));
    }

    private static @Nullable PlanMatch match(Descriptor.@Nullable Match match) {
        return match == null ? null : new PlanMatch(match.location(), match.arguments().stream()
                .map(argument -> new PlanMatch.Argument(argument.value(), argument.value() == null ? -1
                        : argument.offset()))
                .toList());
    }

    private static Map<String, Value> fields(Map<String, io.github.pickleflow.platform.api.Value> values) {
        Map<String, Value> fields = new LinkedHashMap<>();
        values.forEach((name, value) -> fields.put(name, value(value)));
        return fields;
    }

    private static Value value(io.github.pickleflow.platform.api.Value value) {
        return switch (value) {
            case io.github.pickleflow.platform.api.Value.Text text -> new Value.Text(text.value());
            case Decimal decimal -> new Value.Decimal(decimal.value());
            case Flag flag -> new Value.Flag(flag.value());
            case Items items ->
                    new Value.Items(items.values().stream().map(InterchangeEvents::value).toList());
            case Fields named -> new Value.Fields(fields(named.values()));
        };
    }

    /** {@code published} as the event of node {@code id}, its content left out if it holds more than the cap. */
    private Published published(String id, io.github.pickleflow.platform.api.Published published) {
        Map<String, Value> data = fields(published.data());
        io.github.pickleflow.platform.api.Content content = published.content();
        if (content != null) {
            long size = switch (content.body()) {
                case io.github.pickleflow.platform.api.Content.Text text ->
                        text.value().getBytes(StandardCharsets.UTF_8).length;
                case Binary binary -> binary.size();
            };
            if (size > maxContentBytes) {
                LOG.log(System.Logger.Level.WARNING, () -> "The " + published.type() + " published in '" + id
                        + "' holds " + size + " bytes of " + content.mediaType() + ", more than the "
                        + maxContentBytes + " content may hold, so its content is left out of the run's events");
                Map<String, Value> withOmitted = new LinkedHashMap<>(data);
                withOmitted.put(Published.OMITTED, new Value.Fields(Map.of(
                        "mediaType", new Value.Text(content.mediaType()),
                        "bytes", new Value.Decimal(BigDecimal.valueOf(size)))));
                return new Published(id, published.around(), published.type(), withOmitted, null,
                        published.timestamp());
            }
        }
        return new Published(id, published.around(), published.type(), data, content(content),
                published.timestamp());
    }

    private static @Nullable Content content(io.github.pickleflow.platform.api.@Nullable Content content) {
        if (content == null) {
            return null;
        }
        return new Content(content.mediaType(), switch (content.body()) {
            case io.github.pickleflow.platform.api.Content.Text text -> new Content.Text(text.value());
            case Binary binary ->
                    new Content.Base64(Base64.getEncoder().encodeToString(binary.bytes()));
        });
    }

    private static AroundKind kind(Around around) {
        return switch (around.kind()) {
            case AROUND -> AroundKind.AROUND;
            case CONFIGURER -> AroundKind.CONFIGURER;
        };
    }

    private Outcome outcome(Result result) {
        Throwable thrown = result.failure();
        return new Outcome(Status.valueOf(result.status().name()), result.duration(),
                thrown == null ? null : failure(thrown, Collections.newSetFromMap(new IdentityHashMap<>())));
    }

    /** The failure {@code thrown} is, with the ones it suppressed that are not among those {@code seen}. */
    private Failure failure(Throwable thrown, Set<Throwable> seen) {
        seen.add(thrown);
        List<Failure> suppressed = new ArrayList<>();
        for (Throwable each : thrown.getSuppressed()) {
            if (!seen.contains(each)) {
                suppressed.add(failure(each, seen));
            }
        }
        Throwable cause = thrown.getCause();
        return new Failure(idOf(thrown), thrown.getMessage(), thrown.getClass().getName(), trace(thrown),
                cause == null ? null : idOf(cause), suppressed);
    }

    private String idOf(Throwable thrown) {
        return failureIds.computeIfAbsent(thrown, ignored -> "f" + (failureIds.size() + 1));
    }

    private static String trace(Throwable thrown) {
        StringWriter trace = new StringWriter();
        thrown.printStackTrace(new PrintWriter(trace));
        return trace.toString();
    }
}
