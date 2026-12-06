package io.pickleflow.runtime;

import io.pickleflow.gherkin.model.Location;
import io.pickleflow.injection.api.Lifetime;
import io.pickleflow.injection.api.ObjectContainer;
import io.pickleflow.platform.api.Container;
import io.pickleflow.platform.api.Descriptor;
import io.pickleflow.platform.api.Engine;
import io.pickleflow.platform.api.Event;
import io.pickleflow.platform.api.EventListener;
import io.pickleflow.platform.api.ExecutableSpecification;
import io.pickleflow.platform.api.Middleware;
import io.pickleflow.platform.api.Node;
import io.pickleflow.platform.api.OnChildFailure;
import io.pickleflow.platform.api.Result;
import io.pickleflow.platform.api.RunHooks;
import io.pickleflow.platform.api.Status;
import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.ServiceLoader;
import java.util.Set;
import java.util.function.Function;
import java.util.function.Predicate;

/**
 * Assembles and runs a run: puts the selected features of the {@link ExecutableSpecification}s under a
 * {@link Descriptor.Kind#RUN RUN} node wrapped in the arounds of the {@link RunHooks}, registers their glue, opens the
 * run's lifetime, makes the hooks' observers from it, runs the tree with an {@link Engine}, and closes the lifetime
 * after the run's last event.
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
 * <p>A launcher runs its plan each time {@link #run()} is called; an {@link ObjectContainer} accepts glue only before
 * its first lifetime, so a launcher over one container runs once.</p>
 */
public final class Launcher {

    /** The {@link Descriptor#id() id} of the run's node. */
    public static final String RUN_ID = "run";

    private final Engine engine;
    private final ObjectContainer objects;
    private final String scope;
    private final Container plan;
    private final List<Class<?>> glue;
    private final List<EventListener> listeners;
    private final List<Function<Lifetime, EventListener>> observers;

    private Launcher(Builder builder) {
        this.engine = builder.engine;
        this.objects = builder.objects;
        this.scope = builder.scope;
        Set<Class<?>> glue = new LinkedHashSet<>(builder.glue);
        // a hook reaching several compilations is the same instance in each: it runs once
        Set<Middleware> hookArounds = new LinkedHashSet<>();
        Set<Function<Lifetime, EventListener>> hookObservers = new LinkedHashSet<>();
        for (RunHooks hooks : builder.hooks) {
            glue.addAll(hooks.glue());
            hookArounds.addAll(hooks.arounds());
            hookObservers.addAll(hooks.observers());
        }
        List<Middleware> arounds = new ArrayList<>(builder.arounds);
        arounds.addAll(hookArounds);
        List<Node> features = new ArrayList<>();
        for (ExecutableSpecification specification : builder.specifications) {
            glue.addAll(specification.glue());
            for (Container feature : specification.features()) {
                Node selected = select(feature, builder.selection);
                if (selected != null) {
                    features.add(selected);
                }
            }
        }
        this.glue = List.copyOf(glue);
        this.plan = new Container(new Descriptor(RUN_ID, Descriptor.Kind.RUN, builder.name, null, null,
                Location.UNKNOWN, List.of()), builder.parallelism, OnChildFailure.CONTINUE, List.of(),
                arounds, List.of(), features);
        this.listeners = List.copyOf(builder.listeners);
        List<Function<Lifetime, EventListener>> observers = new ArrayList<>(builder.observers);
        observers.addAll(hookObservers);
        this.observers = List.copyOf(observers);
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
     * @return the tree a run runs: the {@link Descriptor.Kind#RUN RUN} node, with the selected features in the order
     *         of their specifications
     */
    public Container plan() {
        return plan;
    }

    /**
     * @return the glue classes registered before the run's lifetime opens: those added to the builder, then each run
     *         hooks', then each specification's, without repeats
     */
    public List<Class<?>> glue() {
        return glue;
    }

    /**
     * Registers the glue, opens the run's lifetime, makes the observers from it, runs the plan, and closes the
     * lifetime. An exception closing it fails a run that would have passed or been skipped, and is otherwise added as
     * suppressed to the run's failure.
     *
     * @return how the run ended
     * @throws IllegalArgumentException as {@link Engine#run} does, for a plan it cannot run
     */
    public Result run() {
        for (Class<?> glueClass : glue) {
            objects.addClass(glueClass);
        }
        Lifetime lifetime = objects.open(scope);
        Result result;
        try {
            List<EventListener> all = new ArrayList<>(listeners);
            for (Function<Lifetime, EventListener> observer : observers) {
                all.add(Objects.requireNonNull(observer.apply(lifetime), "an observer factory returned null"));
            }
            result = engine.run(plan, lifetime, new Listeners(all));
        } catch (RuntimeException | Error e) {
            try {
                lifetime.close();
            } catch (RuntimeException closing) {
                e.addSuppressed(closing);
            }
            throw e;
        }
        try {
            lifetime.close();
        } catch (RuntimeException closing) {
            Throwable failure = result.failure();
            if (failure == null) {
                return new Result(Status.FAILED, closing, result.duration());
            }
            failure.addSuppressed(closing);
        }
        return result;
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
        private final List<RunHooks> hooks = new ArrayList<>();
        private final List<Class<?>> glue = new ArrayList<>();
        private final List<Middleware> arounds = new ArrayList<>();
        private final List<EventListener> listeners = new ArrayList<>();
        private final List<Function<Lifetime, EventListener>> observers = new ArrayList<>();
        private Predicate<Node> selection = node -> true;
        private String name = "PickleFlow";
        private String scope = "run";
        private int parallelism;

        private Builder(Engine engine, ObjectContainer objects) {
            this.engine = Objects.requireNonNull(engine, "engine");
            this.objects = Objects.requireNonNull(objects, "objects");
        }

        /**
         * @param specifications specifications to run, after those added before
         * @return this builder
         */
        public Builder specifications(Iterable<? extends ExecutableSpecification> specifications) {
            for (ExecutableSpecification specification : specifications) {
                this.specifications.add(Objects.requireNonNull(specification, "specification"));
            }
            return this;
        }

        /**
         * @param hooks run-wide hooks, after those added before: their arounds wrap inside the {@link #around arounds}
         *              of the builder, and their observers' listeners receive events after its
         *              {@link #observer observers'}; a hook instance listed more than once is used once
         * @return this builder
         */
        public Builder hooks(Iterable<? extends RunHooks> hooks) {
            for (RunHooks hook : hooks) {
                this.hooks.add(Objects.requireNonNull(hook, "hooks"));
            }
            return this;
        }

        /**
         * Adds the specifications and run hooks {@link ServiceLoader} finds with {@code classLoader}, as the processor
         * lists them.
         *
         * @param classLoader where to look
         * @return this builder
         */
        public Builder discover(ClassLoader classLoader) {
            Objects.requireNonNull(classLoader, "classLoader");
            hooks(ServiceLoader.load(RunHooks.class, classLoader));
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
         *               before (so inside them)
         * @return this builder
         */
        public Builder around(Middleware around) {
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
         * @param observer makes a listener from the run's lifetime once it opens, such as glue observing the run; its
         *                 listener receives the events after the plain {@link #listener listeners}
         * @return this builder
         */
        public Builder observer(Function<Lifetime, EventListener> observer) {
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
