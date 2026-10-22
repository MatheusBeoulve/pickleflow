package io.pickleflow.processor.api;

import io.pickleflow.gherkin.api.query.QueryExpression;
import io.pickleflow.gherkin.model.step.ParameterType;
import io.pickleflow.gherkin.model.step.StepType;
import io.pickleflow.injection.api.ObjectFactory;
import io.pickleflow.platform.api.Context;
import io.pickleflow.platform.api.Event;
import io.pickleflow.platform.api.EventSource;
import io.pickleflow.platform.api.Invocation;
import org.jspecify.annotations.Nullable;

import java.lang.annotation.Annotation;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.BiConsumer;
import java.util.function.Function;

/**
 * Immutable collection of zero-reflection glue bindings (glue classes, parameter types, {@code @Group} tags, steps,
 * scoped middlewares, and event listeners) assembled by runtime orchestrators in {@code pickleflow-platform}.
 */
public final class GlueDefinition {

    /**
     * Zero-reflection callback invoking a compiled step method against {@link Context} and {@link StepCall}.
     */
    @FunctionalInterface
    public interface StepInvoker {
        /**
         * Executes the bound step method.
         *
         * @param context active execution context
         * @param call    step arguments and target metadata
         * @throws Throwable on assertion failure or unexpected error
         */
        void invoke(Context context, StepCall call) throws Throwable;
    }

    /**
     * Zero-reflection callback executing a scoped {@code @Middleware} method around {@code next}.
     */
    @FunctionalInterface
    public interface ScopedMiddleware {
        /**
         * Executes behavior around {@code next}.
         *
         * @param context active execution context
         * @param target  active scope metadata
         * @param next    downstream invocation
         * @throws Throwable on failure from this middleware or {@code next}
         */
        void execute(Context context, ScopeTarget target, Invocation next) throws Throwable;
    }

    /**
     * Metadata describing a {@link io.pickleflow.gherkin.model.tag.Meta @Meta} {@link Group @Group} bucketing tag.
     *
     * @param annotationType meta-annotation class
     * @param tagName        canonical tag name (without {@code @})
     * @param aliases        alternative tag names matching this group (without {@code @})
     * @param groupName      explicit bucket suite display name, or empty to derive from tag name/value
     * @param strategy       concurrency strategy for each bucket suite
     * @param concurrency    worker pool concurrency limit when {@code strategy} is {@link Group.Strategy#POOL}
     */
    public record GroupTagBinding(
            Class<? extends Annotation> annotationType,
            String tagName,
            List<String> aliases,
            String groupName,
            Group.Strategy strategy,
            int concurrency
    ) {
        public GroupTagBinding {
            Objects.requireNonNull(annotationType, "annotationType");
            Objects.requireNonNull(tagName, "tagName");
            aliases = immutableCopy(Objects.requireNonNull(aliases, "aliases"));
            Objects.requireNonNull(groupName, "groupName");
            Objects.requireNonNull(strategy, "strategy");
        }

        public GroupTagBinding(
                Class<? extends Annotation> annotationType,
                String tagName,
                String groupName,
                Group.Strategy strategy,
                int concurrency) {
            this(annotationType, tagName, List.of(), groupName, strategy, concurrency);
        }
    }

    /**
     * Compiled step binding pairing {@link StepType} schema metadata, a {@link QueryExpression} filter, and a typed
     * {@link StepInvoker}.
     *
     * @param stepType plain-data step schema used by {@code StepMatcher}
     * @param where    Gherkin query filter (use {@link QueryExpression#all()} when unconditional)
     * @param invoker  zero-reflection step invoker
     */
    public record StepBinding(
            StepType stepType,
            QueryExpression where,
            StepInvoker invoker
    ) {
        public StepBinding {
            Objects.requireNonNull(stepType, "stepType");
            Objects.requireNonNull(where, "where");
            Objects.requireNonNull(invoker, "invoker");
        }
    }

