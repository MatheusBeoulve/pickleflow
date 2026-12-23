package io.github.pickleflow.glue.model.api;

import org.jspecify.annotations.Nullable;

import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Something wrong with glue: the glue it is about is left out.
 *
 * @param <C>       what stands for a class
 * @param <M>       what stands for a method
 * @param problem   its {@link JvmProblem}; {@link JvmProblem#GLUE_SOURCE_ERROR} for a dialect's own code
 * @param code      its full code, such as {@code jvm/STEP_PATTERN_INVALID} or {@code cucumber/EXPRESSION_UNSUPPORTED}
 * @param owner     the class it is in, or {@code null}
 * @param method    the method it is about, or {@code null}
 * @param message   what is wrong, for a person
 * @param arguments its code's text arguments
 * @param lists     its code's list arguments
 * @since 0.1.0
 */
public record GlueProblem<C, M>(JvmProblem problem, String code, @Nullable C owner, @Nullable M method,
                                String message, Map<String, String> arguments, Map<String, List<String>> lists) {

    /**
     * @throws NullPointerException if a component that is not nullable is {@code null}
     */
    public GlueProblem {
        Objects.requireNonNull(problem, "problem");
        Objects.requireNonNull(code, "code");
        Objects.requireNonNull(message, "message");
        arguments = Map.copyOf(arguments);
        lists = Map.copyOf(lists);
    }
}
