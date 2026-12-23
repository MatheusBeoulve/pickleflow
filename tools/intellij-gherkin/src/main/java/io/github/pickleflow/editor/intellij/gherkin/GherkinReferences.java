package io.github.pickleflow.editor.intellij.gherkin;

import com.intellij.psi.PsiElement;
import com.intellij.psi.PsiFile;
import com.intellij.psi.PsiPolyVariantReference;
import com.intellij.psi.PsiReference;
import io.github.pickleflow.gherkin.model.step.StepMatcher;
import io.github.pickleflow.gherkin.model.step.StepType;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/** What the feature references share: the file's analysis, a step's values, and keeping only what leads somewhere. */
final class GherkinReferences {

    private GherkinReferences() {}

    static ExtendedGherkinLanguageService.ResolvedAnalysis analysis(PsiElement element) {
        PsiFile file = element.getContainingFile();
        return ExtendedGherkinLanguageService.getInstance(file.getProject()).analyze(file);
    }

    /**
     * A value of a step, from {@code offset} to {@code end} in its file.
     *
     * @param placeholder the placeholder of the parameter type it is read with, such as {@code {sku}}
     */
    record StepValue(String placeholder, int offset, int end) {}

    /**
     * @return the values of a step, as the definition it matches reads them, each with the placeholder of its
     *         parameter type; none when the definition's pattern is a regular expression, whose groups have no
     *         parameter types
     */
    static List<StepValue> values(ExtendedGherkinLanguageService.ResolvedAnalysis analysis,
                                          StepMatcher.Match match) {
        if (match.stepType().patternKind() != StepType.PatternKind.EXPRESSION) {
            return List.of();
        }
        Optional<List<String>> captured = analysis.language().stepMatcher().captures(match.stepType());
        if (captured.isEmpty()) {
            return List.of();
        }
        List<String> placeholders = captured.get();
        List<StepValue> values = new ArrayList<>();
        List<StepMatcher.Argument> arguments = match.arguments();
        for (int i = 0; i < arguments.size() && i < placeholders.size(); i++) {
            StepMatcher.Span text = arguments.get(i).text();
            if (text != null && text.end() > text.offset()) {
                values.add(new StepValue(placeholders.get(i), text.offset(), text.end()));
            }
        }
        return values;
    }

    /** Keeps {@code reference} when it leads somewhere, so that a part leading nowhere narrows no other reference. */
    static void addIfResolved(List<PsiReference> refs, PsiReference reference) {
        if (reference instanceof PsiPolyVariantReference poly ? poly.multiResolve(false).length > 0
                : reference.resolve() != null) {
            refs.add(reference);
        }
    }
}