    /**
     * Compiled middleware binding for a specific {@link Middleware.Scope}.
     *
     * @param scope        execution scope
     * @param order        sorting order (lower executes outermost)
     * @param where        Gherkin query filter (use {@link QueryExpression#all()} when unconditional)
     * @param groupTagType optional {@link Group} tag annotation required for {@code GROUP}/{@code WORKER} scopes
     * @param middleware   zero-reflection scoped middleware callback
     */
    public record MiddlewareBinding(
            Middleware.Scope scope,
            int order,
            QueryExpression where,
            @Nullable Class<? extends Annotation> groupTagType,
            ScopedMiddleware middleware
    ) {
        public MiddlewareBinding {
            Objects.requireNonNull(scope, "scope");
            Objects.requireNonNull(where, "where");
            Objects.requireNonNull(middleware, "middleware");
        }
    }

    /**
     * Compiled {@code @OnEvent} subscriber binding.
     *
     * @param eventType subscribed event class
     * @param order     subscription priority
     * @param ownerType optional owning glue class to register when absent in {@link ObjectFactory}, or {@code null}
     * @param listener  event callback receiving event and root {@link ObjectFactory}
     * @param <E>       event subtype
     */
    public record EventBinding<E extends Event>(
            Class<E> eventType,
            int order,
            @Nullable Class<?> ownerType,
            BiConsumer<E, ObjectFactory> listener
    ) {
        public EventBinding {
            Objects.requireNonNull(eventType, "eventType");
            Objects.requireNonNull(listener, "listener");
        }

        /**
         * Creates an event binding without an owning glue class.
         *
         * @param eventType subscribed event class
         * @param order     subscription priority
         * @param listener  event callback receiving event and root {@link ObjectFactory}
         */
        public EventBinding(
                Class<E> eventType,
                int order,
                BiConsumer<E, ObjectFactory> listener) {
            this(eventType, order, null, listener);
        }

        /**
         * Registers the optional {@link #ownerType()} when absent and subscribes this listener onto {@code events}.
         *
         * @param events  target event source
         * @param objects active root object factory
         */
        public void register(EventSource events, ObjectFactory objects) {
            Objects.requireNonNull(events, "events");
            Objects.requireNonNull(objects, "objects");
            if (ownerType != null && objects.get(ownerType).isEmpty()) {
                objects.register(ownerType);
            }
            events.subscribe(eventType, order, event -> listener.accept(event, objects));
        }
    }

    private static final GlueDefinition EMPTY = new GlueDefinition(
            List.of(), Map.of(), List.of(), List.of(), List.of(), List.of(), List.of());

    private final List<Class<?>> glueClasses;
    private final Map<Class<?>, Function<ObjectFactory, ?>> glueFactories;
    private final List<ParameterType> parameterTypes;
    private final List<GroupTagBinding> groupTags;
    private final List<StepBinding> steps;
    private final List<MiddlewareBinding> middlewares;
    private final List<EventBinding<?>> eventListeners;

    private GlueDefinition(
            List<Class<?>> glueClasses,
            Map<Class<?>, Function<ObjectFactory, ?>> glueFactories,
            List<ParameterType> parameterTypes,
            List<GroupTagBinding> groupTags,
            List<StepBinding> steps,
            List<MiddlewareBinding> middlewares,
            List<EventBinding<?>> eventListeners) {
        this.glueClasses = immutableCopy(glueClasses);
        this.glueFactories = glueFactories.isEmpty() ? Map.of() : Map.copyOf(glueFactories);
        this.parameterTypes = immutableCopy(parameterTypes);
        this.groupTags = immutableCopy(groupTags);
        this.steps = immutableCopy(steps);
        this.middlewares = immutableCopy(middlewares);
        this.eventListeners = immutableCopy(eventListeners);
    }

    /**
     * @return empty {@link GlueDefinition}
     */
    public static GlueDefinition empty() {
        return EMPTY;
    }

    /**
     * @return new fluent {@link Builder}
     */
    public static Builder builder() {
        return new Builder();
    }

