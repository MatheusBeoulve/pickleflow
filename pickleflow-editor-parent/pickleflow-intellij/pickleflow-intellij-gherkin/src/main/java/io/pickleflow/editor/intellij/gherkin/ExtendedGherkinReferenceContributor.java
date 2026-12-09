package io.pickleflow.editor.intellij.gherkin;

import com.intellij.lang.ASTNode;
import com.intellij.openapi.util.TextRange;
import com.intellij.patterns.PlatformPatterns;
import com.intellij.psi.PsiElement;
import com.intellij.psi.PsiElementResolveResult;
import com.intellij.psi.PsiFile;
import com.intellij.psi.PsiManager;
import com.intellij.psi.PsiNamedElement;
import com.intellij.psi.PsiReference;
import com.intellij.psi.PsiReferenceBase;
import com.intellij.psi.PsiReferenceContributor;
import com.intellij.psi.PsiReferenceProvider;
import com.intellij.psi.PsiReferenceRegistrar;
import com.intellij.psi.ResolveResult;
import com.intellij.util.IncorrectOperationException;
import com.intellij.util.ProcessingContext;
import io.pickleflow.editor.intellij.gherkin.psi.ExtendedGherkinFile;
import io.pickleflow.editor.intellij.gherkin.psi.ExtendedGherkinStepElement;
import io.pickleflow.editor.intellij.gherkin.psi.ExtendedGherkinTagElement;
import io.pickleflow.gherkin.model.step.StepMatcher;
import io.pickleflow.gherkin.model.tag.TagType;
import io.pickleflow.gherkin.syntax.NodeKind;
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
 * Registers soft references on Extended Gherkin steps (to host step definitions), {@code <column>} outline parameters
 * (to Examples header cells), {@code @Meta} tags (to tag annotation types), and a tag's attribute names (to their
 * declarations).
 *
 * <p>Renaming a declaration renames what refers to it as the glue then reads it: a tag takes its type's new name
 * unless it is still written by one of the type's names (an explicit name, an alias), and an attribute takes its
 * declaration's new name. A step's text is no name, so renaming its definition leaves it as it is.</p>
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

    private static ExtendedGherkinLanguageService.ResolvedAnalysis analysis(PsiElement element) {
        PsiFile file = element.getContainingFile();
        return ExtendedGherkinLanguageService.getInstance(file.getProject()).analyze(file);
    }

    private static final class StepReferenceProvider extends PsiReferenceProvider {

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
                refs.add(new StepDefinitionReference(stepElement, stepTextNode.getTextRange().shiftLeft(stepStart)));
            }

            ExtendedGherkinLanguageService.ResolvedAnalysis analysis = analysis(stepElement);
            for (OutlineParameter parameter : analysis.language().parameters(analysis.tree())) {
                if (parameter.offset() >= stepStart && parameter.end() <= stepEnd) {
                    TextRange range = TextRange.create(parameter.offset() - stepStart, parameter.end() - stepStart);
                    refs.add(new OutlineColumnReference(stepElement, range, parameter.offset(), parameter.name()));
                }
            }
            return refs.toArray(PsiReference.EMPTY_ARRAY);
        }
    }

    /** A step's text, referring to the definition it matches. */
    private static final class StepDefinitionReference extends PsiReferenceBase<ExtendedGherkinStepElement> {

        private StepDefinitionReference(ExtendedGherkinStepElement element, TextRange rangeInElement) {
            super(element, rangeInElement, true);
        }

        @Override
        public @Nullable PsiElement resolve() {
            ExtendedGherkinLanguageService.ResolvedAnalysis analysis = analysis(myElement);
            Optional<StepMatcher.Match> matched = analysis.language().matchedStepAt(
                    analysis.tree(), myElement.getTextRange().getStartOffset());
            return matched.map(m -> analysis.stepResolver().apply(m.stepType().id())).orElse(null);
        }

        /** The definition's name is not the step's text, which matches its pattern still. */
        @Override
        public PsiElement handleElementRename(@NotNull String newElementName) {
            return myElement;
        }

        @Override
        public PsiElement bindToElement(@NotNull PsiElement element) {
            return myElement;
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
            ExtendedGherkinLanguageService.ResolvedAnalysis analysis = analysis(myElement);
            Optional<SyntaxNode> outline = ScenarioOutlines.at(analysis.tree(), documentOffset);
            if (outline.isEmpty()) {
                return null;
            }
            List<ScenarioOutlines.Column> columns = ScenarioOutlines.columns(analysis.tree(), outline.get(), columnName);
            return columns.isEmpty() ? null : myElement.getContainingFile().findElementAt(columns.get(0).offset());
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
            int tagStart = tagElement.getTextRange().getStartOffset();
            String tagName = tagToken.getText().substring(1);
            List<PsiReference> refs = new ArrayList<>();
            // the name without its '@', which renaming replaces
            TextRange nameRange = TextRange.create(tagToken.getStartOffset() + 1, tagToken.getTextRange().getEndOffset())
                    .shiftLeft(tagStart);
            refs.add(new TagDeclarationReference(tagElement, nameRange, tagName));

            ASTNode arguments = tagElement.getNode().findChildByType(
                    ExtendedGherkinTokenTypes.nodeType(NodeKind.ARGUMENTS));
            if (arguments != null) {
                for (ASTNode attribute : arguments.getChildren(null)) {
                    if (!attribute.getElementType().equals(ExtendedGherkinTokenTypes.nodeType(NodeKind.ATTRIBUTE))
                            || attribute.findChildByType(ExtendedGherkinTokenTypes.tokenType(TokenKind.EQUALS)) == null) {
                        continue;
                    }
                    ASTNode key = attribute.findChildByType(ExtendedGherkinTokenTypes.tokenType(TokenKind.WORD));
                    if (key != null && key.getTextLength() > 0) {
                        refs.add(new TagAttributeReference(tagElement, key.getTextRange().shiftLeft(tagStart), tagName,
                                key.getText()));
                    }
                }
            }
            return refs.toArray(PsiReference.EMPTY_ARRAY);
        }
    }

    /** A tag's name, referring to the {@code @Meta} types it names. */
    private static final class TagDeclarationReference extends PsiReferenceBase.Poly<ExtendedGherkinTagElement> {

        private final String tagName;

        private TagDeclarationReference(ExtendedGherkinTagElement element, TextRange rangeInElement, String tagName) {
            super(element, rangeInElement, true);
            this.tagName = tagName;
        }

        @Override
        public ResolveResult @NotNull [] multiResolve(boolean incompleteCode) {
            ExtendedGherkinLanguageService.ResolvedAnalysis analysis = analysis(myElement);
            List<ResolveResult> resolved = new ArrayList<>();
            for (TagType tagType : analysis.language().tagTypes(tagName)) {
                PsiElement target = analysis.tagResolver().apply(tagType.id());
                if (target != null) {
                    resolved.add(new PsiElementResolveResult(target));
                }
            }
            return resolved.toArray(ResolveResult.EMPTY_ARRAY);
        }

        /**
         * The declaration is about to be named {@code newElementName}: the tag follows when it is written by the
         * declaration's own name, which is what names a tag type without an explicit one.
         */
        @Override
        public PsiElement handleElementRename(@NotNull String newElementName) {
            for (ResolveResult result : multiResolve(false)) {
                if (result.getElement() instanceof PsiNamedElement named && tagName.equals(named.getName())) {
                    return super.handleElementRename(newElementName);
                }
            }
            return myElement;
        }

        /**
         * The declaration {@code element} has changed, such as been renamed: the tag is written by the name its type
         * now has, unless it still names that type, such as by an explicit name or an alias.
         */
        @Override
        public PsiElement bindToElement(@NotNull PsiElement element) {
            ExtendedGherkinLanguageService.ResolvedAnalysis analysis = analysis(myElement);
            PsiManager manager = myElement.getManager();
            for (TagType named : analysis.language().tagTypes(tagName)) {
                if (manager.areElementsEquivalent(analysis.tagResolver().apply(named.id()), element)) {
                    return myElement;
                }
            }
            for (TagType declared : analysis.language().tagTypes()) {
                if (manager.areElementsEquivalent(analysis.tagResolver().apply(declared.id()), element)) {
                    return super.handleElementRename(declared.name());
                }
            }
            throw new IncorrectOperationException("No tag type is declared by " + element);
        }
    }

    /** An attribute's name in a tag, referring to its declaration in the tag's {@code @Meta} type. */
    private static final class TagAttributeReference extends PsiReferenceBase<ExtendedGherkinTagElement> {

        private final String tagName;
        private final String attribute;

        private TagAttributeReference(ExtendedGherkinTagElement element, TextRange rangeInElement, String tagName,
                                      String attribute) {
            super(element, rangeInElement, true);
            this.tagName = tagName;
            this.attribute = attribute;
        }

        @Override
        public @Nullable PsiElement resolve() {
            ExtendedGherkinLanguageService.ResolvedAnalysis analysis = analysis(myElement);
            for (TagType tagType : analysis.language().tagTypes(tagName)) {
                PsiElement target = analysis.attributeResolver().apply(tagType.id(), attribute);
                if (target != null) {
                    return target;
                }
            }
            return null;
        }

        @Override
        public PsiElement bindToElement(@NotNull PsiElement element) {
            if (element instanceof PsiNamedElement named && named.getName() != null) {
                return handleElementRename(named.getName());
            }
            throw new IncorrectOperationException("An attribute is named by a named element, not by " + element);
        }
    }
}
