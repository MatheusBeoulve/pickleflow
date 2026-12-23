package io.github.pickleflow.editor.intellij.gherkin;

import com.intellij.codeInsight.intention.IntentionAction;
import com.intellij.psi.PsiElement;
import com.intellij.psi.PsiFile;
import com.intellij.psi.util.CachedValueProvider;
import com.intellij.psi.util.CachedValuesManager;
import io.github.pickleflow.editor.intellij.gherkin.api.GherkinGlueUnavailability;
import io.github.pickleflow.editor.intellij.gherkin.api.GherkinStepCreator;
import io.github.pickleflow.editor.intellij.gherkin.api.GherkinStepKindFixer;
import io.github.pickleflow.editor.intellij.gherkin.api.GherkinUnavailableDocStringType;
import io.github.pickleflow.gherkin.model.step.StepMatcher;
import io.github.pickleflow.gherkin.model.step.StepType;
import io.github.pickleflow.gherkin.syntax.Diagnostic;
import io.github.pickleflow.gherkin.syntax.DocStringInjection;
import io.github.pickleflow.gherkin.syntax.GherkinLanguage;
import io.github.pickleflow.gherkin.syntax.NodeKind;
import io.github.pickleflow.gherkin.syntax.Problem;
import io.github.pickleflow.gherkin.syntax.QuickFixes;
import io.github.pickleflow.gherkin.syntax.StepSnippets;
import io.github.pickleflow.gherkin.syntax.SyntaxNode;
import io.github.pickleflow.gherkin.syntax.SyntaxToken;
import io.github.pickleflow.gherkin.syntax.SyntaxTree;
import io.github.pickleflow.gherkin.syntax.TokenKind;
import org.jetbrains.annotations.Nls;
import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;

/**
 * The problems of a feature file, with their fixes: the diagnostics of its {@link GherkinLanguage}, and what the glue it
 * cannot use explains. They are computed once per file and kept as long as its
 * analysis ({@code ExtendedGherkinLanguageService#analyze}) is, for the annotator and every inspection to read.
 *
 * <p>A step that matches a definition the feature cannot use is told why rather than that nothing matches it: glue out
 * of the feature's reach (a warning, fixed by creating a definition or widening the glue's reach) or broken glue (an
 * error, fixed in the glue).</p>
 */
public final class FeatureProblems {

    private FeatureProblems() {}

    /**
     * Requires a read action.
     *
     * @param file a feature file
     * @return its problems, in the order its language finds them
     */
    public static List<FeatureProblem> of(PsiFile file) {
        ExtendedGherkinLanguageService service = ExtendedGherkinLanguageService.getInstance(file.getProject());
        return CachedValuesManager.getCachedValue(file, () -> CachedValueProvider.Result.create(
                compute(file, service.analyze(file)), service.analysisDependencies(file)));
    }

    private static List<FeatureProblem> compute(PsiFile file, ExtendedGherkinLanguageService.ResolvedAnalysis analysis) {
        GherkinLanguage language = analysis.language();
        SyntaxTree tree = analysis.tree();
        UnavailableGlue unavailable = analysis.unavailable();
        List<FeatureProblem> problems = new ArrayList<>();
        Set<Integer> explainedSteps = new HashSet<>();
        for (Diagnostic found : language.diagnostics(tree)) {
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
            List<IntentionAction> fixes = new ArrayList<>();
            if (unavailability != null) {
                fixes.addAll(unavailability.fixes());
            }
            for (QuickFixes.Fix fix : QuickFixes.forDiagnostic(language, tree, diagnostic)) {
                fixes.add(new ExtendedGherkinQuickFix(file, fix, tree.text()));
            }
            if (diagnostic.problem() == Problem.STEP_KEYWORD_MISMATCH) {
                language.matchedStepAt(tree, diagnostic.offset())
                        .map(StepMatcher.Match::stepType)
                        .ifPresent(stepType -> fixes.addAll(anyKeywordFixes(analysis, stepType)));
            }
            // a definition that reaches the feature but cannot be used is fixed in the glue, not by another one; a
            // step nearly matching one may still be meant as a new step
            if ((unimplemented || invalidValue) && !isBroken(unavailability)) {
                language.stepSnippetAt(tree, diagnostic.offset())
                        .ifPresent(skeleton -> fixes.addAll(createStepFixes(file, skeleton)));
            }
            problems.add(new FeatureProblem(diagnostic.problem(), diagnostic.offset(), diagnostic.end(),
                    message(diagnostic, unavailability),
                    isBroken(unavailability) ? Diagnostic.Severity.ERROR : diagnostic.severity(), fixes));
        }
        if (language.stepTypes().isEmpty() && !unavailable.isEmpty()) {
            // with no step definition it can use, the language checks no step; but definitions exist, which a step
            // matching one of them is told of, as it would be among definitions it can use
            problems.addAll(stepsOnlyUnavailableGlueMatches(file, analysis));
        }
        problems.addAll(unavailableContentTypes(language, tree, unavailable));
        return List.copyOf(problems);
    }

