package io.github.pickleflow.editor.intellij.gherkin;

import com.intellij.lang.ASTNode;
import com.intellij.psi.impl.source.tree.LeafPsiElement;
import com.intellij.psi.tree.IElementType;
import com.intellij.psi.tree.IFileElementType;
import com.intellij.psi.tree.ILeafElementType;
import io.github.pickleflow.editor.intellij.gherkin.psi.ExtendedGherkinCellElement;
import io.github.pickleflow.editor.intellij.gherkin.psi.ExtendedGherkinColumnElement;
import io.github.pickleflow.editor.intellij.gherkin.psi.ExtendedGherkinReferenceLeaf;
import io.github.pickleflow.gherkin.syntax.NodeKind;
import io.github.pickleflow.gherkin.syntax.TokenKind;

import java.util.EnumMap;
import java.util.Objects;
import java.util.function.BiFunction;

/**
 * 1-to-1 IntelliJ {@link IElementType} table for {@link TokenKind} lexer tokens and {@link NodeKind} AST nodes.
 */
public final class ExtendedGherkinTokenTypes {

    public static final IFileElementType FILE =
            new IFileElementType("EXTENDED_GHERKIN_FILE", ExtendedGherkinLanguage.INSTANCE);

    /**
     * A cell of an Examples table's header, which declares a column: the parser gives it this type in place of the
     * lexer's {@link TokenKind#CELL}, which it is highlighted as.
     */
    public static final IElementType COLUMN = new LeafType("COLUMN", ExtendedGherkinColumnElement::new);

    private static final EnumMap<TokenKind, IElementType> TOKENS = new EnumMap<>(TokenKind.class);
    private static final EnumMap<NodeKind, IElementType> NODES = new EnumMap<>(NodeKind.class);

    static {
        for (TokenKind kind : TokenKind.values()) {
            TOKENS.put(kind, switch (kind) {
                case NAME -> new LeafType(kind.name(), ExtendedGherkinReferenceLeaf::new);
                case CELL -> new LeafType(kind.name(), ExtendedGherkinCellElement::new);
                default -> new IElementType(kind.name(), ExtendedGherkinLanguage.INSTANCE);
            });
        }
        for (NodeKind kind : NodeKind.values()) {
            NODES.put(kind, new IElementType("NODE_" + kind.name(), ExtendedGherkinLanguage.INSTANCE));
        }
    }

    private ExtendedGherkinTokenTypes() {}

    /** A token whose PSI may refer to something, such as a scenario's name or a table cell. */
    private static final class LeafType extends IElementType implements ILeafElementType {

        private final BiFunction<IElementType, CharSequence, LeafPsiElement> factory;

        LeafType(String name, BiFunction<IElementType, CharSequence, LeafPsiElement> factory) {
            super(name, ExtendedGherkinLanguage.INSTANCE);
            this.factory = factory;
        }

        @Override
        public ASTNode createLeafNode(CharSequence leafText) {
            return factory.apply(this, leafText);
        }
    }

    public static IElementType tokenType(TokenKind kind) {
        return Objects.requireNonNull(TOKENS.get(kind), "every token kind has a type");
    }

    public static IElementType nodeType(NodeKind kind) {
        return Objects.requireNonNull(NODES.get(kind), "every node kind has a type");
    }
}
