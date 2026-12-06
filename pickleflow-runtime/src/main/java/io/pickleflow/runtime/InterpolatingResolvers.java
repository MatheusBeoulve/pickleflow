package io.pickleflow.runtime;

import io.pickleflow.expression.api.ExpressionContext;
import io.pickleflow.gherkin.api.value.Interpolator;
import io.pickleflow.platform.api.Descriptor;
import io.pickleflow.platform.api.Node;
import io.pickleflow.platform.api.Resolver;
import org.jspecify.annotations.Nullable;

import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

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
 * of {@code name}, the element's name resolved, and {@code id}, its {@link Descriptor#id() id}: {@code ${scenario.name}}
 * reads the running scenario's name. They hide the base context's variables of the same names.</p>
 *
 * <p>Names are resolved outermost first, each seeing only the elements around it: a feature's name sees none of the
 * three, a rule's sees {@code feature}, a scenario's sees {@code feature} and {@code rule}. They are resolved each time
 * a resolver is made, that is each time a node opens a lifetime.</p>
 */
public final class InterpolatingResolvers implements ResolverFactory {

    private final Interpolator interpolator;
    private final ExpressionContext base;

    /**
     * @param interpolator resolves placeholders and expressions
     * @param base         what the variables of the elements do not name, such as the project's configuration, and
     *                     the beans and restriction expressions are evaluated with
     */
    public InterpolatingResolvers(Interpolator interpolator, ExpressionContext base) {
        this.interpolator = Objects.requireNonNull(interpolator, "interpolator");
        this.base = Objects.requireNonNull(base, "base");
    }

    /**
     * @throws io.pickleflow.expression.api.ExpressionException if the name of an element on the path does not resolve
     */
    @Override
    public Resolver resolver(List<Node> path) {
        ExpressionContext context = base;
        for (Node node : path) {
            Descriptor descriptor = node.descriptor();
            String variable = switch (descriptor.kind()) {
                case FEATURE -> "feature";
                case RULE -> "rule";
                case SCENARIO -> "scenario";
                default -> null;
            };
            if (variable != null) {
                String name = interpolator.resolve(descriptor.name(), context);
                context = bind(context, variable, Map.of("name", name, "id", descriptor.id()));
            }
        }
        return new Bound(interpolator, context);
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
    private record Bound(Interpolator interpolator, ExpressionContext context) implements Resolver {

        @Override
        public String text(String raw) {
            return interpolator.resolve(raw, context);
        }

        @Override
        public @Nullable Object value(String raw) {
            return interpolator.value(raw, context);
        }
    }
}
