package io.pickleflow.runtime;

import io.pickleflow.config.api.Configuration;
import io.pickleflow.expression.api.ExpressionContext;
import io.pickleflow.expression.api.ExpressionEngine;
import io.pickleflow.gherkin.api.value.Interpolator;
import io.pickleflow.gherkin.model.Tag;
import io.pickleflow.gherkin.model.ValueSyntax;
import io.pickleflow.gherkin.value.DefaultInterpolator;
import io.pickleflow.injection.api.Lifetime;
import io.pickleflow.platform.api.Container;
import io.pickleflow.platform.api.Descriptor;
import io.pickleflow.platform.api.Node;
import io.pickleflow.platform.api.Resolver;
import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.TreeMap;

/**
 * Resolvers over an {@link Interpolator}: placeholders and expressions written with its
 * {@link Interpolator#syntax() syntax} ({@code ${key:default}} and {@code #{expression}} by default), evaluated against
 * the elements a node is in and then a base context, such as the project's configuration.
 *
 * <pre>{@code
 * Engine engine = new DefaultEngine(new InterpolatingResolvers(interpolator, configuration));
 * }</pre>
 *
 * <p>A resolver binds three variables, each to the nearest node of its kind on the path to the node it is made for,
 * when there is one: {@code feature} ({@link Descriptor.Kind#FEATURE FEATURE}), {@code rule}
 * ({@link Descriptor.Kind#RULE RULE}) and {@code scenario} ({@link Descriptor.Kind#SCENARIO SCENARIO}). Each is a map
 * of {@code name} (the element's resolved name), {@code id} (its {@link Descriptor#id() id}), {@code tags} (a
 * case-insensitive map of tag name without {@code @} to resolved attributes, with later occurrences winning on
 * duplicate names), and {@code allTags} (an ordered list of {@code {name, attributes}} entries preserving repeatable
 * tags): {@code ${scenario.name}} reads the running scenario's name. They hide the base context's variables of the
 * same names.</p>
 *
 * <p>Names and tag attributes are resolved outermost first, each seeing only the elements around it: a feature's name
 * sees none of the three, a rule's sees {@code feature}, a scenario's sees {@code feature} and {@code rule}. When a
 * descendant lifetime inherits its parent lifetime's resolver, ancestor names already resolved for that lifetime are
 * reused rather than re-evaluated.</p>
 */
public final class InterpolatingResolvers implements ResolverFactory {

    private static final Lifetime.Scope NOOP_SCOPE = () -> {};

    private final Interpolator interpolator;
    private final ExpressionContext base;
    private final @Nullable Configuration runConfiguration;

    /**
     * @param interpolator resolves placeholders and expressions
     * @param base         what the variables of the elements do not name, such as the project's configuration, and
     *                     the beans and restriction expressions are evaluated with
     */
    public InterpolatingResolvers(Interpolator interpolator, ExpressionContext base) {
        this(interpolator, base, null);
    }

    /**
     * @param interpolator     resolves placeholders and expressions
     * @param base             what the variables of the elements do not name, such as the project's configuration, and
     *                         the beans and restriction expressions are evaluated with
     * @param runConfiguration the run's configuration, which {@code base} already reads: when a lifetime gives it out,
     *                         it is the run's and not a scope's, so it does not hide {@code base}
     */
    public InterpolatingResolvers(Interpolator interpolator, ExpressionContext base,
                                  @Nullable Configuration runConfiguration) {
        this.interpolator = Objects.requireNonNull(interpolator, "interpolator");
        this.base = Objects.requireNonNull(base, "base");
        this.runConfiguration = runConfiguration;
    }

    /**
     * @throws io.pickleflow.expression.api.ExpressionException if the name of an element on the path does not resolve
     */
    @Override
    public Resolver resolver(List<Node> path) {
        return resolver(path, null, null);
    }

    /**
     * @throws io.pickleflow.expression.api.ExpressionException if the name of an element on the path does not resolve
     */
    @Override
    public Resolver resolver(List<Node> path, @Nullable Resolver parent) {
        return resolver(path, parent, null);
    }

