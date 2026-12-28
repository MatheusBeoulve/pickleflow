package io.github.pickleflow.glue.rules;

import io.github.pickleflow.glue.model.api.JvmProblem;
import io.github.pickleflow.interchange.catalog.CodeCatalog;

import java.util.ArrayList;
import java.util.List;

/**
 * The catalog of the {@link JvmProblem} codes.
 *
 * @since 0.1.0
 */
public final class JvmProblems {

    private JvmProblems() {}

    /**
     * @return the catalog of the codes {@value JvmProblem#OWNER} owns, for tools to explain them
     */
    public static CodeCatalog catalog() {
        List<CodeCatalog.Code> codes = new ArrayList<>();
        for (JvmProblem problem : JvmProblem.values()) {
            codes.add(new CodeCatalog.Code(problem.name(), problem.severity(), problem.summary(), "",
                    arguments(problem)));
        }
        return new CodeCatalog(JvmProblem.OWNER, codes);
    }

    /** What a code's diagnostics carry to say where in the glue it is: each only when it is that which is at fault. */
    private static List<CodeCatalog.Argument> arguments(JvmProblem problem) {
        return switch (problem) {
            case STEP_PATTERN_MISSING, STEP_PATTERN_INVALID, STEP_PARAMETER_COUNT -> List.of(
                    new CodeCatalog.Argument(GlueReader.PATTERN, false, "the step pattern, stripped"));
            case STEP_PARAMETER_UNCONVERTIBLE -> List.of(new CodeCatalog.Argument(GlueReader.PARAMETER, false,
                    "the method parameter no converter gives, when it is one parameter"));
            case CONVERTER_SIGNATURE_INVALID -> List.of(new CodeCatalog.Argument(GlueReader.ATTRIBUTE, false,
                    "the annotation attribute at fault, when it is one, such as example"));
            case WHERE_INVALID -> List.of(new CodeCatalog.Argument(GlueReader.QUERY, false,
                    "the @Where query that cannot be read, when it is one"));
            case HOOK_SCOPE_UNKNOWN -> List.of(new CodeCatalog.Argument(GlueReader.SCOPE, false,
                    "the scope no node opens, as written but stripped"));
            default -> List.of();
        };
    }
}
