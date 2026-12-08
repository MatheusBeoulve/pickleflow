package io.pickleflow.editor.intellij.gherkin;

import com.intellij.codeInsight.intention.IntentionAction;
import com.intellij.lang.annotation.AnnotationBuilder;
import com.intellij.lang.annotation.AnnotationHolder;
import com.intellij.lang.annotation.ExternalAnnotator;
import com.intellij.lang.annotation.HighlightSeverity;
import com.intellij.openapi.editor.Editor;
import com.intellij.openapi.editor.colors.TextAttributesKey;
import com.intellij.openapi.util.TextRange;
import com.intellij.psi.PsiElement;
import com.intellij.psi.PsiFile;
import io.pickleflow.editor.intellij.gherkin.api.GherkinGlueUnavailability;
import io.pickleflow.editor.intellij.gherkin.api.GherkinStepCreator;
import io.pickleflow.editor.intellij.gherkin.api.GherkinStepKindFixer;
import io.pickleflow.editor.intellij.gherkin.api.GherkinUnavailableDocStringType;
import io.pickleflow.editor.intellij.gherkin.psi.ExtendedGherkinFile;
import io.pickleflow.gherkin.model.step.StepMatcher;
import io.pickleflow.gherkin.model.step.StepType;
import io.pickleflow.gherkin.syntax.Diagnostic;
import io.pickleflow.gherkin.syntax.DocStringInjection;
import io.pickleflow.gherkin.syntax.GherkinLanguage;
import io.pickleflow.gherkin.syntax.Highlights;
import io.pickleflow.gherkin.syntax.NodeKind;
import io.pickleflow.gherkin.syntax.Problem;
import io.pickleflow.gherkin.syntax.QuickFixes;
import io.pickleflow.gherkin.syntax.StepSnippets;
import io.pickleflow.gherkin.syntax.SyntaxNode;
import io.pickleflow.gherkin.syntax.SyntaxToken;
import io.pickleflow.gherkin.syntax.SyntaxTree;
import io.pickleflow.gherkin.syntax.TokenKind;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;

/**
 * Applies semantic highlight overlays, syntax/semantic diagnostics, and quick fixes produced in-process by
 * {@link GherkinLanguage}.
 */
