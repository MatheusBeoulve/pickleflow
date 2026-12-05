package io.pickleflow.editor.intellij.gherkin;

import com.intellij.psi.tree.IElementType;
import com.intellij.psi.tree.IFileElementType;
import io.pickleflow.gherkin.syntax.NodeKind;
import io.pickleflow.gherkin.syntax.TokenKind;
import org.jetbrains.annotations.NotNull;

import java.util.EnumMap;

/**
 * 1-to-1 IntelliJ {@link IElementType} table for {@link TokenKind} lexer tokens and {@link NodeKind} AST nodes.
 */
public final class ExtendedGherkinTokenTypes {

    public static final IFileElementType FILE =
            new IFileElementType("EXTENDED_GHERKIN_FILE", ExtendedGherkinLanguage.INSTANCE);

    private static final EnumMap<TokenKind, IElementType> TOKENS = new EnumMap<>(TokenKind.class);
    private static final EnumMap<NodeKind, IElementType> NODES = new EnumMap<>(NodeKind.class);

    static {
        for (TokenKind kind : TokenKind.values()) {
            TOKENS.put(kind, new IElementType(kind.name(), ExtendedGherkinLanguage.INSTANCE));
        }
        for (NodeKind kind : NodeKind.values()) {
            NODES.put(kind, new IElementType("NODE_" + kind.name(), ExtendedGherkinLanguage.INSTANCE));
        }
    }

    private ExtendedGherkinTokenTypes() {}

    public static @NotNull IElementType tokenType(@NotNull TokenKind kind) {
        return TOKENS.get(kind);
    }

    public static @NotNull IElementType nodeType(@NotNull NodeKind kind) {
        return NODES.get(kind);
    }
}
