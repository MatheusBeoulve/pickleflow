package io.pickleflow.gherkin.model.query;


/** The query {@code *} (and blank query text): matches every target. */
enum MatchAll implements QueryExpression {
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
