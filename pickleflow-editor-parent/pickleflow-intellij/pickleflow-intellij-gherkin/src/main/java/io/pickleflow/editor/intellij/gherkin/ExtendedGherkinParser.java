package io.pickleflow.editor.intellij.gherkin;

import com.intellij.lang.ASTNode;
import com.intellij.lang.PsiBuilder;
import com.intellij.lang.PsiParser;
import com.intellij.lang.WhitespacesAndCommentsBinder;
import com.intellij.psi.tree.IElementType;
import io.pickleflow.gherkin.syntax.SyntaxNode;
import io.pickleflow.gherkin.syntax.SyntaxTree;
import org.jetbrains.annotations.NotNull;

import java.util.List;

/**
 * Lossless IntelliJ {@link PsiParser} delegating grammar recovery to
 * {@link io.pickleflow.gherkin.syntax.GherkinSyntaxParser GherkinSyntaxParser} and mirroring its
 * exact {@link SyntaxNode} hierarchy over the {@link PsiBuilder} token stream.
 *
 * <p>Comments are {@linkplain ExtendedGherkinParserDefinition#getCommentTokens() comment tokens}, which the builder
 * would bind outside a node at its edges whatever the syntax tree says; each node's edges are bound where its syntax
 * node's are instead, so every PSI node spans exactly its syntax node's range.</p>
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
            int startTokenOffset = builder.getCurrentOffset();
            emitChildren(builder, node);
            while (!builder.eof() && builder.getCurrentOffset() < node.end()) {
                builder.advanceLexer();
            }
            marker.done(ExtendedGherkinTokenTypes.nodeType(node.kind()));
            marker.setCustomEdgeTokenBinders(
                    new EdgeAt(node.offset(), startTokenOffset),
                    new EdgeAt(node.end(), builder.getCurrentOffset()));
        }
    }

    /**
     * Binds the comments between two tokens so that a node's edge is at {@code edge}.
     *
     * @param edge            where the edge is, between or around the comments
     * @param nextTokenOffset where the token after the comments starts
     */
    private record EdgeAt(int edge, int nextTokenOffset) implements WhitespacesAndCommentsBinder {

        @Override
        public int getEdgePosition(List<? extends IElementType> tokens, boolean atStreamEdge, TokenTextGetter getter) {
            int offset = nextTokenOffset;
            for (int i = tokens.size(); i > 0; i--) {
                if (offset <= edge) {
                    return i;
                }
                offset -= getter.get(i - 1).length();
            }
            return 0;
        }
    }
}
