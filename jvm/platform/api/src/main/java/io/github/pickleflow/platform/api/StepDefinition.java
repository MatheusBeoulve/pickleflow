package io.github.pickleflow.platform.api;

import io.github.pickleflow.gherkin.model.step.StepType;
import org.jspecify.annotations.Nullable;

import java.util.List;
import java.util.Objects;

/**
 * A step definition: a glue method a step's text may match.
 *
 * @param type           its pattern, keyword and the argument it takes after its captures
 * @param filter         the scenarios it binds in
 * @param featurePackage the package of the features it applies to, or {@code null} for all (see
 *                       {@link ExecutableSpecification})
 * @param docStringTypes when it takes a DocString, the content types it converts, lower case, empty text for a
 *                       DocString written without one; {@code null} when it takes any
 * @param action         runs its method
 * @param glue           the glue classes its method and converters run on, for the run to register
 * @param location       its method, as the host names it: on the JVM its class, method name and generic parameter
 *                       types as {@link java.lang.reflect.Type#getTypeName()} formats them, such as
 *                       {@code com.acme.CartSteps.add(int,java.util.List<java.lang.String>)}
 * @since 0.1.0
 */
public record StepDefinition(StepType type, GlueFilter filter, @Nullable String featurePackage,
                             @Nullable List<String> docStringTypes, StepAction action, List<Class<?>> glue,
                             String location) {

    /**
     * @throws NullPointerException if a required component or an element is {@code null}
     */
    public StepDefinition {
        Objects.requireNonNull(type, "type");
        Objects.requireNonNull(filter, "filter");
        docStringTypes = docStringTypes == null ? null : List.copyOf(docStringTypes);
        Objects.requireNonNull(action, "action");
        glue = List.copyOf(glue);
        Objects.requireNonNull(location, "location");
    }

    /**
     * A definition named by its type's id.
     *
     * @param type           see the component
     * @param filter         see the component
     * @param featurePackage see the component
     * @param docStringTypes see the component
     * @param action         see the component
     * @param glue           see the component
     */
    public StepDefinition(StepType type, GlueFilter filter, @Nullable String featurePackage,
                          @Nullable List<String> docStringTypes, StepAction action, List<Class<?>> glue) {
        this(type, filter, featurePackage, docStringTypes, action, glue, type.id());
    }
}
