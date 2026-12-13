package io.pickleflow.editor.intellij.gherkin.inspection;

import com.intellij.codeInsight.intention.IntentionAction;
import com.intellij.codeInspection.InspectionManager;
import com.intellij.codeInspection.IntentionWrapper;
import com.intellij.codeInspection.LocalInspectionTool;
import com.intellij.codeInspection.LocalQuickFix;
import com.intellij.codeInspection.ProblemDescriptor;
import com.intellij.codeInspection.ProblemHighlightType;
import com.intellij.psi.PsiFile;
import io.pickleflow.editor.intellij.gherkin.FeatureProblem;
import io.pickleflow.editor.intellij.gherkin.FeatureProblems;
import io.pickleflow.editor.intellij.gherkin.psi.ExtendedGherkinFile;
import io.pickleflow.gherkin.syntax.Diagnostic;
import io.pickleflow.gherkin.syntax.Problem;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/**
 * An inspection reporting a family of the {@linkplain FeatureProblems problems of a feature file}, such as steps
 * without a definition, so that each family can be turned off, given a severity, or run by Inspect Code.
 *
 * <p>A problem is reported at the severity the inspection profile gives the inspection, unless the feature's own
 * settings (strict tags) or broken glue decided its severity, which it then keeps.</p>
 */
public abstract class FeatureProblemInspection extends LocalInspectionTool {

    /** @return the problems it reports, which no other inspection reports */
    public abstract @NotNull Set<Problem> problems();

    /**
     * @return whether it reports DocString content types that only glue the feature cannot use converts, which no
     *         {@link Problem} names
     */
    protected boolean reportsUnreachableContentTypes() {
        return false;
    }

    @Override
    public boolean runForWholeFile() {
        return true;
    }

    @Override
    public ProblemDescriptor @Nullable [] checkFile(@NotNull PsiFile file, @NotNull InspectionManager manager,
                                                    boolean isOnTheFly) {
        if (!(file instanceof ExtendedGherkinFile)) {
            return null;
        }
        List<ProblemDescriptor> descriptors = new ArrayList<>();
        for (FeatureProblem problem : FeatureProblems.of(file)) {
            boolean reported = problem.problem() == null
                    ? reportsUnreachableContentTypes()
                    : problems().contains(problem.problem());
            if (reported) {
                descriptors.add(manager.createProblemDescriptor(file, problem.range(file.getTextLength()),
                        problem.message(), highlightType(problem), isOnTheFly, quickFixes(problem, file)));
            }
        }
        return descriptors.toArray(ProblemDescriptor.EMPTY_ARRAY);
    }

    private static ProblemHighlightType highlightType(FeatureProblem problem) {
        if (problem.problem() == Problem.STEP_DEPRECATED || problem.problem() == Problem.META_TAG_DEPRECATED) {
            return ProblemHighlightType.LIKE_DEPRECATED;
        }
        if (problem.hasUsualSeverity()) {
            return ProblemHighlightType.GENERIC_ERROR_OR_WARNING;
        }
        return problem.severity() == Diagnostic.Severity.ERROR
                ? ProblemHighlightType.GENERIC_ERROR
                : ProblemHighlightType.WARNING;
    }

    private static LocalQuickFix[] quickFixes(FeatureProblem problem, PsiFile file) {
        List<LocalQuickFix> fixes = new ArrayList<>(problem.fixes().size());
        for (IntentionAction fix : problem.fixes()) {
            fixes.add(fix instanceof LocalQuickFix local ? local : IntentionWrapper.wrapToQuickFix(fix, file));
        }
        return fixes.toArray(LocalQuickFix.EMPTY_ARRAY);
    }
}
