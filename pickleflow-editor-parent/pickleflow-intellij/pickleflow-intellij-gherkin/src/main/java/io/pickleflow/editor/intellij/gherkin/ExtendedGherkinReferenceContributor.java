package io.pickleflow.editor.intellij.gherkin;

import com.intellij.lang.ASTNode;
import com.intellij.openapi.editor.Document;
import com.intellij.openapi.util.TextRange;
import com.intellij.patterns.PlatformPatterns;
import com.intellij.psi.PsiDocumentManager;
import com.intellij.psi.PsiElement;
import com.intellij.psi.PsiElementResolveResult;
import com.intellij.psi.PsiFile;
import com.intellij.psi.PsiReference;
import com.intellij.psi.PsiReferenceBase;
import com.intellij.psi.PsiReferenceContributor;
import com.intellij.psi.PsiReferenceProvider;
import com.intellij.psi.PsiReferenceRegistrar;
import com.intellij.psi.ResolveResult;
import com.intellij.util.ProcessingContext;
import io.pickleflow.editor.intellij.gherkin.psi.ExtendedGherkinFile;
import io.pickleflow.editor.intellij.gherkin.psi.ExtendedGherkinStepElement;
import io.pickleflow.editor.intellij.gherkin.psi.ExtendedGherkinTagElement;
import io.pickleflow.gherkin.model.step.StepMatcher;
import io.pickleflow.gherkin.model.tag.TagType;
import io.pickleflow.gherkin.syntax.OutlineParameter;
import io.pickleflow.gherkin.syntax.ScenarioOutlines;
import io.pickleflow.gherkin.syntax.SyntaxNode;
import io.pickleflow.gherkin.syntax.TokenKind;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * Registers soft navigation references on Extended Gherkin steps (to host step definitions), {@code <column>} outline
 * parameters (to Examples header cells), and {@code @Meta} tags (to tag annotation types).
 */
public final class ExtendedGherkinReferenceContributor extends PsiReferenceContributor {

    @Override
    public void registerReferenceProviders(@NotNull PsiReferenceRegistrar registrar) {
        registrar.registerReferenceProvider(
                PlatformPatterns.psiElement(ExtendedGherkinStepElement.class),
                new StepReferenceProvider());
        registrar.registerReferenceProvider(
                PlatformPatterns.psiElement(ExtendedGherkinTagElement.class),
                new TagReferenceProvider());
    }

    private static final class StepReferenceProvider extends PsiReferenceProvider {

        @Override
        public PsiReference @NotNull [] getReferencesByElement(@NotNull PsiElement element,
                                                               @NotNull ProcessingContext context) {
            if (!(element instanceof ExtendedGherkinStepElement stepElement)) {
                return PsiReference.EMPTY_ARRAY;
            }
            PsiFile file = stepElement.getContainingFile();
            if (!(file instanceof ExtendedGherkinFile)) {
                return PsiReference.EMPTY_ARRAY;
            }
            List<PsiReference> refs = new ArrayList<>();
            int stepStart = stepElement.getTextRange().getStartOffset();
            int stepEnd = stepElement.getTextRange().getEndOffset();

            ASTNode stepTextNode = stepElement.getNode().findChildByType(
                    ExtendedGherkinTokenTypes.tokenType(TokenKind.STEP_TEXT));
            if (stepTextNode != null && stepTextNode.getTextLength() > 0) {
                TextRange relativeTextRange = stepTextNode.getTextRange().shiftLeft(stepStart);
                refs.add(new StepDefinitionReference(stepElement, relativeTextRange));
            }

            ExtendedGherkinLanguageService.ResolvedAnalysis analysis =
                    ExtendedGherkinLanguageService.getInstance(file.getProject()).analyze(file);
            for (OutlineParameter parameter : analysis.language().parameters(analysis.tree())) {
                if (parameter.offset() >= stepStart && parameter.end() <= stepEnd) {
                    TextRange relativeParamRange = TextRange.create(
                            parameter.offset() - stepStart, parameter.end() - stepStart);
                    refs.add(new OutlineColumnReference(stepElement, relativeParamRange, parameter.offset(),
                            parameter.name()));
                }
            }
            return refs.toArray(PsiReference.EMPTY_ARRAY);
        }
    }

    private static final class StepDefinitionReference extends PsiReferenceBase<ExtendedGherkinStepElement> {

