package io.github.pickleflow.platform.runtime;

import io.github.pickleflow.gherkin.dialect.classpath.ClasspathDialects;
import io.github.pickleflow.gherkin.model.Examples;
import io.github.pickleflow.gherkin.model.Feature;
import io.github.pickleflow.gherkin.model.GherkinException;
import io.github.pickleflow.gherkin.model.Location;
import io.github.pickleflow.gherkin.model.Scenario;
import io.github.pickleflow.gherkin.model.tag.MetaTagViolation;
import io.github.pickleflow.gherkin.parser.GherkinParser;
import io.github.pickleflow.gherkin.syntax.GherkinSyntaxParser;
import io.github.pickleflow.gherkin.syntax.tag.MetaTagValidator;
import io.github.pickleflow.glue.rules.FeaturePaths;
import io.github.pickleflow.injection.api.Lifetime;
import io.github.pickleflow.injection.api.ObjectContainer;
import io.github.pickleflow.platform.api.Around;
import io.github.pickleflow.platform.api.AroundDefinition;
import io.github.pickleflow.platform.api.Completed;
import io.github.pickleflow.platform.api.Container;
import io.github.pickleflow.platform.api.Descriptor;
import io.github.pickleflow.platform.api.Engine;
import io.github.pickleflow.platform.api.Event;
import io.github.pickleflow.platform.api.EventListener;
import io.github.pickleflow.platform.api.ExecutableSpecification;
import io.github.pickleflow.platform.api.Leaf;
import io.github.pickleflow.platform.api.Node;
import io.github.pickleflow.platform.api.ObserverDefinition;
import io.github.pickleflow.platform.api.OnChildFailure;
import io.github.pickleflow.platform.api.PendingException;
import io.github.pickleflow.platform.api.Result;
import io.github.pickleflow.platform.api.Status;
import io.github.pickleflow.platform.api.TagDefinition;
import io.github.pickleflow.platform.runtime.internal.FeatureReader;
import io.github.pickleflow.platform.tree.BuildProblem;
import io.github.pickleflow.platform.tree.TreeBuilder;
import org.jspecify.annotations.Nullable;

import java.net.URI;
import java.net.URISyntaxException;
import java.security.CodeSource;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.ServiceLoader;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Predicate;

/**
 * Assembles and runs a run: reads the features of the {@link ExecutableSpecification}s where they are now, builds
 * their execution trees from the glue of their compilations, puts the selected features under a
 * {@link Descriptor.Kind#RUN RUN} node wrapped in the run arounds, registers the glue, opens the run's lifetime, makes
 * the observers from it, runs the tree with an {@link Engine}, and closes the lifetime after the run's last event.
 *
 * <pre>{@code
 * Result result = Launcher.builder(engine, objects)
 *         .discover(Thread.currentThread().getContextClassLoader())
 *         .parallelism(4)
 *         .observer(lifetime -> lifetime.getInstance(JsonReport.class))
 *         .build()
 *         .run();
 * }</pre>
 *
 * <p>A feature file is read in the dialect its {@code # language:} header names, from the dialect jars on the class
 * path that loaded its specification; English is built in. A file that cannot be read or bound, such as one edited
 * since compiling into a step matching two definitions, runs as a node failing with why.</p>
 *
 * <p>A launcher runs its plan each time {@link #run()} is called; an {@link ObjectContainer} accepts glue only before
 * its first lifetime, so a launcher over one container runs once.</p>
 */
public final class Launcher {

    private static final System.Logger LOG = System.getLogger(Launcher.class.getName());

    /** The {@link Descriptor#id() id} of the run's node. */
    public static final String RUN_ID = "run";

    private final Engine engine;
    private final ObjectContainer objects;
    private final String scope;
    private final Container plan;
    private final List<Class<?>> glue;
    private final List<EventListener> listeners;
    private final List<Function<Lifetime, ? extends @Nullable EventListener>> observers;

