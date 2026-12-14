package io.pickleflow.editor.intellij.gherkin;

import com.intellij.lang.ASTNode;
import com.intellij.openapi.util.TextRange;
import com.intellij.psi.PsiElement;
import com.intellij.psi.PsiElementResolveResult;
import com.intellij.psi.PsiManager;
import com.intellij.psi.PsiNamedElement;
import com.intellij.psi.PsiReference;
import com.intellij.psi.PsiReferenceBase;
import com.intellij.psi.PsiReferenceProvider;
import com.intellij.psi.ResolveResult;
import com.intellij.psi.tree.IElementType;
import com.intellij.util.IncorrectOperationException;
import com.intellij.util.ProcessingContext;
import io.pickleflow.editor.intellij.gherkin.psi.ExtendedGherkinTagElement;
import io.pickleflow.gherkin.model.tag.TagType;
import io.pickleflow.gherkin.syntax.NodeKind;
import io.pickleflow.gherkin.syntax.TokenKind;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;

/**
 * The references of a tag: its name to its {@code @Meta} types, its attributes' names to their declarations (an
 * object's through the attribute it is given to), and the constants it gives them to their declarations. Renaming a
 * declaration renames the tag's text as the glue then reads it: a tag takes its type's new name unless it is still
 * written by one of the type's names (an explicit name, an alias); an attribute or constant takes its new name.
 */
final class TagReferences {

    private TagReferences() {}

