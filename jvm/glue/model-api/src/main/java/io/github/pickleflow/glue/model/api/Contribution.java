package io.github.pickleflow.glue.model.api;

import io.github.pickleflow.gherkin.model.step.ParameterTypeSchema;
import io.github.pickleflow.gherkin.model.step.StepType;
import org.jspecify.annotations.Nullable;

import java.util.List;
import java.util.Objects;

/**
 * The glue a {@link GlueDialect} reads from one method: its steps, hooks and converters, which the shared rules then
 * check and bind as they do PickleFlow's own.
 *
 * @param steps      the step definitions it declares
 * @param hooks      the hooks it declares
 * @param converters the converters it declares
 * @since 0.1.0
 */
public record Contribution(List<StepDeclaration> steps, List<HookDeclaration> hooks,
                           List<ConverterDeclaration> converters) {

    /** No glue. */
    public static final Contribution EMPTY = new Contribution(List.of(), List.of(), List.of());

    /**
     * @throws NullPointerException if a list or an element is {@code null}
     */
    public Contribution {
        steps = List.copyOf(steps);
        hooks = List.copyOf(hooks);
        converters = List.copyOf(converters);
    }

    /**
     * A step definition.
     *
     * @param kind             the keyword it is for
     * @param pattern          its pattern
     * @param patternKind      how its pattern is read
     * @param description      what it does, for a person; empty for none
     * @param deprecatedReason why it is deprecated; empty when it is not
     */
    public record StepDeclaration(StepType.Kind kind, String pattern, StepType.PatternKind patternKind,
                                  String description, String deprecatedReason) {

        /**
         * @throws NullPointerException if a component is {@code null}
         */
        public StepDeclaration {
            Objects.requireNonNull(kind, "kind");
            Objects.requireNonNull(pattern, "pattern");
            Objects.requireNonNull(patternKind, "patternKind");
            Objects.requireNonNull(description, "description");
            Objects.requireNonNull(deprecatedReason, "deprecatedReason");
        }
    }

    /**
     * A hook.
     *
     * @param scope         the nodes it wraps, such as {@code scenario}, or {@code run}
     * @param phase         when it runs
     * @param order         lower runs first, outermost
     * @param tagExpression the query the nodes it wraps must match; empty for every node
     * @param parameter     what its method takes
     */
    public record HookDeclaration(String scope, HookPhase phase, int order, String tagExpression,
                                  HookParameter parameter) {

        /**
         * @throws NullPointerException if a component is {@code null}
         */
        public HookDeclaration {
            Objects.requireNonNull(scope, "scope");
            Objects.requireNonNull(phase, "phase");
            Objects.requireNonNull(tagExpression, "tagExpression");
            Objects.requireNonNull(parameter, "parameter");
        }
    }

    /** A converter. */
    public sealed interface ConverterDeclaration {

        /**
         * A parameter type.
         *
         * @param schema     the placeholder and what it matches
         * @param targetType the type it converts into
         */
        record ParameterType(ParameterTypeSchema schema, JvmType targetType) implements ConverterDeclaration {

            /**
             * @throws NullPointerException if a component is {@code null}
             */
            public ParameterType {
                Objects.requireNonNull(schema, "schema");
                Objects.requireNonNull(targetType, "targetType");
            }
        }

        /**
         * A table converter.
         *
         * @param targetType the type it converts a table into
         * @param input      what its method takes
         */
        record DataTableType(JvmType targetType, DataTableInput input) implements ConverterDeclaration {

            /**
             * @throws NullPointerException if a component is {@code null}
             */
            public DataTableType {
                Objects.requireNonNull(targetType, "targetType");
                Objects.requireNonNull(input, "input");
            }
        }

        /**
         * A DocString converter.
         *
         * @param targetType   the type it converts a DocString into
         * @param contentTypes the content types it converts, in lower case; empty for a DocString without one
         */
        record DocStringType(JvmType targetType, List<String> contentTypes) implements ConverterDeclaration {

            /**
             * @throws NullPointerException if a component is {@code null}
             */
            public DocStringType {
                Objects.requireNonNull(targetType, "targetType");
                contentTypes = List.copyOf(contentTypes);
            }
        }

        /**
         * A default converter.
         *
         * @param adapter the adapter its method is called through, or {@code null} when it is called directly
         * @param kind    what it converts
         */
        record DefaultConverter(@Nullable TypeAdapter adapter, DefaultKind kind) implements ConverterDeclaration {

            /**
             * @throws NullPointerException if {@code kind} is {@code null}
             */
            public DefaultConverter {
                Objects.requireNonNull(kind, "kind");
            }
        }
    }
}