    /**
     * Merges multiple {@link GlueDefinition}s in declaration order, deduplicating glue classes.
     *
     * @param definitions definitions to combine
     * @return merged immutable definition
     */
    public static GlueDefinition merge(List<GlueDefinition> definitions) {
        Objects.requireNonNull(definitions, "definitions");
        if (definitions.isEmpty()) {
            return EMPTY;
        }
        if (definitions.size() == 1) {
            return Objects.requireNonNull(definitions.get(0), "definition");
        }
        Set<Class<?>> glueClasses = new LinkedHashSet<>();
        Map<Class<?>, Function<ObjectFactory, ?>> glueFactories = new LinkedHashMap<>();
        List<ParameterType> parameterTypes = new ArrayList<>();
        List<GroupTagBinding> groupTags = new ArrayList<>();
        List<StepBinding> steps = new ArrayList<>();
        List<MiddlewareBinding> middlewares = new ArrayList<>();
        List<EventBinding<?>> eventListeners = new ArrayList<>();
        for (GlueDefinition def : definitions) {
            Objects.requireNonNull(def, "definition");
            glueClasses.addAll(def.glueClasses());
            def.glueFactories().forEach(glueFactories::putIfAbsent);
            parameterTypes.addAll(def.parameterTypes());
            groupTags.addAll(def.groupTags());
            steps.addAll(def.steps());
            middlewares.addAll(def.middlewares());
            eventListeners.addAll(def.eventListeners());
        }
        return new GlueDefinition(
                new ArrayList<>(glueClasses),
                glueFactories,
                parameterTypes,
                groupTags,
                steps,
                middlewares,
                eventListeners);
    }

    /** @return registered glue classes instantiated by {@link ObjectFactory} */
    public List<Class<?>> glueClasses() {
        return glueClasses;
    }

    /** @return zero-reflection glue factories keyed by glue class */
    public Map<Class<?>, Function<ObjectFactory, ?>> glueFactories() {
        return glueFactories;
    }

    /** @return custom parameter type schemas */
    public List<ParameterType> parameterTypes() {
        return parameterTypes;
    }

    /** @return registered {@code @Meta @Group} bucketing descriptors */
    public List<GroupTagBinding> groupTags() {
        return groupTags;
    }

    /** @return compiled step bindings */
    public List<StepBinding> steps() {
        return steps;
    }

    /** @return compiled middleware bindings */
    public List<MiddlewareBinding> middlewares() {
        return middlewares;
    }

    /** @return compiled event listener bindings */
    public List<EventBinding<?>> eventListeners() {
        return eventListeners;
    }

    /**
     * Resolves an instance of {@code type} from {@code objects}, registering {@code type} in the current scope
     * on demand if no instance or component is already available in {@code objects} or an enclosing scope.
     *
     * @param objects active object factory scope
     * @param type    glue class to resolve
     * @param <T>     glue type
     * @return resolved glue instance
     */
    public static <T> T resolve(ObjectFactory objects, Class<T> type) {
        Objects.requireNonNull(objects, "objects");
        Objects.requireNonNull(type, "type");
        return objects.get(type).orElseGet(() -> {
            objects.register(type);
            return objects.get(type).orElseThrow(() -> new IllegalStateException(
                    "Failed to resolve glue class " + type.getName() + " from ObjectFactory"));
        });
    }

    /**
     * Resolves an instance of {@code type} from {@code objects}, trying existing bindings and {@link ObjectFactory#register}
     * first before falling back to {@code fallbackFactory} and registering the created instance.
     *
     * @param objects         active object factory scope
     * @param type            glue class to resolve
     * @param fallbackFactory zero-reflection factory invoked when {@code objects} has no binding
     * @param <T>             glue type
     * @return resolved glue instance
     */
    public static <T> T resolve(
            ObjectFactory objects,
            Class<T> type,
            Function<ObjectFactory, T> fallbackFactory) {
        Objects.requireNonNull(objects, "objects");
        Objects.requireNonNull(type, "type");
        Objects.requireNonNull(fallbackFactory, "fallbackFactory");
        Optional<T> existing = objects.get(type);
        if (existing.isPresent()) {
            return existing.get();
        }
        objects.register(type);
        Optional<T> registered = objects.get(type);
        if (registered.isPresent()) {
            return registered.get();
        }
        T created = Objects.requireNonNull(fallbackFactory.apply(objects), "fallbackFactory returned null");
        objects.register(type, created);
        return created;
    }