public final class ExtendedGherkinExternalAnnotator
        extends ExternalAnnotator<ExtendedGherkinLanguageService.ResolvedAnalysis,
                ExtendedGherkinExternalAnnotator.AnnotationResult> {

    /**
     * A diagnostic to show.
     *
     * @param unavailability when the step has no definition it can use but one exists, why it cannot use it
     * @param otherKeyword   when the step matches a definition only under another keyword, that definition
     */
    public record DiagnosticEntry(
            @NotNull Diagnostic diagnostic,
            @NotNull List<QuickFixes.Fix> fixes,
            @Nullable StepSnippets.Skeleton stepSkeleton,
            @Nullable GherkinGlueUnavailability unavailability,
            @Nullable StepType otherKeyword) {}

    /** A DocString content type that glue converts, but not for this feature. */
    public record UnavailableContentType(int offset, int end, @NotNull GherkinUnavailableDocStringType type) {}

    /**
     * @param stepResolver maps a {@code StepType.id()} to the definition's {@link PsiElement}, for the host's fixes
     */
    public record AnnotationResult(
            @NotNull CharSequence text,
            @NotNull List<Highlights.Highlight> highlights,
            @NotNull List<DiagnosticEntry> diagnostics,
            @NotNull List<UnavailableContentType> unavailableContentTypes,
            @NotNull Function<String, @Nullable PsiElement> stepResolver) {}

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
        UnavailableGlue unavailable = analysis.unavailable();
        List<DiagnosticEntry> entries = new ArrayList<>(diagnostics.size());
        Set<Integer> explainedSteps = new HashSet<>();
        for (Diagnostic found : diagnostics) {
            Diagnostic diagnostic = found;
            boolean unimplemented = diagnostic.problem() == Problem.STEP_UNIMPLEMENTED;
            boolean invalidValue = diagnostic.problem() == Problem.STEP_ARGUMENT_INVALID;
            GherkinGlueUnavailability unavailability = unimplemented || invalidValue
                    ? unavailable.stepAt(tree, diagnostic.offset()).map(UnavailableGlue.StepMatch::unavailability)
                    .orElse(null)
                    : null;
            if (invalidValue && unavailability != null) {
                // a definition the step matches as written, which it cannot use, explains it better than one it nearly
                // matches: told once per step, as when no definition nearly matches
                SyntaxToken text = stepTextAt(tree, diagnostic.offset());
                if (text == null || !explainedSteps.add(text.offset())) {
                    continue;
                }
                diagnostic = Diagnostic.of(Problem.STEP_UNIMPLEMENTED, text.offset(), text.end(), "text", text.text());
            }
            // a definition that reaches the feature but cannot be used is fixed in the glue, not by another one; a
            // step nearly matching one may still be meant as a new step
            StepSnippets.Skeleton skeleton = (unimplemented || invalidValue) && (unavailability == null
                    || unavailability.kind() == GherkinGlueUnavailability.Kind.OUT_OF_REACH)
                    ? language.stepSnippetAt(tree, diagnostic.offset()).orElse(null)
                    : null;
            StepType otherKeyword = diagnostic.problem() == Problem.STEP_KEYWORD_MISMATCH
                    ? language.matchedStepAt(tree, diagnostic.offset()).map(StepMatcher.Match::stepType).orElse(null)
                    : null;
            entries.add(new DiagnosticEntry(diagnostic, QuickFixes.forDiagnostic(language, tree, diagnostic), skeleton,
                    unavailability, otherKeyword));
        }
        if (language.stepTypes().isEmpty() && !unavailable.isEmpty()) {
            // with no step definition it can use, the language checks no step; but definitions exist, which a step
            // matching one of them is told of, as it would be among definitions it can use
            for (SyntaxNode step : steps(tree.root(), new ArrayList<>())) {
                SyntaxToken text = step.token(TokenKind.STEP_TEXT);
                if (text == null) {
                    continue;
                }
                Optional<UnavailableGlue.StepMatch> match = unavailable.stepAt(tree, step.offset());
                if (match.isPresent()) {
                    Diagnostic diagnostic = Diagnostic.of(Problem.STEP_UNIMPLEMENTED, text.offset(), text.end(),
                            "text", text.text());
                    boolean outOfReach = match.get().unavailability().kind()
                            == GherkinGlueUnavailability.Kind.OUT_OF_REACH;
                    entries.add(new DiagnosticEntry(diagnostic, List.of(), outOfReach
                            ? language.stepSnippetAt(tree, step.offset()).orElse(null)
                            : null, match.get().unavailability(), null));
                }
            }
        }
        return new AnnotationResult(tree.text(), highlights, List.copyOf(entries),
                unavailableContentTypes(language, tree, unavailable), analysis.stepResolver());
    }

    /** The text of the step at {@code offset}, or {@code null}. */
    private static @Nullable SyntaxToken stepTextAt(SyntaxTree tree, int offset) {
        SyntaxNode step = null;
        for (SyntaxNode node : tree.nodesAt(offset)) {
            if (node.kind() == NodeKind.STEP) {
                step = node;
            }
        }
        return step != null ? step.token(TokenKind.STEP_TEXT) : null;
    }

    private static List<SyntaxNode> steps(SyntaxNode node, List<SyntaxNode> found) {
        for (SyntaxNode child : node.nodes()) {
            if (child.kind() == NodeKind.STEP) {
                found.add(child);
            } else {
                steps(child, found);
            }
        }
        return found;
    }

    private static List<UnavailableContentType> unavailableContentTypes(GherkinLanguage language, SyntaxTree tree,
                                                                        UnavailableGlue unavailable) {
        if (unavailable.docStringTypes().isEmpty()) {
            return List.of();
        }
        Set<String> available = new HashSet<>();
        for (String type : language.docStringTypes()) {
            available.add(type.toLowerCase(Locale.ROOT));
        }
        List<UnavailableContentType> found = new ArrayList<>();
        for (DocStringInjection docString : language.docStrings(tree)) {
            String contentType = docString.contentType();
            if (contentType == null || available.contains(contentType.strip().toLowerCase(Locale.ROOT))) {
                continue;
            }
            SyntaxToken token = docString.node().token(TokenKind.DOCSTRING_CONTENT_TYPE);
            Optional<GherkinUnavailableDocStringType> type = unavailable.docStringType(contentType);
            if (token != null && type.isPresent()) {
                found.add(new UnavailableContentType(token.offset(), token.end(), type.get()));
            }
        }
        return List.copyOf(found);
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
            GherkinGlueUnavailability unavailability = entry.unavailability();
            boolean broken = unavailability != null
                    && unavailability.kind() == GherkinGlueUnavailability.Kind.BROKEN;
            HighlightSeverity severity = diagnostic.severity() == Diagnostic.Severity.WARNING && !broken
                    ? HighlightSeverity.WARNING
                    : HighlightSeverity.ERROR;
            int start = Math.max(0, Math.min(diagnostic.offset(), docLen));
            int end = Math.max(start, Math.min(diagnostic.end(), docLen));
            AnnotationBuilder builder = holder.newAnnotation(severity, message(diagnostic, unavailability));
            if (unavailability != null) {
                for (IntentionAction fix : unavailability.fixes()) {
                    builder = builder.withFix(fix);
                }
            }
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
            StepType otherKeyword = entry.otherKeyword();
            PsiElement definition = otherKeyword != null ? result.stepResolver().apply(otherKeyword.id()) : null;
            if (otherKeyword != null && definition != null) {
                for (GherkinStepKindFixer fixer : GherkinStepKindFixer.EP_NAME.getExtensionList()) {
                    for (IntentionAction fix : fixer.anyKeyword(definition, otherKeyword)) {
                        builder.withFix(fix);
                    }
                }
            }
            if (entry.stepSkeleton() != null) {
                for (GherkinStepCreator creator : GherkinStepCreator.EP_NAME.getExtensionList()) {
                    if (creator.isAvailable(file.getProject(), file, entry.stepSkeleton())) {
                        builder.withFix(new CreateStepQuickFixAction(creator, entry.stepSkeleton()));
                    }
                }
            }
            builder.create();
        }
        for (UnavailableContentType contentType : result.unavailableContentTypes()) {
            int start = Math.max(0, Math.min(contentType.offset(), docLen));
            int end = Math.max(start, Math.min(contentType.end(), docLen));
            if (end <= start) {
                continue;
            }
            GherkinGlueUnavailability unavailability = contentType.type().unavailability();
            AnnotationBuilder builder = holder.newAnnotation(HighlightSeverity.WARNING,
                            "DocString content type '" + contentType.type().contentType()
                                    + "' is converted only by glue that does not reach this feature: "
                                    + unavailability.reason())
                    .range(TextRange.create(start, end));
            for (IntentionAction fix : unavailability.fixes()) {
                builder = builder.withFix(fix);
            }
            builder.create();
        }
    }

    /** The diagnostic's message, or, when a definition exists but cannot be used, why. */
    static @NotNull String message(@NotNull Diagnostic diagnostic, @Nullable GherkinGlueUnavailability unavailability) {
        if (unavailability == null) {
            return diagnostic.message();
        }
        return switch (unavailability.kind()) {
            case OUT_OF_REACH -> "A step definition matches, but does not reach this feature: " + unavailability.reason();
            case BROKEN -> "The step definition matching this step cannot be used: " + unavailability.reason();
        };
    }
}
