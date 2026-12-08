package io.pickleflow.editor.intellij.gherkin;

import com.intellij.lang.ASTNode;
import com.intellij.lang.Language;
import com.intellij.psi.PsiElement;
import com.intellij.ui.breadcrumbs.BreadcrumbsProvider;
import io.pickleflow.editor.intellij.gherkin.psi.ExtendedGherkinElement;
import io.pickleflow.gherkin.syntax.NodeKind;
import io.pickleflow.gherkin.syntax.TokenKind;
import org.jetbrains.annotations.NotNull;

/**
 * Displays Feature &gt; Rule &gt; Scenario / Background / Examples breadcrumbs in the editor header.
 */
public final class ExtendedGherkinBreadcrumbsProvider implements BreadcrumbsProvider {

    private static final Language[] LANGUAGES = {ExtendedGherkinLanguage.INSTANCE};

    @Override
    public Language @NotNull [] getLanguages() {
        return LANGUAGES;
    }

    @Override
    public boolean acceptElement(@NotNull PsiElement element) {
        if (!(element instanceof ExtendedGherkinElement)) {
            return false;
        }
        NodeKind kind = nodeKind(element);
        return kind == NodeKind.FEATURE || kind == NodeKind.RULE || kind == NodeKind.BACKGROUND
                || kind == NodeKind.SCENARIO || kind == NodeKind.EXAMPLES;
    }

    @Override
    public @NotNull String getElementInfo(@NotNull PsiElement element) {
        ASTNode node = element.getNode();
        String kw = findHeaderKeyword(node);
        ASTNode nameNode = node.findChildByType(ExtendedGherkinTokenTypes.tokenType(TokenKind.NAME));
        String name = nameNode != null ? nameNode.getText().strip() : "";
        if (!kw.isEmpty() && !name.isEmpty()) {
            return kw + ": " + name;
        }
        if (!name.isEmpty()) {
            return name;
        }
        return kw.isEmpty() ? element.getText() : kw;
    }

    @Override
    public @NotNull String getElementTooltip(@NotNull PsiElement element) {
        return getElementInfo(element);
    }

    private static NodeKind nodeKind(PsiElement element) {
        var type = element.getNode().getElementType();
        for (NodeKind kind : NodeKind.values()) {
            if (type.equals(ExtendedGherkinTokenTypes.nodeType(kind))) {
                return kind;
            }
        }
        return NodeKind.FILE;
    }

    private static String findHeaderKeyword(ASTNode node) {
        for (TokenKind tokenKind : new TokenKind[]{
                TokenKind.FEATURE_KEYWORD,
                TokenKind.RULE_KEYWORD,
                TokenKind.BACKGROUND_KEYWORD,
                TokenKind.SCENARIO_KEYWORD,
                TokenKind.SCENARIO_OUTLINE_KEYWORD,
                TokenKind.EXAMPLES_KEYWORD
        }) {
            ASTNode child = node.findChildByType(ExtendedGherkinTokenTypes.tokenType(tokenKind));
            if (child != null) {
                return child.getText().strip();
            }
        }
        return "";
    }
}
