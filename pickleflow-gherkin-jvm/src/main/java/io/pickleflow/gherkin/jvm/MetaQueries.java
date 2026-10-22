package io.pickleflow.gherkin.jvm;

import io.pickleflow.gherkin.api.query.QueryExpression;
import io.pickleflow.gherkin.api.query.QueryTarget;
import org.jspecify.annotations.Nullable;

import java.lang.annotation.Annotation;
import java.util.Objects;
import java.util.function.Predicate;

/**
 * Statically typed tag queries: {@code MetaQueries.has(Retry.class, retry -> retry.maxAttempts() >= 3)} matches
 * targets whose nearest {@code @Retry} tag binds ({@link TagBinder#find(QueryTarget, Class)}) and satisfies the
 * predicate. They combine with every other {@link QueryExpression}.
 *
 * @since 1.0.0
 */
public final class MetaQueries {

    private MetaQueries() {}

    /**
     * @param type a {@code @Meta} annotation type
     * @param <A>  the annotation type
     * @return an expression matching targets with a tag of that type that binds
     */
    public static <A extends Annotation> QueryExpression has(Class<A> type) {
        return new Typed<>(Objects.requireNonNull(type, "type"), null);
    }

    /**
     * @param type      a {@code @Meta} annotation type
     * @param predicate what the bound annotation must satisfy
     * @param <A>       the annotation type
     * @return an expression matching targets with a tag of that type that binds and satisfies {@code predicate}
     */
    public static <A extends Annotation> QueryExpression has(Class<A> type, Predicate<? super A> predicate) {
        return new Typed<>(Objects.requireNonNull(type, "type"), Objects.requireNonNull(predicate, "predicate"));
    }

    /** Renders as {@code @Name} or {@code @Name(predicate)}, {@code Name} being the tag name feature files use. */
    private record Typed<A extends Annotation>(Class<A> type, @Nullable Predicate<? super A> predicate)
            implements QueryExpression {

        @Override
        public boolean matches(QueryTarget target) {
            Predicate<? super A> test = predicate;
            return TagBinder.find(target, type).filter(found -> test == null || test.test(found)).isPresent();
        }

        @Override
        public String asString() {
            String name = TagTypes.isMeta(type) ? TagTypes.of(type).name() : type.getSimpleName();
            return "@" + name + (predicate == null ? "" : "(predicate)");
        }

        @Override
        public String toString() {
            return asString();
        }
    }
}