    private Launcher(Builder builder) {
        this.engine = builder.engine;
        this.objects = builder.objects;
        this.scope = builder.scope;
        Set<Class<?>> glue = new LinkedHashSet<>(builder.glue);
        // a run hook reaching several compilations is the same instance in each: it runs once
        Map<Around, Integer> runArounds = new LinkedHashMap<>();
        Map<Function<Lifetime, EventListener>, Integer> runObservers = new LinkedHashMap<>();
        List<Node> features = new ArrayList<>();
        for (Node feature : builder.features) {
            Node selected = select(feature, builder.selection);
            if (selected != null) {
                features.add(selected);
            }
        }
        for (ExecutableSpecification specification : builder.specifications) {
            Assembled assembled = assemble(specification, builder.loader, builder.files);
            for (Node feature : assembled.features()) {
                Node selected = select(feature, builder.selection);
                if (selected != null) {
                    features.add(selected);
                }
            }
            glue.addAll(assembled.glue());
            for (AroundDefinition around : specification.arounds()) {
                if (around.scope().equals(RUN_ID) && reachesAny(around.featurePackage(), assembled.packages())
                        && runArounds.putIfAbsent(new Around(around.name(), Around.Kind.AROUND, around.phase(),
                        around.location(), around.middleware()),
                        around.order()) == null) {
                    glue.addAll(around.glue());
                }
            }
            for (ObserverDefinition observer : specification.observers()) {
                if (reachesAny(observer.featurePackage(), assembled.packages())
                        && runObservers.putIfAbsent(observer.observer(), observer.order()) == null) {
                    glue.addAll(observer.glue());
                }
            }
        }
        List<Around> arounds = new ArrayList<>(builder.arounds);
        runArounds.entrySet().stream()
                .sorted(Comparator.comparingInt(Map.Entry::getValue))
                .map(Map.Entry::getKey)
                .forEach(arounds::add);
        this.glue = List.copyOf(glue);
        this.plan = new Container(new Descriptor(RUN_ID, Descriptor.Kind.RUN, builder.name, null, null,
                Location.UNKNOWN, List.of()), builder.parallelism, OnChildFailure.CONTINUE, List.of(),
                arounds, List.of(), features);
        this.listeners = List.copyOf(builder.listeners);
        List<Function<Lifetime, ? extends @Nullable EventListener>> observers = new ArrayList<>(builder.observers);
        runObservers.entrySet().stream()
                .sorted(Comparator.comparingInt(Map.Entry::getValue))
                .map(Map.Entry::getKey)
                .forEach(observers::add);
        this.observers = List.copyOf(observers);
    }

    /** A launcher like {@code base}, running {@code plan}: what is kept of {@code base}'s. */
    private Launcher(Launcher base, Container plan) {
        this.engine = base.engine;
        this.objects = base.objects;
        this.scope = base.scope;
        this.glue = base.glue;
        this.listeners = base.listeners;
        this.observers = base.observers;
        this.plan = plan;
    }

    /**
     * A feature file of a specification, as {@link Builder#files} sees it before it is built.
     *
     * @param path its path, such as {@code features/checkout.feature}, which the ids of its nodes start with
     * @param uri  where it is, the {@code uri} of its nodes
     */
    public record FeatureFile(String path, URI uri) {

        /**
         * @throws NullPointerException if {@code path} or {@code uri} is {@code null}
         */
        public FeatureFile {
            Objects.requireNonNull(path, "path");
            Objects.requireNonNull(uri, "uri");
        }
    }

    /**
     * What a specification's features build.
     *
     * @param features the features, a file that cannot run as a node failing with why
     * @param glue     the glue classes their steps and arounds run on
     * @param packages the packages of the files, those {@link Builder#files} leaves out included
     */
    private record Assembled(List<Node> features, Set<Class<?>> glue, Set<String> packages) {}

