import io.pickleflow.expression.api.ExpressionEngine;
import io.pickleflow.expression.spel.SpelExpressionEngine;

/**
 * Spring Expression Language (SpEL) implementation of {@link ExpressionEngine}.
 */
module io.pickleflow.expression.spel {
    requires transitive io.pickleflow.expression.api;
    requires spring.expression;
    requires spring.core;
    requires static io.avaje.spi;

    exports io.pickleflow.expression.spel;

    provides ExpressionEngine with SpelExpressionEngine;
}