    /**
     * @throws io.pickleflow.expression.api.ExpressionException if the name of an element on the path does not resolve
     */
    @Override
    @SuppressWarnings({"ReferenceEquality", "try"}) // exact tree node and interpolator identity; enter() binds thread lifetime
    public Resolver resolver(List<Node> path, @Nullable Resolver parent, @Nullable Lifetime lifetime) {
        ExpressionContext variables = base;
        Lifetime parentLifetime = null;
        int start = 0;
        if (parent instanceof Bound bound && bound.interpolator == interpolator && bound.anchor != null) {
            for (int i = path.size() - 1; i >= 0; i--) {
                if (path.get(i) == bound.anchor) {
                    variables = bound.variables;
                    parentLifetime = bound.lifetime;
                    start = i + 1;
                    break;
                }
            }
        }
        Lifetime activeLifetime = lifetime != null ? lifetime : parentLifetime;
        if (start < path.size()) {
            ExpressionContext evalContext = activeLifetime != null ? bindLifetime(variables, activeLifetime) : variables;
            try (Lifetime.Scope ignored = enterLifetime(activeLifetime)) {
                for (int i = start; i < path.size(); i++) {
                    Node node = path.get(i);
                    Descriptor descriptor = node.descriptor();
                    String variable = switch (descriptor.kind()) {
                        case FEATURE -> "feature";
                        case RULE -> "rule";
                        case SCENARIO -> "scenario";
                        default -> null;
                    };
                    if (variable != null) {
                        String name = interpolator.resolve(descriptor.name(), evalContext);
                        List<Tag> resolvedTags = resolveTags(descriptor.tags(), evalContext);
                        Map<String, Map<String, Object>> tags = tagMap(resolvedTags);
                        List<Map<String, Object>> allTags = tagList(resolvedTags);
                        variables = bind(variables, variable, Map.of(
                                "name", name,
                                "id", descriptor.id(),
                                "tags", tags,
                                "allTags", allTags));
                        evalContext = activeLifetime != null ? bindLifetime(variables, activeLifetime) : variables;
                    }
                }
            }
        }
        ExpressionContext finalEvalContext = activeLifetime != null
                ? bindLifetime(variables, activeLifetime)
                : variables;
        return new Bound(this, interpolator, variables, finalEvalContext, activeLifetime,
                path.isEmpty() ? null : path.get(path.size() - 1));
    }

    @Override
    public ValueSyntax valueSyntax() {
        return interpolator.syntax();
    }

    private List<Tag> resolveTags(List<Tag> tags, ExpressionContext evalContext) {
        if (tags.isEmpty()) {
            return List.of();
        }
        List<Tag> resolved = new ArrayList<>(tags.size());
        for (Tag tag : tags) {
            resolved.add(interpolator.resolve(tag, evalContext));
        }
        return resolved;
    }

    private static Map<String, Map<String, Object>> tagMap(List<Tag> tags) {
        if (tags.isEmpty()) {
            return Map.of();
        }
        Map<String, Map<String, Object>> map = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
        for (Tag tag : tags) {
            map.put(tag.nameWithoutPrefix(), tag.attributes());
        }
        return Collections.unmodifiableMap(map);
    }

    private static List<Map<String, Object>> tagList(List<Tag> tags) {
        if (tags.isEmpty()) {
            return List.of();
        }
        List<Map<String, Object>> list = new ArrayList<>(tags.size());
        for (Tag tag : tags) {
            list.add(Map.of("name", tag.nameWithoutPrefix(), "attributes", tag.attributes()));
        }
        return Collections.unmodifiableList(list);
    }

    private static Lifetime.Scope enterLifetime(@Nullable Lifetime lifetime) {
        return lifetime != null ? lifetime.enter() : NOOP_SCOPE;
    }

    private ExpressionContext bindLifetime(ExpressionContext parent, Lifetime lifetime) {
        return new ExpressionContext() {
            @Override
            public Optional<Object> variable(String name) {
                if (!isBuiltInVariable(name)) {
                    Optional<Object> scoped = scopedConfiguration(lifetime, name);
                    if (scoped.isPresent()) {
                        return scoped;
                    }
                }
                return parent.variable(name);
            }

            @Override
            public Optional<Object> bean(String name) {
                if (parent.restricted()) {
                    return Optional.empty();
                }
                Optional<Object> local = lifetime.findInstance(name);
                return local.isPresent() ? local : parent.bean(name);
            }

            @Override
            public boolean restricted() {
                return parent.restricted();
            }
        };
    }