    private static Assembled assemble(ExecutableSpecification specification,
                                      @Nullable ClassLoader given, Predicate<FeatureFile> files) {
        ClassLoader loader = given != null ? given : loaderOf(specification);
        Set<String> packages = new LinkedHashSet<>();
        List<FeatureReader.Source> sources = new ArrayList<>();
        for (FeatureReader.Source source : FeatureReader.read(specification.features(), loader,
                entryOf(specification))) {
            // a file left out still reaches its package's run arounds and observers, as when it is built
            packages.add(FeaturePaths.packageOf(source.path()));
            if (files.test(new FeatureFile(source.path(), source.uri()))) {
                sources.add(source);
            }
        }
        Set<String> languages = new LinkedHashSet<>();
        for (FeatureReader.Source source : sources) {
            if (source.text() != null) {
                languages.addAll(GherkinSyntaxParser.languages(source.text()));
            }
        }
        ClasspathDialects.Found dialects = ClasspathDialects.find(languages, loader);
        for (String problem : dialects.problems()) {
            LOG.log(System.Logger.Level.WARNING, "A dialect file cannot be read: " + problem);
        }
        GherkinParser parser = new GherkinParser(dialects.dialects());
        MetaTagValidator tagValidator = MetaTagValidator.of(
                specification.tags().stream().map(TagDefinition::type).toList());
        TreeBuilder builder = new TreeBuilder(specification.steps(), specification.parameterTypes(),
                specification.arounds(), specification.tags(), specification.configurers());
        List<Node> features = new ArrayList<>();
        Set<Class<?>> glue = new LinkedHashSet<>();
        for (FeatureReader.Source source : sources) {
            List<Feature> read;
            if (source.text() == null) {
                read = source.features();
            } else {
                try {
                    read = parser.read(source.text(), source.uri());
                } catch (GherkinException e) {
                    features.add(failing(source, "cannot be read: " + e.getMessage()));
                    continue;
                }
            }
            // a tag problem in a scenario fails that scenario; one on a feature or rule, the whole file
            Set<Integer> scenarioLines = scenarioLines(read);
            List<String> tagErrors = new ArrayList<>();
            Map<Integer, List<BuildProblem>> scenarioTagErrors = new HashMap<>();
            for (MetaTagViolation violation : tagValidator.validate(read)) {
                BuildProblem problem = BuildProblem.of(BuildProblem.Kind.FAILING, source.path(), violation);
                if (violation.kind() == MetaTagViolation.Kind.DEPRECATED) {
                    LOG.log(System.Logger.Level.WARNING, problem.toString());
                } else if (scenarioLines.contains(violation.line())) {
                    scenarioTagErrors.computeIfAbsent(violation.line(), line -> new ArrayList<>()).add(problem);
                } else {
                    tagErrors.add(problem.toString());
                }
            }
            if (!tagErrors.isEmpty()) {
                features.add(failing(source, "cannot run: " + String.join("; ", tagErrors)));
                continue;
            }
            TreeBuilder.Built built = builder.build(source.path(), source.uri(), read, source.text() != null,
                    scenarioTagErrors);
            if (!built.errors().isEmpty()) {
                features.add(failing(source, "cannot run: " + String.join("; ", built.errors())));
                continue;
            }
            features.addAll(built.features());
            glue.addAll(built.glue());
        }
        return new Assembled(features, glue, packages);
    }

    /** The lines of the scenarios of {@code features}: their keywords, their tags and their Examples' and tags. */
    private static Set<Integer> scenarioLines(List<Feature> features) {
        Set<Integer> lines = new HashSet<>();
        for (Feature feature : features) {
            List<Scenario> scenarios = new ArrayList<>(feature.scenarios());
            feature.rules().forEach(rule -> scenarios.addAll(rule.scenarios()));
            for (Scenario scenario : scenarios) {
                lines.add(scenario.line());
                scenario.tags().forEach(tag -> lines.add(tag.line()));
                for (Examples examples : scenario.examples()) {
                    lines.add(examples.line());
                    examples.tags().forEach(tag -> lines.add(tag.line()));
                }
            }
        }
        return lines;
    }

    /** The class path entry the specification's class was loaded from, if known. */
    private static @Nullable URI entryOf(ExecutableSpecification specification) {
        try {
            CodeSource source = specification.getClass().getProtectionDomain().getCodeSource();
            return source == null || source.getLocation() == null ? null : source.getLocation().toURI();
        } catch (URISyntaxException | SecurityException e) {
            return null;
        }
    }

    private static ClassLoader loaderOf(ExecutableSpecification specification) {
        ClassLoader loader = specification.getClass().getClassLoader();
        return loader != null ? loader : ClassLoader.getSystemClassLoader();
    }

