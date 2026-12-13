import io.pickleflow.expression.api.ExpressionEngine;
import io.pickleflow.expression.spel.SpelCustomizer;
import io.pickleflow.expression.spel.SpelExpressionEngine;

/**
 * Spring Expression Language (SpEL) implementation of {@link ExpressionEngine}.
 */
module io.pickleflow.expression.spel {
    requires transitive io.pickleflow.expression.api;
    requires transitive spring.expression;
    requires transitive spring.core;
    requires static io.avaje.spi;

    exports io.pickleflow.expression.spel;

    uses SpelCustomizer;
    provides ExpressionEngine with SpelExpressionEngine;
}