    private static List<FeatureProblem> stepsOnlyUnavailableGlueMatches(
            PsiFile file, ExtendedGherkinLanguageService.ResolvedAnalysis analysis) {
        List<FeatureProblem> problems = new ArrayList<>();
        for (SyntaxNode step : steps(analysis.tree().root(), new ArrayList<>())) {
            SyntaxToken text = step.token(TokenKind.STEP_TEXT);
            if (text == null) {
                continue;
            }
            Optional<UnavailableGlue.StepMatch> match = analysis.unavailable().stepAt(analysis.tree(), step.offset());
            if (match.isEmpty()) {
                continue;
            }
            GherkinGlueUnavailability unavailability = match.get().unavailability();
            Diagnostic diagnostic = Diagnostic.of(Problem.STEP_UNIMPLEMENTED, text.offset(), text.end(),
                    "text", text.text());
            List<IntentionAction> fixes = new ArrayList<>(unavailability.fixes());
            if (!isBroken(unavailability)) {
                analysis.language().stepSnippetAt(analysis.tree(), step.offset())
                        .ifPresent(skeleton -> fixes.addAll(createStepFixes(file, skeleton)));
            }
            problems.add(new FeatureProblem(Problem.STEP_UNIMPLEMENTED, text.offset(), text.end(),
                    message(diagnostic, unavailability),
                    isBroken(unavailability) ? Diagnostic.Severity.ERROR : diagnostic.severity(), fixes));
        }
        return problems;
    }

    private static List<FeatureProblem> unavailableContentTypes(GherkinLanguage language, SyntaxTree tree,
                                                                UnavailableGlue unavailable) {
        if (unavailable.docStringTypes().isEmpty()) {
            return List.of();
        }
        Set<String> available = new HashSet<>();
        for (String type : language.docStringTypes()) {
            available.add(type.toLowerCase(Locale.ROOT));
        }
        List<FeatureProblem> problems = new ArrayList<>();
        for (DocStringInjection docString : language.docStrings(tree)) {
            String contentType = docString.contentType();
            if (contentType == null || available.contains(contentType.strip().toLowerCase(Locale.ROOT))) {
                continue;
            }
            SyntaxToken token = docString.node().token(TokenKind.DOCSTRING_CONTENT_TYPE);
            Optional<GherkinUnavailableDocStringType> type = unavailable.docStringType(contentType);
            if (token != null && type.isPresent()) {
                GherkinGlueUnavailability unavailability = type.get().unavailability();
                problems.add(new FeatureProblem(null, token.offset(), token.end(),
                        ExtendedGherkinBundle.message("problem.docstring.out.of.reach",
                                type.get().contentType(), unavailability.reason()),
                        Diagnostic.Severity.WARNING, unavailability.fixes()));
            }
        }
        return problems;
    }

    /** Edits to the definition {@code stepType} is, so that it matches steps under any keyword. */
    private static List<IntentionAction> anyKeywordFixes(ExtendedGherkinLanguageService.ResolvedAnalysis analysis,
                                                         StepType stepType) {
        PsiElement definition = analysis.glue().stepResolver().apply(stepType.id());
        if (definition == null) {
            return List.of();
        }
        List<IntentionAction> fixes = new ArrayList<>();
        for (GherkinStepKindFixer fixer : GherkinStepKindFixer.EP_NAME.getExtensionList()) {
            fixes.addAll(fixer.anyKeyword(definition, stepType));
        }
        return fixes;
    }

    private static List<IntentionAction> createStepFixes(PsiFile file, StepSnippets.Skeleton skeleton) {
        List<IntentionAction> fixes = new ArrayList<>();
        for (GherkinStepCreator creator : GherkinStepCreator.EP_NAME.getExtensionList()) {
            if (creator.isAvailable(file.getProject(), file, skeleton)) {
                fixes.add(new CreateStepQuickFixAction(creator, skeleton));
            }
        }
        return fixes;
    }

    private static boolean isBroken(@Nullable GherkinGlueUnavailability unavailability) {
        return unavailability != null && unavailability.kind() == GherkinGlueUnavailability.Kind.BROKEN;
    }

    /** The diagnostic's message, or, when a definition exists but cannot be used, why. */
    private static @Nls String message(Diagnostic diagnostic,
                                                @Nullable GherkinGlueUnavailability unavailability) {
        if (unavailability == null) {
            return diagnostic.message();
        }
        return switch (unavailability.kind()) {
            case OUT_OF_REACH -> ExtendedGherkinBundle.message("problem.step.out.of.reach", unavailability.reason());
            case BROKEN -> ExtendedGherkinBundle.message("problem.step.broken", unavailability.reason());
        };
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
}
