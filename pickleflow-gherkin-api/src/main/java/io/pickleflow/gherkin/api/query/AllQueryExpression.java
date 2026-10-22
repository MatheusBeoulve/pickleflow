package io.pickleflow.gherkin.api.query;

/**
 * Singleton query expression that matches all targets.
 */
enum AllQueryExpression implements QueryExpression {
    INSTANCE;

    @Override
    public boolean matches(QueryTarget target) {
        return true;
    }

    @Override
    public boolean isAll() {
        return true;
    }

    @Override
    public String asString() {
        return "*";
    }

    @Override
    public String toString() {
        return asString();
    }
}