    /** A feature file that cannot run: a node failing with why, named by the file. */
    private static Node failing(FeatureReader.Source source, String why) {
        String message = source.path() + " " + why;
        return new Leaf(new Descriptor(source.path(), Descriptor.Kind.FEATURE, source.path(), null, source.uri(),
                Location.UNKNOWN, List.of()), List.of(), List.of(), List.of(), lifetime -> {
                    throw new AssertionError(message);
                });
    }

    private static boolean reachesAny(@Nullable String featurePackage, Set<String> packages) {
        return featurePackage == null || packages.contains(featurePackage);
    }

    /**
     * @param engine  runs the tree
     * @param objects where the glue is registered and the run's lifetime is opened
     * @return a builder of a launcher running no specification yet
     */
    public static Builder builder(Engine engine, ObjectContainer objects) {
        return new Builder(engine, objects);
    }

    /**
     * @return the tree a run runs: the {@link Descriptor.Kind#RUN RUN} node, with the selected features: those built
     *         already, then those of the specifications, in their order
     */
    public Container plan() {
        return plan;
    }

    /**
     * @return the glue classes registered before the run's lifetime opens: those added to the builder, then those the
     *         specifications' selected and unselected features, run arounds and observers run on, without repeats;
     *         a file {@link Builder#files} leaves out adds none
     */
    public List<Class<?>> glue() {
        return glue;
    }

    /**
     * Narrows the plan without reading or building the features again: the nodes of this launcher's plan that
     * {@code selection} keeps, each with everything in it and the containers holding it, as {@link Builder#select}
     * keeps them. The run's node, its arounds, the glue, the listeners and the observers stay as they are, a run
     * around reaching the features left out included.
     *
     * <p>The two launchers share their {@link ObjectContainer}, which accepts glue only before its first lifetime:
     * run one of them.</p>
     *
     * @param selection the nodes to keep
     * @return a launcher running what {@code selection} keeps of this one's plan
     */
    public Launcher select(Predicate<Node> selection) {
        Objects.requireNonNull(selection, "selection");
        List<Node> features = new ArrayList<>();
        for (Node feature : plan.children()) {
            Node selected = select(feature, selection);
            if (selected != null) {
                features.add(selected);
            }
        }
        return new Launcher(this, new Container(plan.descriptor(), plan.parallelism(), plan.onChildFailure(),
                plan.policies(), plan.arounds(), plan.constraints(), features));
    }

    /**
     * Gives back what was handed to this launcher's {@link ObjectContainer} to close with the run, such as an
     * application context booted while assembling it, without running anything: for a launcher that will not
     * {@linkplain #run() run}, as when nothing is selected. Opens the run's lifetime and closes it; no glue is
     * registered, no observer made, no around or hook runs.
     *
     * @throws RuntimeException closing the lifetime failed
     */
    public void release() {
        objects.open(scope).close();
    }