    /**
     * Subscribes all declared {@link #eventListeners()} onto {@code events}.
     *
     * @param events  event source
     * @param objects root object factory passed into event callbacks
     */
    public void registerEvents(EventSource events, ObjectFactory objects) {
        Objects.requireNonNull(events, "events");
        Objects.requireNonNull(objects, "objects");
        for (EventBinding<?> binding : eventListeners) {
            binding.register(events, objects);
        }
    }

    private static <T> List<T> immutableCopy(List<T> items) {
        return items.isEmpty() ? List.of() : List.copyOf(items);
    }

    /**
     * Fluent builder for {@link GlueDefinition}.
     */
    public static final class Builder {

        private final Set<Class<?>> glueClasses = new LinkedHashSet<>();
        private final Map<Class<?>, Function<ObjectFactory, ?>> glueFactories = new LinkedHashMap<>();
        private final List<ParameterType> parameterTypes = new ArrayList<>();
        private final List<GroupTagBinding> groupTags = new ArrayList<>();
        private final List<StepBinding> steps = new ArrayList<>();
        private final List<MiddlewareBinding> middlewares = new ArrayList<>();
        private final List<EventBinding<?>> eventListeners = new ArrayList<>();

        private Builder() {}

        /**
         * Registers one or more glue classes for scoped {@link ObjectFactory} registration.
         *
         * @param types glue classes
         * @return this builder
         */
        public Builder glue(Class<?>... types) {
            Objects.requireNonNull(types, "types");
            for (Class<?> type : types) {
                glueClasses.add(Objects.requireNonNull(type, "type"));
            }
            return this;
        }

        /**
         * Registers a glue class alongside a zero-reflection factory used by standalone containers.
         *
         * @param type    glue class
         * @param factory factory instantiating {@code type} from the active {@link ObjectFactory}
         * @param <T>     glue type
         * @return this builder
         */
        public <T> Builder glue(Class<T> type, Function<ObjectFactory, T> factory) {
            Objects.requireNonNull(type, "type");
            Objects.requireNonNull(factory, "factory");
            glueClasses.add(type);
            glueFactories.put(type, factory);
            return this;
        }

        /**
         * Registers a custom {@link ParameterType} schema for runtime {@code StepMatcher} compilation.
         *
         * @param parameterType parameter type schema
         * @return this builder
         */
        public Builder parameterType(ParameterType parameterType) {
            parameterTypes.add(Objects.requireNonNull(parameterType, "parameterType"));
            return this;
        }

        /**
         * Registers a {@code @Meta @Group} bucketing tag descriptor.
         *
         * @param annotationType meta-annotation type
         * @param tagName        canonical tag name (without {@code @})
         * @param groupName      explicit group display name, or empty string
         * @param strategy       concurrency strategy
         * @param concurrency    pool concurrency limit when {@code strategy} is {@link Group.Strategy#POOL}
         * @return this builder
         */
        public Builder groupTag(
                Class<? extends Annotation> annotationType,
                String tagName,
                String groupName,
                Group.Strategy strategy,
                int concurrency) {
            return groupTag(annotationType, tagName, List.of(), groupName, strategy, concurrency);
        }

        /**
         * Registers a {@code @Meta @Group} bucketing tag descriptor including aliases.
         *
         * @param annotationType meta-annotation type
         * @param tagName        canonical tag name (without {@code @})
         * @param aliases        alternative tag names (without {@code @})
         * @param groupName      explicit group display name, or empty string
         * @param strategy       concurrency strategy
         * @param concurrency    pool concurrency limit when {@code strategy} is {@link Group.Strategy#POOL}
         * @return this builder
         */
        public Builder groupTag(
                Class<? extends Annotation> annotationType,
                String tagName,
                List<String> aliases,
                String groupName,
                Group.Strategy strategy,
                int concurrency) {
            groupTags.add(new GroupTagBinding(annotationType, tagName, aliases, groupName, strategy, concurrency));
            return this;
        }

        /**
         * Registers an unconditional compiled step binding.
         *
         * @param stepType step schema
         * @param invoker  zero-reflection step invoker
         * @return this builder
         */
        public Builder step(StepType stepType, StepInvoker invoker) {
            steps.add(new StepBinding(stepType, QueryExpression.all(), invoker));
            return this;
        }

