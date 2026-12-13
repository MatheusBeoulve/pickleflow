package io.pickleflow.editor.intellij.gherkin;

import com.intellij.lang.ASTNode;
import com.intellij.openapi.util.TextRange;
import com.intellij.psi.PsiElement;
import com.intellij.psi.PsiReference;
import com.intellij.psi.PsiReferenceBase;
import com.intellij.psi.PsiReferenceProvider;
import com.intellij.util.ProcessingContext;
import io.pickleflow.editor.intellij.gherkin.psi.ExtendedGherkinFile;
import io.pickleflow.editor.intellij.gherkin.psi.ExtendedGherkinStepElement;
import io.pickleflow.gherkin.model.step.StepMatcher;
import io.pickleflow.gherkin.syntax.NodeKind;
import io.pickleflow.gherkin.syntax.OutlineParameter;
import io.pickleflow.gherkin.syntax.TokenKind;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.function.BiFunction;

/**
 * The references of a step: its text to the definition it matches, its values to the parameter types reading them, its
 * DocString's content type (or fence) and its table's first row to what converts them, and its {@code <column>}s to
 * their Examples columns. A value lies within its step's text, whose reference it narrows: the IDE takes the narrowest
 * reference at the caret. A value written as an outline parameter refers to its column only, as its examples give it.
 */
final class StepReferences {

    private StepReferences() {}

    static final class StepReferenceProvider extends PsiReferenceProvider {

        @Override
        public PsiReference @NotNull [] getReferencesByElement(@NotNull PsiElement element,
                                                               @NotNull ProcessingContext context) {
            if (!(element instanceof ExtendedGherkinStepElement stepElement)
                    || !(stepElement.getContainingFile() instanceof ExtendedGherkinFile)) {
                return PsiReference.EMPTY_ARRAY;
            }
            List<PsiReference> refs = new ArrayList<>();
            int stepStart = stepElement.getTextRange().getStartOffset();
            int stepEnd = stepElement.getTextRange().getEndOffset();

            ASTNode stepTextNode = stepElement.getNode().findChildByType(
                    ExtendedGherkinTokenTypes.tokenType(TokenKind.STEP_TEXT));
            if (stepTextNode != null && stepTextNode.getTextLength() > 0) {
                // kept when nothing matches it, as a step that may come to match one; a definition the feature cannot
                // use is led to all the same, where what keeps it from the feature can be fixed
                refs.add(new StepPartReference(stepElement, stepTextNode.getTextRange().shiftLeft(stepStart),
                        (analysis, step) -> {
                            int offset = step.getTextRange().getStartOffset();
                            String id = analysis.language().matchedStepAt(analysis.tree(), offset)
                                    .map(match -> match.stepType().id())
                                    .or(() -> analysis.unavailable().stepAt(analysis.tree(), offset)
                                            .map(unavailable -> unavailable.step().id()))
                                    .orElse(null);
                            return id != null ? analysis.glue().stepResolver().apply(id) : null;
                        }));
            }

            ExtendedGherkinLanguageService.ResolvedAnalysis analysis = GherkinReferences.analysis(stepElement);
            List<TextRange> outlineParameters = new ArrayList<>();
            for (OutlineParameter parameter : analysis.language().parameters(analysis.tree())) {
                if (parameter.offset() >= stepStart && parameter.end() <= stepEnd) {
                    TextRange range = TextRange.create(parameter.offset() - stepStart, parameter.end() - stepStart);
                    refs.add(new OutlineReferences.OutlineColumnReference(stepElement, range, parameter.offset(),
                            parameter.name()));
                    outlineParameters.add(range);
                }
            }

            Optional<StepMatcher.Match> matched = analysis.language().matchedStepAt(analysis.tree(), stepStart);
            if (matched.isEmpty()) {
                return refs.toArray(PsiReference.EMPTY_ARRAY);
            }
            String stepId = matched.get().stepType().id();
            for (GherkinReferences.StepValue value : GherkinReferences.values(analysis, matched.get())) {
                TextRange range = TextRange.create(value.offset() - stepStart, value.end() - stepStart);
                if (value.offset() >= stepStart && value.end() <= stepEnd
                        && outlineParameters.stream().noneMatch(range::intersects)) {
                    GherkinReferences.addIfResolved(refs, new StepPartReference(stepElement, range, (a, step) ->
                            a.glue().parameterTypeResolver().apply(stepId, value.placeholder())));
                }
            }

            ASTNode docString = stepElement.getNode().findChildByType(
                    ExtendedGherkinTokenTypes.nodeType(NodeKind.DOC_STRING));
            if (docString != null) {
                // a DocString refers by its content type, or by its opening fence when it has none
                ASTNode contentType = docString.findChildByType(
                        ExtendedGherkinTokenTypes.tokenType(TokenKind.DOCSTRING_CONTENT_TYPE));
                boolean typed = contentType != null && !contentType.getText().isBlank();
                ASTNode named = typed ? contentType
                        : docString.findChildByType(ExtendedGherkinTokenTypes.tokenType(TokenKind.DOCSTRING_FENCE));
                String written = typed ? contentType.getText().strip() : "";
                if (named != null) {
                    GherkinReferences.addIfResolved(refs, new StepPartReference(stepElement,
                            named.getTextRange().shiftLeft(stepStart),
                            (a, step) -> a.glue().docStringTypeResolver().apply(stepId, written)));
                }
            }
            ASTNode table = stepElement.getNode().findChildByType(
                    ExtendedGherkinTokenTypes.nodeType(NodeKind.DATA_TABLE));
            ASTNode firstRow = table != null
                    ? table.findChildByType(ExtendedGherkinTokenTypes.nodeType(NodeKind.ROW))
                    : null;
            if (firstRow != null) {
                // a table refers by its first row: its header, or a transposed table's first field
                GherkinReferences.addIfResolved(refs, new StepPartReference(stepElement,
                        firstRow.getTextRange().shiftLeft(stepStart),
                        (a, step) -> a.glue().dataTableTypeResolver().apply(stepId)));
            }
            return refs.toArray(PsiReference.EMPTY_ARRAY);
        }
    }

    /**
     * A part of a step leading to the glue serving it, looked up afresh in the file's analysis: its text to the
     * definition it matches, a value to its parameter type, a DocString's content type or fence and a table's first
     * row to what converts them. None of them is a name of what it leads to, so renaming that leaves them as they are.
     */
    static final class StepPartReference extends PsiReferenceBase<ExtendedGherkinStepElement> {

        private final BiFunction<ExtendedGherkinLanguageService.ResolvedAnalysis, ExtendedGherkinStepElement,
                @Nullable PsiElement> target;

        private StepPartReference(ExtendedGherkinStepElement element, TextRange rangeInElement,
                                  BiFunction<ExtendedGherkinLanguageService.ResolvedAnalysis,
                                          ExtendedGherkinStepElement, @Nullable PsiElement> target) {
            super(element, rangeInElement, true);
            this.target = target;
        }

        @Override
        public @Nullable PsiElement resolve() {
            return target.apply(GherkinReferences.analysis(myElement), myElement);
        }

        @Override
        public PsiElement handleElementRename(@NotNull String newElementName) {
            return myElement;
        }

        @Override
        public PsiElement bindToElement(@NotNull PsiElement element) {
            return myElement;
        }
    }
}
