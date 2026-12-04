package io.pickleflow.gherkin.api.value;

import io.pickleflow.expression.api.ExpressionContext;
import io.pickleflow.expression.api.ExpressionException;
import io.pickleflow.gherkin.model.Feature;
import io.pickleflow.gherkin.model.Scenario;
import io.pickleflow.gherkin.model.StepNode;
import io.pickleflow.gherkin.model.Tag;
import io.pickleflow.gherkin.model.ValueSyntax;
import org.jspecify.annotations.Nullable;

import java.util.List;

/**
 * Stateless resolver for dynamic values (placeholders and expressions) in Extended Gherkin features against a supplied
 * {@link ExpressionContext}.
 *
 * @since 0.1.0
 */
public interface Interpolator {

    /**
     * @return delimiter syntax used to scan placeholders and expressions
     */
    ValueSyntax syntax();

    /**
     * Evaluates {@code text} as a value: if {@code text} consists solely of one placeholder or expression span, returns
     * the evaluated typed value (or {@code null}); otherwise interpolates embedded spans into a {@link String}.
     *
     * @param text    source text
     * @param context evaluation context supplying variables, beans, and restriction mode
     * @return evaluated object or interpolated string
     * @throws ExpressionException if a span is unclosed or evaluation fails
     */
    @Nullable Object value(String text, ExpressionContext context);

    /**
     * Interpolates placeholders and expressions in {@code text} to a {@link String}.
     *
     * @param text    source text
     * @param context evaluation context
     * @return resolved text
     * @throws ExpressionException if a span is unclosed or evaluation fails
     */
    String resolve(String text, ExpressionContext context);

    /**
     * Resolves step text, DataTable cells, and DocString content of {@code step}.
     *
     * @param step    step node
     * @param context evaluation context
     * @return resolved step node
     * @throws ExpressionException if a span is unclosed or evaluation fails
     */
    StepNode resolve(StepNode step, ExpressionContext context);

    /**
     * Resolves attributes of {@code tag}, preserving typed values for single-span attributes and omitting null results.
     *
     * @param tag     tag node
     * @param context evaluation context
     * @return resolved tag node
     * @throws ExpressionException if a span is unclosed or evaluation fails
     */
    Tag resolve(Tag tag, ExpressionContext context);

    /**
     * Resolves names, tags, steps, and Examples cells throughout {@code feature}, binding enclosing {@code feature},
     * {@code rule}, and {@code scenario} variables into {@code context}.
     *
     * @param feature feature AST
     * @param context base evaluation context
     * @return resolved feature
     * @throws ExpressionException if a span is unclosed or evaluation fails
     */
    Feature resolve(Feature feature, ExpressionContext context);

    /**
     * Resolves the runtime steps of {@code scenario} (feature Background, rule Background, then scenario steps) with
     * {@code feature}, optional {@code rule}, and {@code scenario} bound into {@code context}.
     *
     * @param feature  enclosing feature
     * @param scenario target scenario belonging to {@code feature}
     * @param context  base evaluation context
     * @return resolved steps, backgrounds first
     * @throws IllegalArgumentException if {@code scenario} does not belong to {@code feature}
     * @throws ExpressionException      if a span is unclosed or evaluation fails
     */
    List<StepNode> steps(Feature feature, Scenario scenario, ExpressionContext context);
}