        /**
         * Registers a compiled step binding restricted by {@code where}.
         *
         * @param stepType step schema
         * @param where    Gherkin query filter
         * @param invoker  zero-reflection step invoker
         * @return this builder
         */
        public Builder step(StepType stepType, QueryExpression where, StepInvoker invoker) {
            steps.add(new StepBinding(stepType, where, invoker));
            return this;
        }

        /**
         * Registers an unconditional compiled middleware binding.
         *
         * @param scope      execution scope
         * @param order      sorting order (lower runs outermost)
         * @param middleware zero-reflection middleware callback
         * @return this builder
         */
        public Builder middleware(
                Middleware.Scope scope,
                int order,
                ScopedMiddleware middleware) {
            middlewares.add(new MiddlewareBinding(scope, order, QueryExpression.all(), null, middleware));
            return this;
        }

        /**
         * Registers a compiled middleware binding restricted by {@code where}.
         *
         * @param scope      execution scope
         * @param order      sorting order (lower runs outermost)
         * @param where      Gherkin query filter
         * @param middleware zero-reflection middleware callback
         * @return this builder
         */
        public Builder middleware(
                Middleware.Scope scope,
                int order,
                QueryExpression where,
                ScopedMiddleware middleware) {
            middlewares.add(new MiddlewareBinding(scope, order, where, null, middleware));
            return this;
        }

        /**
         * Registers a {@code GROUP} or {@code WORKER} middleware binding scoped by {@code groupTagType}.
         *
         * @param scope        execution scope
         * @param order        sorting order (lower runs outermost)
         * @param groupTagType {@link Group} tag annotation defining the bucket/worker pool
         * @param middleware   zero-reflection middleware callback
         * @return this builder
         */
        public Builder groupMiddleware(
                Middleware.Scope scope,
                int order,
                Class<? extends Annotation> groupTagType,
                ScopedMiddleware middleware) {
            Objects.requireNonNull(groupTagType, "groupTagType");
            middlewares.add(new MiddlewareBinding(scope, order, QueryExpression.all(), groupTagType, middleware));
            return this;
        }

        /**
         * Registers a compiled middleware binding with both {@code where} filter and {@code groupTagType}.
         *
         * @param scope        execution scope
         * @param order        sorting order (lower runs outermost)
         * @param where        Gherkin query filter
         * @param groupTagType optional {@link Group} tag annotation restricting {@code GROUP}/{@code WORKER} scopes
         * @param middleware   zero-reflection middleware callback
         * @return this builder
         */
        public Builder middleware(
                Middleware.Scope scope,
                int order,
                QueryExpression where,
                @Nullable Class<? extends Annotation> groupTagType,
                ScopedMiddleware middleware) {
            middlewares.add(new MiddlewareBinding(scope, order, where, groupTagType, middleware));
            return this;
        }

        /**
         * Registers a compiled {@code @OnEvent} subscriber binding.
         *
         * @param eventType event class
         * @param order     priority order
         * @param listener  subscriber callback
         * @param <E>       event subtype
         * @return this builder
         */
        public <E extends Event> Builder onEvent(
                Class<E> eventType,
                int order,
                BiConsumer<E, ObjectFactory> listener) {
            eventListeners.add(new EventBinding<>(eventType, order, null, listener));
            return this;
        }

        /**
         * Registers a compiled {@code @OnEvent} subscriber binding owned by {@code ownerType}.
         *
         * @param eventType event class
         * @param order     priority order
         * @param ownerType owning glue class registered on demand when subscribing, or {@code null}
         * @param listener  subscriber callback
         * @param <E>       event subtype
         * @return this builder
         */
        public <E extends Event> Builder onEvent(
                Class<E> eventType,
                int order,
                @Nullable Class<?> ownerType,
                BiConsumer<E, ObjectFactory> listener) {
            eventListeners.add(new EventBinding<>(eventType, order, ownerType, listener));
            return this;
        }

        /**
         * @return immutable {@link GlueDefinition}
         */
        public GlueDefinition build() {
            return new GlueDefinition(
                    new ArrayList<>(glueClasses),
                    glueFactories,
                    parameterTypes,
                    groupTags,
                    steps,
                    middlewares,
                    eventListeners);
        }
    }
}
