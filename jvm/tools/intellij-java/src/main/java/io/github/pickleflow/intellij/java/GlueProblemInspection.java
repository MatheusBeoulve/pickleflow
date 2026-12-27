package io.github.pickleflow.intellij.java;

import com.intellij.codeInspection.AbstractBaseUastLocalInspectionTool;
import com.intellij.codeInspection.InspectionManager;
import com.intellij.codeInspection.IntentionWrapper;
import com.intellij.codeInspection.LocalQuickFix;
import com.intellij.codeInspection.ProblemDescriptor;
import com.intellij.codeInspection.ProblemHighlightType;
import io.github.pickleflow.glue.model.api.JvmProblem;
import org.jetbrains.uast.UAnonymousClass;
import org.jetbrains.uast.UClass;
import org.jetbrains.uast.UMethod;
import org.jspecify.annotations.Nullable;

import java.util.List;

/**
 * Shows in JVM sources (Java, Kotlin, Groovy, read through UAST) what the shared glue rules find wrong with glue, as
 * the build reports it ({@link GlueProblems}): each inspection one {@link Family family} of problems, so every problem
 * is one inspection's. A problem is shown as the build reports it, an error or a warning, whatever the profile's
 * level: switching the inspection off is what hides it.
 */
public abstract class GlueProblemInspection extends AbstractBaseUastLocalInspectionTool {

    /** The families of glue problems, each one inspection's. */
    enum Family {
        /** Step definitions: their patterns, parameters and converters. */
        STEPS,
        /** Converters: parameter types, table and DocString types, default converters. */
        CONVERTERS,
        /** Hooks and observers. */
        HOOKS,
        /** Filters: tag expressions and {@code @Where} queries. */
        FILTERS,
        /** Tag types and what they bind: {@code @Meta}, pools, {@code @ConfiguredBy}, {@code @PolicyBy}. */
        TAGS,
        /** Any other: glue methods that cannot be glue, glue dialects' reports. */
        DECLARATIONS;

        /** @return the family of {@code problem} */
        static Family of(JvmProblem problem) {
            return switch (problem) {
                case STEP_PATTERN_MISSING, STEP_PATTERN_INVALID, STEP_PARAMETER_COUNT, STEP_PARAMETER_UNCONVERTIBLE,
                     STEP_DEFINITION_INVALID -> STEPS;
                case CONVERTER_ROLES, CONVERTER_SIGNATURE_INVALID, CONVERTER_DUPLICATE -> CONVERTERS;
                case HOOK_SCOPE_UNKNOWN, HOOK_PARAMETERS_INVALID, OBSERVER_EVENT_UNAVAILABLE,
                     OBSERVER_PARAMETER_INVALID -> HOOKS;
                case FILTER_NOT_APPLICABLE, TAG_EXPRESSION_INVALID, WHERE_INVALID, WHERE_MEMBER_DEFAULT_MISSING ->
                        FILTERS;
                case META_UNREADABLE, TAG_POOL_INVALID, CONFIGURED_BY_CLASS_MISSING, CONFIGURED_BY_CLASS_INVALID,
                     CONTEXT_CONFIGURER_AMBIGUOUS, EXCLUSIVE_ANNOTATION_MISPLACED,
                     UNSUPPORTED_ANNOTATION_ON_GLUE,
                     POLICY_BY_CLASS_MISSING, POLICY_BY_CLASS_INVALID -> TAGS;
                default -> DECLARATIONS;
            };
        }
    }

    private final Family family;

    /** @param family the problems it shows */
    GlueProblemInspection(Family family) {
        super(UMethod.class, UClass.class);
        this.family = family;
    }

    @Override
    public final ProblemDescriptor @Nullable [] checkMethod(UMethod method, InspectionManager manager,
                                                           boolean isOnTheFly) {
        return descriptors(GlueProblems.of(method), manager, isOnTheFly);
    }

    @Override
    public final ProblemDescriptor @Nullable [] checkClass(UClass type, InspectionManager manager,
                                                          boolean isOnTheFly) {
        return type instanceof UAnonymousClass ? null : descriptors(GlueProblems.of(type), manager, isOnTheFly);
    }

    private ProblemDescriptor @Nullable [] descriptors(List<GlueProblems.Shown> shown, InspectionManager manager,
                                                       boolean isOnTheFly) {
        ProblemDescriptor[] found = shown.stream()
                .filter(problem -> Family.of(problem.problem()) == family)
                .map(problem -> manager.createProblemDescriptor(problem.element(), problem.range(),
                        problem.message(),
                        problem.warning() ? ProblemHighlightType.WARNING : ProblemHighlightType.GENERIC_ERROR,
                        isOnTheFly, fixes(problem)))
                .toArray(ProblemDescriptor[]::new);
        return found.length == 0 ? null : found;
    }

    private static LocalQuickFix[] fixes(GlueProblems.Shown problem) {
        return problem.fix() == null ? LocalQuickFix.EMPTY_ARRAY
                : new LocalQuickFix[]{new IntentionWrapper(problem.fix())};
    }

    /** Problems of step definitions. */
    public static final class Steps extends GlueProblemInspection {
        /** Shows its family's problems. */
        public Steps() {
            super(Family.STEPS);
        }
    }

    /** Problems of converters. */
    public static final class Converters extends GlueProblemInspection {
        /** Shows its family's problems. */
        public Converters() {
            super(Family.CONVERTERS);
        }
    }

    /** Problems of hooks and observers. */
    public static final class Hooks extends GlueProblemInspection {
        /** Shows its family's problems. */
        public Hooks() {
            super(Family.HOOKS);
        }
    }

    /** Problems of filters. */
    public static final class Filters extends GlueProblemInspection {
        /** Shows its family's problems. */
        public Filters() {
            super(Family.FILTERS);
        }
    }

    /** Problems of tag types and what they bind. */
    public static final class Tags extends GlueProblemInspection {
        /** Shows its family's problems. */
        public Tags() {
            super(Family.TAGS);
        }
    }

    /** Problems of glue declarations of any other kind. */
    public static final class Declarations extends GlueProblemInspection {
        /** Shows its family's problems. */
        public Declarations() {
            super(Family.DECLARATIONS);
        }
    }
}
