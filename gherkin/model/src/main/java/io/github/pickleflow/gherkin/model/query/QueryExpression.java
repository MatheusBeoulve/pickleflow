package io.github.pickleflow.gherkin.model.query;

/**
 * A query over Gherkin features and scenarios, evaluated against a {@link QueryTarget}.
 *
 * <p>Expressions come from PickleFlow Query Language text ({@link Queries#parse}), from typed {@code @Meta}
 * annotations on the JVM ({@code pickleflow-gherkin-tags}'s {@code MetaQueries}), or from lambdas, and combine through
 * {@link QueryExpressions}. An expression's {@link Object#toString()} renders it as query text; one holding a lambda
 * predicate cannot render the predicate.</p>
 *
 * <h2>Usage Examples</h2>
 * <pre>{@code
 * QueryExpression smoke = Queries.parse("@smoke and not @slow");
 * QueryExpression critical = QueryExpressions.and(
 *     MetaQueries.has(Priority.class, p -> p.value() >= 2),
 *     QueryExpressions.not(MetaQueries.has(Flaky.class)));
 * }</pre>
 *
 * @since 0.1.0
 */
@FunctionalInterface
public interface QueryExpression {

    /**
     * Evaluates this expression against {@code target}.
     *
     * @param target target to evaluate (never {@code null})
     * @return {@code true} if matching
     */
    boolean matches(QueryTarget target);
}