    /**
     * Registers the glue, opens the run's lifetime, makes the observers from it, runs the plan, closes any
     * {@link AutoCloseable} observers, and closes the lifetime. An exception closing an observer or the lifetime fails
     * a run that would have passed or been skipped, and is otherwise added as suppressed to the run's failure.
     *
     * <p>The run's node continues past failing features and scenarios ({@link OnChildFailure#CONTINUE}), so its own
     * result says nothing of theirs. The run ends as its node does when that fails; else {@link Status#FAILED} when a
     * node whose outcome no node above it takes in failed, else {@link Status#PENDING} when one is pending, else as its
     * node does. Those nodes are the ones directly in a container that continues past its children, such as the
     * features and scenarios, each counted by its last run: a step failing before a retry of its scenario passes, or a
     * scenario stopping at a failing step, counts as its scenario does. The failure then names them in the plan's
     * order, the first twenty and how many more, with the first one's failure as its cause.</p>
     *
     * @return how the run ended
     * @throws IllegalArgumentException as {@link Engine#run} does, for a plan it cannot run
     */
    @SuppressWarnings("try") // lifetime.enter() binds the run lifetime on the current thread
    public Result run() {
        for (Class<?> glueClass : glue) {
            objects.addClass(glueClass);
        }
        Lifetime lifetime = objects.open(scope);
        Outcomes outcomes = new Outcomes(independent(plan));
        List<AutoCloseable> observerCloseables = new ArrayList<>();
        Result result;
        try (Lifetime.Scope ignored = lifetime.enter()) {
            List<EventListener> all = new ArrayList<>();
            all.add(outcomes);
            all.addAll(listeners);
            for (Function<Lifetime, ? extends @Nullable EventListener> observer : observers) {
                EventListener created = observer.apply(lifetime);
                if (created != null) {
                    all.add(created);
                    if (created instanceof AutoCloseable closeable) {
                        observerCloseables.add(closeable);
                    }
                }
            }
            result = engine.run(plan, lifetime, new Listeners(all));
        } catch (RuntimeException | Error e) {
            closeObservers(observerCloseables, suppressed -> suppress(e, suppressed));
            try {
                lifetime.close();
            } catch (VirtualMachineError closing) {
                throw closing;
            } catch (Throwable closing) {
                suppress(e, closing);
            }
            throw e;
        }
        Result outcome = result.status() == Status.FAILED ? result : outcomes.of(result);
        AtomicReference<@Nullable Throwable> closeFailureRef = new AtomicReference<>();
        closeObservers(observerCloseables,
                closing -> closeFailureRef.set(recordCloseFailure(closeFailureRef.get(), closing)));
        Throwable closeFailure = closeFailureRef.get();
        try {
            lifetime.close();
        } catch (VirtualMachineError closing) {
            throw closing;
        } catch (Throwable closing) {
            closeFailure = recordCloseFailure(closeFailure, closing);
        }
        if (closeFailure != null) {
            Throwable failure = outcome.failure();
            if (failure == null) {
                return new Result(Status.FAILED, closeFailure, outcome.duration());
            }
            suppress(failure, closeFailure);
        }
        return outcome;
    }

    private static void closeObservers(List<AutoCloseable> closeables, Consumer<Throwable> onFailure) {
        for (int i = closeables.size() - 1; i >= 0; i--) {
            try {
                closeables.get(i).close();
            } catch (VirtualMachineError e) {
                throw e;
            } catch (Throwable e) {
                if (e instanceof InterruptedException) {
                    Thread.currentThread().interrupt();
                }
                onFailure.accept(e);
            }
        }
    }

    private static Throwable recordCloseFailure(@Nullable Throwable existing, Throwable next) {
        if (existing == null) {
            return next;
        }
        suppress(existing, next);
        return existing;
    }

    @SuppressWarnings("ReferenceEquality") // addSuppressed refuses the very same throwable, not an equal one
    private static void suppress(Throwable into, Throwable suppressed) {
        if (into != suppressed) {
            into.addSuppressed(suppressed);
        }
    }

    /** The ids of the nodes whose outcome no node above takes in: those directly in a container that continues. */
    private static Set<String> independent(Container root) {
        Set<String> ids = new LinkedHashSet<>();
        collectIndependent(root, ids);
        return ids;
    }

    private static void collectIndependent(Node node, Set<String> ids) {
        if (node instanceof Container container) {
            for (Node child : container.children()) {
                if (container.onChildFailure() == OnChildFailure.CONTINUE) {
                    ids.add(child.descriptor().id());
                }
                collectIndependent(child, ids);
            }
        }
    }

    /** The last result of each independent node, by id, and the run's outcome from them. */
    private static final class Outcomes implements EventListener {

        /** How many of the failed or pending nodes the run's failure names; it counts the others. */
        private static final int NAMED = 20;

        private final Set<String> independent;
        private final Map<String, Completed> last = new HashMap<>();

        Outcomes(Set<String> independent) {
            this.independent = independent;
        }

        @Override
        public synchronized void on(Event event) {
            if (event instanceof Completed completed && independent.contains(completed.node().descriptor().id())) {
                last.put(completed.node().descriptor().id(), completed);
            }
        }

