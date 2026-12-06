package io.pickleflow.editor.intellij.gherkin;

import com.intellij.lang.annotation.AnnotationBuilder;
import com.intellij.lang.annotation.AnnotationHolder;
import com.intellij.lang.annotation.ExternalAnnotator;
import com.intellij.lang.annotation.HighlightSeverity;
import com.intellij.openapi.editor.Editor;
import com.intellij.openapi.editor.colors.TextAttributesKey;
import com.intellij.openapi.util.TextRange;
import com.intellij.psi.PsiFile;
import io.pickleflow.editor.intellij.gherkin.psi.ExtendedGherkinFile;
import io.pickleflow.gherkin.syntax.Diagnostic;
import io.pickleflow.gherkin.syntax.GherkinLanguage;
import io.pickleflow.gherkin.syntax.Highlights;
import io.pickleflow.gherkin.syntax.QuickFixes;
import io.pickleflow.gherkin.syntax.SyntaxTree;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;

/**
 * Applies semantic highlight overlays, syntax/semantic diagnostics, and quick fixes produced in-process by
 * {@link GherkinLanguage}.
 */
public final class ExtendedGherkinExternalAnnotator
        extends ExternalAnnotator<ExtendedGherkinLanguageService.ResolvedAnalysis,
                ExtendedGherkinExternalAnnotator.AnnotationResult> {

    public record DiagnosticEntry(@NotNull Diagnostic diagnostic, @NotNull List<QuickFixes.Fix> fixes) {}

    public record AnnotationResult(
            @NotNull CharSequence text,
            @NotNull List<Highlights.Highlight> highlights,
            @NotNull List<DiagnosticEntry> diagnostics) {}

    @Override
    public @Nullable ExtendedGherkinLanguageService.ResolvedAnalysis collectInformation(@NotNull PsiFile file) {
        if (!(file instanceof ExtendedGherkinFile)) {
            return null;
        }
        return ExtendedGherkinLanguageService.getInstance(file.getProject()).analyze(file);
    }

    @Override
    public @Nullable ExtendedGherkinLanguageService.ResolvedAnalysis collectInformation(
            @NotNull PsiFile file, @NotNull Editor editor, boolean hasErrors) {
        return collectInformation(file);
    }

    @Override
    public @NotNull AnnotationResult doAnnotate(ExtendedGherkinLanguageService.ResolvedAnalysis analysis) {
        GherkinLanguage language = analysis.language();
        SyntaxTree tree = analysis.tree();
        List<Highlights.Highlight> highlights = language.highlights(tree);
        List<Diagnostic> diagnostics = language.diagnostics(tree);
        List<DiagnosticEntry> entries = new ArrayList<>(diagnostics.size());
        for (Diagnostic diagnostic : diagnostics) {
            entries.add(new DiagnosticEntry(diagnostic, QuickFixes.forDiagnostic(language, tree, diagnostic)));
        }
        return new AnnotationResult(tree.text(), highlights, List.copyOf(entries));
    }

    @Override
    public void apply(@NotNull PsiFile file, AnnotationResult result, @NotNull AnnotationHolder holder) {
        int docLen = Math.min(result.text().length(), file.getTextLength());
        for (Highlights.Highlight highlight : result.highlights()) {
            TextAttributesKey key = ExtendedGherkinSyntaxHighlighter.overlayKeyFor(highlight.kind());
            if (key == null) {
                continue;
            }
            int start = Math.max(0, Math.min(highlight.offset(), docLen));
            int end = Math.max(start, Math.min(highlight.end(), docLen));
            if (end > start) {
                holder.newSilentAnnotation(HighlightSeverity.INFORMATION)
                        .range(TextRange.create(start, end))
                        .textAttributes(key)
                        .create();
            }
        }
        for (DiagnosticEntry entry : result.diagnostics()) {
            Diagnostic diagnostic = entry.diagnostic();
            HighlightSeverity severity = diagnostic.severity() == Diagnostic.Severity.WARNING
                    ? HighlightSeverity.WARNING
                    : HighlightSeverity.ERROR;
            int start = Math.max(0, Math.min(diagnostic.offset(), docLen));
            int end = Math.max(start, Math.min(diagnostic.end(), docLen));
            AnnotationBuilder builder = holder.newAnnotation(severity, diagnostic.message());
            if (start == end && docLen > 0) {
                if (start == docLen) {
                    builder.range(TextRange.create(docLen - 1, docLen));
                } else {
                    builder.range(TextRange.create(start, start + 1));
                }
            } else {
                builder.range(TextRange.create(start, end));
            }
            for (QuickFixes.Fix fix : entry.fixes()) {
                builder.withFix(new ExtendedGherkinQuickFixAction(fix, result.text()));
            }
            builder.create();
        }
    }
}
