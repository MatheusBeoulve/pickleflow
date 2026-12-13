/**
 * Expression evaluation contracts: {@link io.pickleflow.expression.api.ExpressionEngine},
 * {@link io.pickleflow.expression.api.ExpressionContext}, and {@link io.pickleflow.expression.api.ExpressionException}.
 */
module io.pickleflow.expression.api {
    requires transitive org.jspecify;

    exports io.pickleflow.expression.api;
}