        private StepDefinitionReference(ExtendedGherkinStepElement element, TextRange rangeInElement) {
            super(element, rangeInElement, true);
        }

        @Override
        public @Nullable PsiElement resolve() {
            PsiFile file = myElement.getContainingFile();
            ExtendedGherkinLanguageService.ResolvedAnalysis analysis =
                    ExtendedGherkinLanguageService.getInstance(file.getProject()).analyze(file);
            Optional<StepMatcher.Match> matched = analysis.language().matchedStepAt(
                    analysis.tree(), myElement.getTextRange().getStartOffset());
            return matched.map(m -> analysis.stepResolver().apply(m.stepType().id())).orElse(null);
        }
    }

    private static final class OutlineColumnReference extends PsiReferenceBase<ExtendedGherkinStepElement> {

        private final int documentOffset;
        private final String columnName;

        private OutlineColumnReference(ExtendedGherkinStepElement element,
                                       TextRange rangeInElement,
                                       int documentOffset,
                                       String columnName) {
            super(element, rangeInElement, true);
            this.documentOffset = documentOffset;
            this.columnName = columnName;
        }

        @Override
        public @Nullable PsiElement resolve() {
            PsiFile file = myElement.getContainingFile();
            ExtendedGherkinLanguageService.ResolvedAnalysis analysis =
                    ExtendedGherkinLanguageService.getInstance(file.getProject()).analyze(file);
            Optional<SyntaxNode> outline = ScenarioOutlines.at(analysis.tree(), documentOffset);
            if (outline.isEmpty()) {
                return null;
            }
            List<ScenarioOutlines.Column> columns = ScenarioOutlines.columns(analysis.tree(), outline.get(), columnName);
            if (columns.isEmpty()) {
                return null;
            }
            return file.findElementAt(columns.get(0).offset());
        }
    }

    private static final class TagReferenceProvider extends PsiReferenceProvider {

        @Override
        public PsiReference @NotNull [] getReferencesByElement(@NotNull PsiElement element,
                                                               @NotNull ProcessingContext context) {
            if (!(element instanceof ExtendedGherkinTagElement tagElement)) {
                return PsiReference.EMPTY_ARRAY;
            }
            ASTNode tagToken = tagElement.getNode().findChildByType(ExtendedGherkinTokenTypes.tokenType(TokenKind.TAG));
            if (tagToken == null || tagToken.getTextLength() <= 1) {
                return PsiReference.EMPTY_ARRAY;
            }
            TextRange relativeRange = tagToken.getTextRange().shiftLeft(tagElement.getTextRange().getStartOffset());
            String tagName = tagToken.getText().substring(1);
            return new PsiReference[]{new TagDeclarationReference(tagElement, relativeRange, tagName)};
        }
    }

    private static final class TagDeclarationReference extends PsiReferenceBase.Poly<ExtendedGherkinTagElement> {

        private final String tagName;

        private TagDeclarationReference(ExtendedGherkinTagElement element, TextRange rangeInElement, String tagName) {
            super(element, rangeInElement, true);
            this.tagName = tagName;
        }

        @Override
        public ResolveResult @NotNull [] multiResolve(boolean incompleteCode) {
            PsiFile file = myElement.getContainingFile();
            ExtendedGherkinLanguageService.ResolvedAnalysis analysis =
                    ExtendedGherkinLanguageService.getInstance(file.getProject()).analyze(file);
            List<ResolveResult> resolved = new ArrayList<>();
            for (TagType tagType : analysis.language().tagTypes(tagName)) {
                PsiElement target = analysis.tagResolver().apply(tagType.id());
                if (target != null) {
                    resolved.add(new PsiElementResolveResult(target));
                }
            }
            return resolved.toArray(ResolveResult.EMPTY_ARRAY);
        }

        @Override
        public @Nullable PsiElement handleElementRename(@NotNull String newElementName) {
            ASTNode tagToken = myElement.getNode().findChildByType(
                    ExtendedGherkinTokenTypes.tokenType(TokenKind.TAG));
            if (tagToken != null) {
                PsiFile file = myElement.getContainingFile();
                Document doc = file != null
                        ? PsiDocumentManager.getInstance(myElement.getProject()).getDocument(file)
                        : null;
                if (doc != null) {
                    TextRange range = tagToken.getTextRange();
                    doc.replaceString(range.getStartOffset(), range.getEndOffset(), "@" + newElementName);
                }
            }
            return myElement;
        }
    }
}
