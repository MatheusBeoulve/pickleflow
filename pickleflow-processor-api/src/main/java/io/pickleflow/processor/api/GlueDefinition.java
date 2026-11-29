package io.pickleflow.processor.api;

import io.pickleflow.gherkin.model.query.QueryExpression;
import io.pickleflow.gherkin.model.step.ParameterType;
import io.pickleflow.gherkin.model.step.StepType;
import io.pickleflow.platform.api.Context;
import org.jspecify.annotations.Nullable;

import java.lang.annotation.Annotation;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * Immutable data a {@link GlueProvider} gives the runtime to build the specification tree: parameter types,
 * {@code @Meta @Group} tags, and steps. What the glue wires itself ({@code @Around}, {@code @OnEvent}, glue scopes) is
 * not data: see {@link GlueProvider#wire} and {@link GlueProvider#subscribe}.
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
     * @param where    Gherkin query filter, or {@code null} when unconditional
     * @param invoker  zero-reflection step invoker
     */
    public record StepBinding(
            StepType stepType,
            @Nullable QueryExpression where,
            StepInvoker invoker
    ) {
        public StepBinding {
            Objects.requireNonNull(stepType, "stepType");
            Objects.requireNonNull(invoker, "invoker");
        }
    }

    private final List<ParameterType> parameterTypes;
    private final List<GroupTagBinding> groupTags;
    private final List<StepBinding> steps;

    private GlueDefinition(List<ParameterType> parameterTypes, List<GroupTagBinding> groupTags, List<StepBinding> steps) {
        this.parameterTypes = immutableCopy(parameterTypes);
        this.groupTags = immutableCopy(groupTags);
        this.steps = immutableCopy(steps);
    }

    /**
     * @return new fluent {@link Builder}
     */
    public static Builder builder() {
        return new Builder();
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

    private static <T> List<T> immutableCopy(List<T> items) {
        return items.isEmpty() ? List.of() : List.copyOf(items);
    }

    /**
     * Fluent builder for {@link GlueDefinition}.
     */
    public static final class Builder {

        private final List<ParameterType> parameterTypes = new ArrayList<>();
        private final List<GroupTagBinding> groupTags = new ArrayList<>();
        private final List<StepBinding> steps = new ArrayList<>();

        private Builder() {}

        /**
         * Appends every binding of {@code definition} in its declaration order.
         *
         * @param definition definition to append
         * @return this builder
         */
        public Builder include(GlueDefinition definition) {
            Objects.requireNonNull(definition, "definition");
            parameterTypes.addAll(definition.parameterTypes);
            groupTags.addAll(definition.groupTags);
            steps.addAll(definition.steps);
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
            steps.add(new StepBinding(stepType, null, invoker));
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
            steps.add(new StepBinding(stepType, Objects.requireNonNull(where, "where"), invoker));
            return this;
        }

        /**
         * @return immutable {@link GlueDefinition}
         */
        public GlueDefinition build() {
            return new GlueDefinition(parameterTypes, groupTags, steps);
        }
    }
}