    private static boolean isBuiltInVariable(String name) {
        return "feature".equals(name) || "rule".equals(name) || "scenario".equals(name);
    }

    /** The value a configuration a scope registered gives {@code name}; the run's own is left to the base context. */
    @SuppressWarnings("ReferenceEquality") // the run's configuration instance, not an equal one
    private Optional<Object> scopedConfiguration(Lifetime lifetime, String name) {
        return lifetime.findInstance(Configuration.class)
                .filter(configuration -> configuration != runConfiguration)
                .flatMap(configuration -> configuration.get(name, String.class))
                .map(value -> (Object) value);
    }

    private static ExpressionContext bind(ExpressionContext parent, String variable, Object value) {
        return new ExpressionContext() {
            @Override
            public Optional<Object> variable(String name) {
                return variable.equals(name) ? Optional.of(value) : parent.variable(name);
            }

            @Override
            public Optional<Object> bean(String name) {
                return parent.bean(name);
            }

            @Override
            public boolean restricted() {
                return parent.restricted();
            }
        };
    }

    /** A resolver evaluating against one context. */
    private static final class Bound implements Resolver {

        private final InterpolatingResolvers owner;
        private final Interpolator interpolator;
        private final ExpressionContext variables;
        private final ExpressionContext evalContext;
        private final @Nullable Lifetime lifetime;
        private final @Nullable Node anchor;
        /** The interpolator of the scoped engine last found, which a configurer may register after this was bound. */
        private volatile @Nullable Scoped scoped;

        Bound(InterpolatingResolvers owner, Interpolator interpolator, ExpressionContext variables,
              ExpressionContext evalContext, @Nullable Lifetime lifetime, @Nullable Node anchor) {
            this.owner = owner;
            this.interpolator = interpolator;
            this.variables = variables;
            this.evalContext = evalContext;
            this.lifetime = lifetime;
            this.anchor = anchor;
        }

        @Override
        @SuppressWarnings("try") // enterLifetime binds the active lifetime on the current thread
        public String text(String raw) {
            try (Lifetime.Scope ignored = enterLifetime(lifetime)) {
                return interpolator().resolve(raw, evalContext);
            }
        }

        @Override
        @SuppressWarnings("try") // enterLifetime binds the active lifetime on the current thread
        public @Nullable Object value(String raw) {
            try (Lifetime.Scope ignored = enterLifetime(lifetime)) {
                return interpolator().value(raw, evalContext);
            }
        }

        @SuppressWarnings("ReferenceEquality") // the engine instance the scope holds, not an equal one
        private Interpolator interpolator() {
            if (lifetime == null) {
                return interpolator;
            }
            ExpressionEngine engine = lifetime.findInstance(ExpressionEngine.class).orElse(null);
            if (engine == null) {
                return interpolator;
            }
            Scoped known = scoped;
            if (known == null || known.engine() != engine) {
                known = new Scoped(engine, DefaultInterpolator.of(interpolator.syntax(), engine));
                scoped = known;
            }
            return known.interpolator();
        }

        /** An interpolator evaluating with a scope's own engine. */
        private record Scoped(ExpressionEngine engine, Interpolator interpolator) {}

        @Override
        public String nameOf(Node node) {
            if (anchor == null) {
                return text(node.descriptor().name());
            }
            List<Node> path = pathFrom(anchor, node);
            if (path == null) {
                return text(node.descriptor().name());
            }
            return owner.resolver(path, this, lifetime).text(node.descriptor().name());
        }
    }

    /** The path from {@code ancestor} to {@code node}, both included, or {@code null} when not a descendant. */
    @SuppressWarnings("ReferenceEquality") // tree nodes are identified by their place in this tree
    private static @Nullable List<Node> pathFrom(Node ancestor, Node node) {
        if (ancestor == node) {
            return List.of(ancestor);
        }
        if (ancestor instanceof Container container) {
            for (Node child : container.children()) {
                List<Node> tail = pathFrom(child, node);
                if (tail != null) {
                    List<Node> path = new ArrayList<>(tail.size() + 1);
                    path.add(ancestor);
                    path.addAll(tail);
                    return List.copyOf(path);
                }
            }
        }
        return null;
    }
}
