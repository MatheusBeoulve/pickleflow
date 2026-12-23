package io.github.pickleflow.glue.model.api;

import io.github.pickleflow.gherkin.model.step.ParameterTypeSchema;
import org.jspecify.annotations.Nullable;

import java.util.List;
import java.util.Objects;

/**
 * A converter.
 *
 * @param <C>            what stands for a class
 * @param <M>            what stands for a method
 * @param owner          the class declaring it
 * @param method         its method
 * @param staticMethod   whether its method is static
 * @param kind           what it converts
 * @param bridgeMethod   the name generated code calls it by, unique in its class
 * @param type           the type it converts into
 * @param contentTypes   for a DocString converter, the content types it converts, in lower case; empty for a
 *                       DocString without one
 * @param reach          what it reaches
 * @param parameterType  for a parameter type, its placeholder and what it matches
 * @param dataTableInput for a table converter, what its method takes
 * @param defaultAdapter for a default converter, the adapter its method is called through, if any
 * @param defaultKind    for a default converter, what it converts; {@link DefaultKind#ANY} otherwise
 * @since 0.1.0
 */
public record Converter<C, M>(C owner, M method, boolean staticMethod, ConverterKind kind, String bridgeMethod,
                              JvmType type, List<String> contentTypes, Reach reach,
                              @Nullable ParameterTypeSchema parameterType, DataTableInput dataTableInput,
                              @Nullable TypeAdapter defaultAdapter, DefaultKind defaultKind) {

    /**
     * @throws NullPointerException if a component that is not nullable is {@code null}
     */
    public Converter {
        Objects.requireNonNull(owner, "owner");
        Objects.requireNonNull(method, "method");
        Objects.requireNonNull(kind, "kind");
        Objects.requireNonNull(bridgeMethod, "bridgeMethod");
        Objects.requireNonNull(type, "type");
        contentTypes = List.copyOf(contentTypes);
        Objects.requireNonNull(reach, "reach");
        Objects.requireNonNull(dataTableInput, "dataTableInput");
        Objects.requireNonNull(defaultKind, "defaultKind");
    }
}