        /** The run's result: its node's, unless an independent node failed or is pending. */
        synchronized Result of(Result run) {
            for (Status status : List.of(Status.FAILED, Status.PENDING)) {
                // in the plan's order, not the order they ended in, which parallel runs vary
                List<Completed> ended = independent.stream()
                        .map(last::get)
                        .filter(completed -> completed != null && completed.result().status() == status)
                        .toList();
                if (!ended.isEmpty()) {
                    List<String> names = new ArrayList<>(ended.stream().limit(NAMED).map(Outcomes::name).toList());
                    if (ended.size() > NAMED) {
                        names.add("and " + (ended.size() - NAMED) + " more");
                    }
                    String message = ended.size() + (ended.size() == 1 ? " node " : " nodes ")
                            + (status == Status.FAILED ? "failed: " : ended.size() == 1 ? "is pending: " : "are pending: ")
                            + String.join(", ", names);
                    Throwable cause = ended.get(0).result().failure();
                    Throwable failure = status == Status.FAILED ? new NodesFailedError(message, cause)
                            : new PendingException(message, cause);
                    return new Result(status, failure, run.duration());
                }
            }
            return run;
        }

        private static String name(Completed completed) {
            Descriptor descriptor = completed.node().descriptor();
            return descriptor.name().isBlank() ? descriptor.id() : descriptor.name() + " (" + descriptor.id() + ")";
        }
    }

    /**
     * {@code node} with only what the selection keeps: all of it when it is selected, else the selected nodes in it
     * with the containers holding them; {@code null} when nothing in it is selected.
     */
    private static @Nullable Node select(Node node, Predicate<Node> selection) {
        if (selection.test(node)) {
            return node;
        }
        if (node instanceof Container container) {
            List<Node> kept = new ArrayList<>();
            for (Node child : container.children()) {
                Node selected = select(child, selection);
                if (selected != null) {
                    kept.add(selected);
                }
            }
            if (!kept.isEmpty()) {
                return new Container(container.descriptor(), container.parallelism(), container.onChildFailure(),
                        container.policies(), container.arounds(), container.constraints(), kept);
            }
        }
        return null;
    }

    /** Configures a {@link Launcher}. */
    public static final class Builder {

        private final Engine engine;
        private final ObjectContainer objects;
        private final List<ExecutableSpecification> specifications = new ArrayList<>();
        private final List<Node> features = new ArrayList<>();
        private @Nullable ClassLoader loader;
        private final List<Class<?>> glue = new ArrayList<>();
        private final List<Around> arounds = new ArrayList<>();
        private final List<EventListener> listeners = new ArrayList<>();
        private final List<Function<Lifetime, ? extends @Nullable EventListener>> observers = new ArrayList<>();
        private Predicate<Node> selection = node -> true;
        private Predicate<FeatureFile> files = file -> true;
        private String name = "PickleFlow";
        private String scope = "run";
        private int parallelism;

        private Builder(Engine engine, ObjectContainer objects) {
            this.engine = Objects.requireNonNull(engine, "engine");
            this.objects = Objects.requireNonNull(objects, "objects");
        }

        /**
         * @param specifications specifications to run, after those added before; unless {@link #discover} gives a
         *                       class loader, their class path features and dialects are read through the loader of
         *                       their class
         * @return this builder
         */
        public Builder specifications(Iterable<? extends ExecutableSpecification> specifications) {
            for (ExecutableSpecification specification : specifications) {
                this.specifications.add(Objects.requireNonNull(specification, "specification"));
            }
            return this;
        }

        /**
         * @param features trees built already, such as by a tool or a test, to run before the specifications'
         *                 features, after those added before; their glue is added with {@link #glue}
         * @return this builder
         */
        public Builder features(Iterable<? extends Node> features) {
            for (Node feature : features) {
                this.features.add(Objects.requireNonNull(feature, "feature"));
            }
            return this;
        }

        /**
         * Adds the specifications {@link ServiceLoader} finds with {@code classLoader}, as the indexer lists them,
         * whose class path features and dialects are then read through {@code classLoader}.
         *
         * @param classLoader where to look
         * @return this builder
         */
        public Builder discover(ClassLoader classLoader) {
            this.loader = Objects.requireNonNull(classLoader, "classLoader");
            return specifications(ServiceLoader.load(ExecutableSpecification.class, classLoader));
        }

