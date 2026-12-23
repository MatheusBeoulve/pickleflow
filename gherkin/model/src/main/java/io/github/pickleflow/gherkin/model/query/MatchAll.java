package io.github.pickleflow.gherkin.model.query;

/**
 * The query {@code *} (and blank query text): matches every target.
 *
 * @since 0.1.0
 */
public enum MatchAll implements QueryExpression {
    /** The only instance. */
    INSTANCE;

    @Override
    public boolean matches(QueryTarget target) {
        return true;
    }

    @Override
    public String toString() {
        return "*";
    }
}
