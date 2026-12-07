package io.pickleflow.editor.intellij.gherkin;

import com.intellij.lexer.LexerBase;
import com.intellij.psi.tree.IElementType;
import io.pickleflow.gherkin.model.dialect.GherkinDialects;
import io.pickleflow.gherkin.syntax.GherkinLexer;
import io.pickleflow.gherkin.syntax.TokenKind;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

/**
 * Wraps {@link GherkinLexer} as an incremental IntelliJ {@link com.intellij.lexer.Lexer}, in the dialects of a project.
 */
public final class ExtendedGherkinLexerAdapter extends LexerBase {

    private final GherkinLexer delegate;

    /** A lexer of English, the only built-in dialect, as outside a project. */
    public ExtendedGherkinLexerAdapter() {
        this(GherkinDialects.standard());
    }

    /**
     * @param dialects the dialects a {@code # language:} header may name, such as a project's
     */
    public ExtendedGherkinLexerAdapter(@NotNull GherkinDialects dialects) {
        this.delegate = new GherkinLexer(dialects);
    }
    private CharSequence buffer = "";
    private int endOffset;

    @Override
    public void start(@NotNull CharSequence buffer, int startOffset, int endOffset, int initialState) {
        this.buffer = buffer;
        this.endOffset = endOffset;
        delegate.start(buffer, startOffset, endOffset, initialState);
    }

    @Override
    public int getState() {
        return delegate.tokenKind() != null ? delegate.state() : GherkinLexer.INITIAL_STATE;
    }

    @Override
    public @Nullable IElementType getTokenType() {
        TokenKind kind = delegate.tokenKind();
        return kind != null ? ExtendedGherkinTokenTypes.tokenType(kind) : null;
    }

    @Override
    public int getTokenStart() {
        return delegate.tokenStart();
    }

    @Override
    public int getTokenEnd() {
        return delegate.tokenEnd();
    }

    @Override
    public void advance() {
        delegate.advance();
    }

    @Override
    public @NotNull CharSequence getBufferSequence() {
        return buffer;
    }

    @Override
    public int getBufferEnd() {
        return endOffset;
    }
}
