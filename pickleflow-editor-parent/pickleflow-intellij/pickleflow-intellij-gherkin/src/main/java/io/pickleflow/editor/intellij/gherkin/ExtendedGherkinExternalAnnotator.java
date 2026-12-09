package io.pickleflow.editor.intellij.gherkin;

import com.intellij.codeInsight.intention.IntentionAction;
import com.intellij.lang.annotation.AnnotationBuilder;
import com.intellij.lang.annotation.AnnotationHolder;
import com.intellij.lang.annotation.ExternalAnnotator;
import com.intellij.lang.annotation.HighlightSeverity;
import com.intellij.openapi.editor.Editor;
import com.intellij.openapi.editor.colors.TextAttributesKey;
import com.intellij.openapi.util.TextRange;
import com.intellij.psi.PsiFile;
import io.pickleflow.editor.intellij.gherkin.psi.ExtendedGherkinFile;
import io.pickleflow.editor.intellij.gherkin.settings.ExtendedGherkinEditorSettings;
import io.pickleflow.gherkin.syntax.Diagnostic;
import io.pickleflow.gherkin.syntax.Highlights;
import io.pickleflow.gherkin.syntax.Problem;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.List;

/**
 * Colors what the {@linkplain ExtendedGherkinLanguageService#analyze analysis} of a feature tells apart (outline
 * parameters, step arguments, tag attributes, ...), and marks its syntax errors, which no setting turns off. Every
 * other problem is an inspection's, which the inspection profile turns off or on and sets the severity of.
 */
public final class ExtendedGherkinExternalAnnotator
        extends ExternalAnnotator<ExtendedGherkinExternalAnnotator.Result, ExtendedGherkinExternalAnnotator.Result> {

    /**
     * What to mark.
     *
     * @param text       the text the analysis read
     * @param highlights the semantic colors
     * @param syntax     the syntax problems
     */
    public record Result(@NotNull CharSequence text,
                         @NotNull List<Highlights.Highlight> highlights,
                         @NotNull List<FeatureProblem> syntax) {}

    /** Reads the analysis, in the read action this runs in; everything it computes is kept with the file. */
    @Override
    public @Nullable Result collectInformation(@NotNull PsiFile file) {
        if (!(file instanceof ExtendedGherkinFile)) {
            return null;
        }
        ExtendedGherkinLanguageService.ResolvedAnalysis analysis =
                ExtendedGherkinLanguageService.getInstance(file.getProject()).analyze(file);
        List<FeatureProblem> syntax = FeatureProblems.of(file).stream()
                .filter(problem -> problem.problem() != null && problem.problem().group() == Problem.Group.SYNTAX)
                .toList();
        return new Result(analysis.tree().text(), analysis.language().highlights(analysis.tree()), syntax);
    }

    @Override
    public @Nullable Result collectInformation(@NotNull PsiFile file, @NotNull Editor editor, boolean hasErrors) {
        return collectInformation(file);
    }

    @Override
    public @Nullable Result doAnnotate(Result collected) {
        return collected;
    }

    @Override
    public void apply(@NotNull PsiFile file, Result result, @NotNull AnnotationHolder holder) {
        int length = Math.min(result.text().length(), file.getTextLength());
        boolean highlightStepArguments = ExtendedGherkinEditorSettings.getInstance().highlightStepArguments();
        for (Highlights.Highlight highlight : result.highlights()) {
            TextAttributesKey key = ExtendedGherkinSyntaxHighlighter.overlayKeyFor(highlight.kind());
            if (key == null || (!highlightStepArguments && highlight.kind() == Highlights.Kind.STEP_ARGUMENT)) {
                continue;
            }
            int start = Math.max(0, Math.min(highlight.offset(), length));
            int end = Math.max(start, Math.min(highlight.end(), length));
            if (end > start) {
                holder.newSilentAnnotation(HighlightSeverity.INFORMATION)
                        .range(TextRange.create(start, end))
                        .textAttributes(key)
                        .create();
            }
        }
        for (FeatureProblem problem : result.syntax()) {
            HighlightSeverity severity = problem.severity() == Diagnostic.Severity.ERROR
                    ? HighlightSeverity.ERROR
                    : HighlightSeverity.WARNING;
            AnnotationBuilder builder = holder.newAnnotation(severity, problem.message()).range(problem.range(length));
            for (IntentionAction fix : problem.fixes()) {
                builder = builder.withFix(fix);
            }
            builder.create();
        }
    }
}
