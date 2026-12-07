package io.pickleflow.editor.intellij.gherkin;

import com.intellij.lang.ASTNode;
import com.intellij.lang.PsiBuilder;
import com.intellij.lang.PsiParser;
import com.intellij.psi.tree.IElementType;
import io.pickleflow.gherkin.syntax.SyntaxNode;
import io.pickleflow.gherkin.syntax.SyntaxTree;
import org.jetbrains.annotations.NotNull;

/**
 * Lossless IntelliJ {@link PsiParser} delegating grammar recovery to
 * {@link io.pickleflow.gherkin.syntax.GherkinSyntaxParser GherkinSyntaxParser} and mirroring its
 * exact {@link SyntaxNode} hierarchy over the {@link PsiBuilder} token stream.
 */
public final class ExtendedGherkinParser implements PsiParser {

    @Override
    public @NotNull ASTNode parse(@NotNull IElementType root, @NotNull PsiBuilder builder) {
        SyntaxTree tree = ExtendedGherkinLanguageService.parseSyntaxOnly(builder.getOriginalText(),
                builder.getProject());
        PsiBuilder.Marker rootMarker = builder.mark();
        emitChildren(builder, tree.root());
        while (!builder.eof()) {
            builder.advanceLexer();
        }
        rootMarker.done(root);
        return builder.getTreeBuilt();
    }

    private static void emitChildren(PsiBuilder builder, SyntaxNode parent) {
        for (SyntaxNode node : parent.nodes()) {
            while (!builder.eof() && builder.getCurrentOffset() < node.offset()) {
                builder.advanceLexer();
            }
            PsiBuilder.Marker marker = builder.mark();
            emitChildren(builder, node);
            while (!builder.eof() && builder.getCurrentOffset() < node.end()) {
                builder.advanceLexer();
            }
            marker.done(ExtendedGherkinTokenTypes.nodeType(node.kind()));
        }
    }
}
