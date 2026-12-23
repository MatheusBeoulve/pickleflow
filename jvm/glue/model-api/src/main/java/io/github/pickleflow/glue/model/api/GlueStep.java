package io.github.pickleflow.glue.model.api;

import io.github.pickleflow.gherkin.model.step.StepType;
import io.github.pickleflow.platform.api.GlueFilter;
import org.jspecify.annotations.Nullable;

import java.util.List;
import java.util.Objects;

/**
 * A step definition: one binding of a step method, which a method declaring more than one pattern has more of.
 *
 * @param <C>          what stands for a class
 * @param <M>          what stands for a method
 * @param owner        the class declaring it
 * @param method       its method
 * @param staticMethod whether its method is static
 * @param stepType     what features see of it; its id is {@code owner#method}, with {@code #2}, {@code #3} … for the
 *                     next bindings of one name in the class
 * @param conversions  how each capture becomes its method's argument, in order
 * @param block        what its method takes after its captures
 * @param table        how a table becomes its last argument, when it takes one
 * @param docString    how a DocString becomes its last argument, when it takes one
 * @param bridgeMethod the name generated code calls it by, unique in its class
 * @param filter       the nodes it applies to
 * @param reach        what it reaches
 * @since 0.1.0
 */
public record GlueStep<C, M>(C owner, M method, boolean staticMethod, StepType stepType,
                             List<Conversion<C, M>> conversions, Block block, @Nullable TableConversion<C, M> table,
                             @Nullable DocConversion<C, M> docString, String bridgeMethod, GlueFilter filter,
                             Reach reach) {

    /**
     * @throws NullPointerException if a component that is not nullable is {@code null}
     */
    public GlueStep {
        Objects.requireNonNull(owner, "owner");
        Objects.requireNonNull(method, "method");
        Objects.requireNonNull(stepType, "stepType");
        conversions = List.copyOf(conversions);
        Objects.requireNonNull(block, "block");
        Objects.requireNonNull(bridgeMethod, "bridgeMethod");
        Objects.requireNonNull(filter, "filter");
        Objects.requireNonNull(reach, "reach");
    }
}
