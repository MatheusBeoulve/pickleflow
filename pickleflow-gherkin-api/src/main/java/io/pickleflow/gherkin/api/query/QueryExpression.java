package io.pickleflow.gherkin.api.query;

import org.jspecify.annotations.Nullable;

import java.util.Objects;
import java.util.function.Function;

/**
 * A query over Gherkin features and scenarios, evaluated against a {@link QueryTarget}.
 *
 * <p>Queries combine tags, PickleFlow Query Language text, and (on the JVM, with {@code pickleflow-gherkin-jvm}'s
 * {@code MetaQueries}) statically-typed {@code @Meta} annotations with lambda predicates. Text is kept as written
 * ({@link #text(String)}) and parsed by whoever runs the query ({@link #resolve(Function)}).</p>
 *
 * <h2>Usage Examples</h2>
 * <pre>{@code
 * // 1. Statically-typed @Meta annotation query (pickleflow-gherkin-jvm's MetaQueries)
 * QueryExpression q1 = MetaQueries.has(Smoke.class)
 *     .and(MetaQueries.has(Priority.class, p -> p.value() >= 2))
 *     .and(QueryExpression.not(MetaQueries.has(Flaky.class)));
 *
 * // 2. Tag query
 * QueryExpression q2 = QueryExpression.tag("smoke").and(QueryExpression.tag("fast"));
 *
 * // 3. Query Language text
 * QueryExpression q3 = QueryExpression.text("@smoke and not @slow").resolve(parser);
 * }</pre>
 *
 * @since 1.0.0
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

    /**
     * Combines this expression with another using logical AND.
     *
     * @param other expression to combine with
     * @return combined expression
     */
    default QueryExpression and(QueryExpression other) {
        Objects.requireNonNull(other, "other must not be null");
        if (other.isAll()) return this;
        if (isAll()) return other;
        return new AndQueryExpression(this, other);
    }

    /**
     * Combines this expression with another using logical OR.
     *
     * @param other expression to combine with
     * @return combined expression
     */
    default QueryExpression or(QueryExpression other) {
        Objects.requireNonNull(other, "other must not be null");
        if (isAll() || other.isAll()) return all();
        return new OrQueryExpression(this, other);
    }

    /**
     * Negates this expression.
     *
     * @return negated expression
     */
    @SuppressWarnings("AmbiguousMethodReference") // public API method alongside static not(QueryExpression)
    default QueryExpression not() {
        return new NotQueryExpression(this);
    }

    /**
     * Parses the Query Language text this expression holds ({@link #text(String)}), inside combinations too.
     *
     * <p>The default returns {@code this}: an expression holding no text needs no parsing.</p>
     *
     * @param parser parser of the text
     * @return the expression with its text parsed; {@code this} when nothing changed
     * @throws IllegalArgumentException if the parser rejects the text or returns {@code null}
     */
    default QueryExpression resolve(Function<String, @Nullable QueryExpression> parser) {
        return this;
    }

    /**
     * Returns true if this expression matches all targets unconditionally.
     */
    default boolean isAll() {
        return false;
    }

    /**
     * Returns the expression as PickleFlow Query Language text. Expressions built from text, tags and combinators
     * render as text the query parser reads back; a typed expression with a predicate ({@code MetaQueries.has(type,
     * predicate)}) cannot render its predicate and renders as {@code @Name(predicate)}, which no parser reads back.
     */
    default String asString() {
        return toString();
    }

    /**
     * Expression matching all targets unconditionally; renders as {@code *}.
     */
    static QueryExpression all() {
        return AllQueryExpression.INSTANCE;
    }

    /**
     * Creates an expression matching targets that carry the tag {@code tagName} at any level (feature, rule,
     * scenario or examples), compared like {@link io.pickleflow.gherkin.model.Tag#matchesName(String)}.
     *
     * @param tagName tag name (with or without leading {@code @})
     * @return query expression
     */
    static QueryExpression tag(String tagName) {
        return new TaggedQueryExpression(tagName);
    }

    /**
     * Negates the given expression; reads better than {@link #not()} inside combinations.
     *
     * @param expression expression to negate
     * @return negated expression
     */
    @SuppressWarnings("AmbiguousMethodReference") // symmetric with instance not()
    static QueryExpression not(QueryExpression expression) {
        return Objects.requireNonNull(expression, "expression must not be null").not();
    }

    /**
     * Creates an expression holding PickleFlow Query Language text (e.g. {@code "@smoke and not @slow"}).
     * Returns {@link #all()} if the text is null or blank.
     *
     * <p>The text is not parsed here: {@link #resolve(Function)} parses it before running. Evaluating the
     * expression before that throws {@link IllegalStateException}.</p>
     *
     * @param query query text
     * @return query expression
     */
    static QueryExpression text(String query) {
        if (query == null || query.isBlank()) return all();
        return new UnparsedQueryExpression(query.trim());
    }
}