        /**
         * Keeps the nodes {@code selection} matches, each with everything in it and the containers holding it, such
         * as one scenario with its steps, rule and feature; a feature holding no match is left out. Everything is
         * selected by default.
         *
         * @param selection the nodes to keep
         * @return this builder
         */
        public Builder select(Predicate<Node> selection) {
            this.selection = Objects.requireNonNull(selection, "selection");
            return this;
        }

        /**
         * Builds only the specifications' feature files {@code files} accepts, such as those a run of a few scenarios
         * selects; the others are left out of the plan without being parsed or bound, so their glue is not registered
         * and a problem in them goes unreported. They still count for the run arounds and observers reaching their
         * package. Every file is built by default. Features added with {@link #features} are not files: this keeps
         * them all.
         *
         * @param files the files to build
         * @return this builder
         */
        public Builder files(Predicate<FeatureFile> files) {
            this.files = Objects.requireNonNull(files, "files");
            return this;
        }

        /**
         * @param glueClasses glue classes to register besides the specifications', such as run-wide hooks' and
         *                    observers'
         * @return this builder
         */
        public Builder glue(Class<?>... glueClasses) {
            for (Class<?> glueClass : glueClasses) {
                this.glue.add(Objects.requireNonNull(glueClass, "glueClass"));
            }
            return this;
        }

        /**
         * @param around middleware wrapping the run's children from inside the run's lifetime, after those added
         *               before (so inside them), and outside the specifications' run arounds
         * @return this builder
         */
        public Builder around(Around around) {
            this.arounds.add(Objects.requireNonNull(around, "around"));
            return this;
        }

        /**
         * @param listener receives the run's events, after the listeners added before
         * @return this builder
         */
        public Builder listener(EventListener listener) {
            this.listeners.add(Objects.requireNonNull(listener, "listener"));
            return this;
        }

        /**
         * @param observer makes a listener from the run's lifetime once it opens, such as glue observing the run, or
         *                 returns {@code null} to opt out for this run; its listener receives the events after the
         *                 plain {@link #listener listeners}, and before the specifications' observers'. Any returned
         *                 listener implementing {@link AutoCloseable} is closed in reverse order before the lifetime
         *                 closes
         * @return this builder
         */
        public Builder observer(Function<Lifetime, ? extends @Nullable EventListener> observer) {
            this.observers.add(Objects.requireNonNull(observer, "observer"));
            return this;
        }

        /**
         * @param parallelism how many features run at once: {@code 1} one after another, {@code 0} as many as the
         *                    engine decides (the default), or at most that many
         * @return this builder
         * @throws IllegalArgumentException if {@code parallelism} is negative
         */
        public Builder parallelism(int parallelism) {
            if (parallelism < 0) {
                throw new IllegalArgumentException("parallelism cannot be negative: " + parallelism);
            }
            this.parallelism = parallelism;
            return this;
        }

        /**
         * @param name the run node's name; {@code PickleFlow} by default
         * @return this builder
         */
        public Builder name(String name) {
            this.name = Objects.requireNonNull(name, "name");
            return this;
        }

        /**
         * @param scope the scope of the run's lifetime, as the {@link ObjectContainer} knows it; {@code run} by default
         * @return this builder
         * @throws IllegalArgumentException if {@code scope} is blank
         */
        public Builder scope(String scope) {
            if (Objects.requireNonNull(scope, "scope").isBlank()) {
                throw new IllegalArgumentException("the run's scope needs a name");
            }
            this.scope = scope;
            return this;
        }

        /**
         * @return the launcher, its plan assembled now
         */
        public Launcher build() {
            return new Launcher(this);
        }
    }

    /** Hands each event to every listener, one failing listener keeping none of the others from it. */
    private record Listeners(List<EventListener> all) implements EventListener {

        private static final System.Logger LOG = System.getLogger(Launcher.class.getName());

        @Override
        public void on(Event event) {
            for (EventListener listener : all) {
                try {
                    listener.on(event);
                } catch (VirtualMachineError e) {
                    throw e;
                } catch (Throwable e) {
                    LOG.log(System.Logger.Level.WARNING, "An event listener failed on " + event, e);
                }
            }
        }
    }
}