    static final class TagReferenceProvider extends PsiReferenceProvider {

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
                arguments(arguments, "", "value", null, (node, attribute, isKey) -> {
                    TextRange range = node.getTextRange().shiftLeft(tagStart);
                    if (isKey) {
                        refs.add(new TagAttributeReference(tagElement, range, tagName, attribute));
                    } else {
                        GherkinReferences.addIfResolved(refs, new AttributeValueReference(tagElement, range, tagName, attribute,
                                node.getText()));
                    }
                });
            }
            return refs.toArray(PsiReference.EMPTY_ARRAY);
        }

        /** What a tag's arguments name: an attribute, by its key, or a constant one is given. */
        private interface ArgumentWords {

            /**
             * @param word      the word
             * @param attribute the attribute's path from the tag, such as {@code mode} or {@code window.start}
             * @param isKey     whether the word is the attribute's key, else a constant given it
             */
            void accept(ASTNode word, String attribute, boolean isKey);
        }

        /**
         * Visits the words under {@code node} that name an attribute, such as {@code retries} in
         * {@code retries = 3}, or may be a constant given one, such as {@code FAST} in {@code mode = FAST} or in
         * {@code [FAST, FULL]}. An object's attributes are those of the type its attribute takes, so their path goes
         * through it: {@code window.start} in {@code window = {start = 1}}. An attribute written without a key is
         * {@code value}.
         *
         * @param prefix    the path of the attribute whose object {@code node} is in, {@code ""} for the tag's own
         * @param attribute the attribute a constant under {@code node} is given
         * @param key       the word naming {@code attribute}, which is no constant, or {@code null}
         */
        private static void arguments(ASTNode node, String prefix, String attribute, @Nullable ASTNode key,
                                      ArgumentWords words) {
            for (ASTNode child : node.getChildren(null)) {
                IElementType type = child.getElementType();
                if (type.equals(ExtendedGherkinTokenTypes.nodeType(NodeKind.TAG))) {
                    continue;
                }
                if (type.equals(ExtendedGherkinTokenTypes.nodeType(NodeKind.OBJECT))) {
                    arguments(child, attribute, attribute + ".value", null, words);
                } else if (type.equals(ExtendedGherkinTokenTypes.nodeType(NodeKind.ATTRIBUTE))) {
                    ASTNode named = child.findChildByType(ExtendedGherkinTokenTypes.tokenType(TokenKind.EQUALS)) != null
                            ? child.findChildByType(ExtendedGherkinTokenTypes.tokenType(TokenKind.WORD))
                            : null;
                    String name = named != null && named.getTextLength() > 0 ? named.getText() : "value";
                    String path = prefix.isEmpty() ? name : prefix + "." + name;
                    if (named != null && named.getTextLength() > 0) {
                        words.accept(named, path, true);
                    }
                    arguments(child, prefix, path, named, words);
                } else if (type.equals(ExtendedGherkinTokenTypes.tokenType(TokenKind.WORD))) {
                    if (!child.equals(key) && child.getTextLength() > 0) {
                        words.accept(child, attribute, false);
                    }
                } else {
                    arguments(child, prefix, attribute, key, words);
                }
            }
        }
    }

    /** A constant a tag gives one of its attributes, such as an enum constant, referring to its declaration. */
    static final class AttributeValueReference extends PsiReferenceBase<ExtendedGherkinTagElement> {

        private final String tagName;
        private final String attribute;
        private final String value;

        private AttributeValueReference(ExtendedGherkinTagElement element, TextRange rangeInElement, String tagName,
                                        String attribute, String value) {
            super(element, rangeInElement, true);
            this.tagName = tagName;
            this.attribute = attribute;
            this.value = value;
        }

        @Override
        public @Nullable PsiElement resolve() {
            ExtendedGherkinLanguageService.ResolvedAnalysis analysis = GherkinReferences.analysis(myElement);
            for (TagType tagType : analysis.language().tagTypes(tagName)) {
                PsiElement target = analysis.glue().attributeValueResolver().resolve(tagType.id(), attribute, value);
                if (target != null) {
                    return target;
                }
            }
            return null;
        }

        /** Renaming the constant renames it where tags give it. */
        @Override
        public PsiElement bindToElement(@NotNull PsiElement element) {
            if (element instanceof PsiNamedElement named && named.getName() != null) {
                return handleElementRename(named.getName());
            }
            throw new IncorrectOperationException("A constant is named by a named element, not by " + element);
        }
    }

    /** A tag's name, referring to the {@code @Meta} types it names. */
    static final class TagDeclarationReference extends PsiReferenceBase.Poly<ExtendedGherkinTagElement> {

        private final String tagName;

        private TagDeclarationReference(ExtendedGherkinTagElement element, TextRange rangeInElement, String tagName) {
            super(element, rangeInElement, true);
            this.tagName = tagName;
        }

        @Override
        public ResolveResult @NotNull [] multiResolve(boolean incompleteCode) {
            ExtendedGherkinLanguageService.ResolvedAnalysis analysis = GherkinReferences.analysis(myElement);
            List<ResolveResult> resolved = new ArrayList<>();
            for (TagType tagType : analysis.language().tagTypes(tagName)) {
                PsiElement target = analysis.glue().tagResolver().apply(tagType.id());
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
            ExtendedGherkinLanguageService.ResolvedAnalysis analysis = GherkinReferences.analysis(myElement);
            PsiManager manager = PsiManager.getInstance(myElement.getProject());
            for (TagType named : analysis.language().tagTypes(tagName)) {
                if (manager.areElementsEquivalent(analysis.glue().tagResolver().apply(named.id()), element)) {
                    return myElement;
                }
            }
            for (TagType declared : analysis.language().tagTypes()) {
                if (manager.areElementsEquivalent(analysis.glue().tagResolver().apply(declared.id()), element)) {
                    return super.handleElementRename(declared.name());
                }
            }
            throw new IncorrectOperationException("No tag type is declared by " + element);
        }
    }

    /** An attribute's name in a tag, referring to its declaration in the tag's {@code @Meta} type. */
    static final class TagAttributeReference extends PsiReferenceBase<ExtendedGherkinTagElement> {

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
            ExtendedGherkinLanguageService.ResolvedAnalysis analysis = GherkinReferences.analysis(myElement);
            for (TagType tagType : analysis.language().tagTypes(tagName)) {
                PsiElement target = analysis.glue().attributeResolver().apply(tagType.id(), attribute);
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
