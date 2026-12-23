package io.github.pickleflow.gherkin.syntax;

import io.github.pickleflow.gherkin.model.dialect.GherkinDialect;

/**
 * Receives a syntax tree as {@link GherkinSyntaxParser} reads tokens, opens and closes nodes, resolves feature
 * headers, and finalizes syntax diagnostics.
 *
 * <p>Lifecycle invariants upheld by every parse:</p>
 * <ul>
 *   <li>Every parse starts with {@link #open(NodeKind) open(NodeKind.FILE)} and ends with its matching
 *       {@link #close()}.</li>
 *   <li>Every character of the input text is emitted exactly once through {@link #token(SyntaxToken)} in contiguous,
 *       strictly increasing offset order spanning {@code [0 .. text.length())} (zero tokens for empty input).</li>
 *   <li>Every {@link #open(NodeKind)} and {@link #openAt(int, NodeKind)} is matched by a {@link #close()} in strict
 *       LIFO order.</li>
 *   <li>Every {@link #mark()} is paired with exactly one {@link #openAt(int, NodeKind)} or {@link #drop(int)} in
 *       strict LIFO order at the same open-node depth (after any child nodes opened since {@code mark()} have
 *       closed). Slice-based builders may keep the default no-op {@link #drop(int)}; marker-based builders (such as an
 *       IDE {@code PsiBuilder}) drop the speculative marker there.</li>
 *   <li>{@link #featureHeader(GherkinDialect, boolean)} is called immediately after {@link #openAt(int, NodeKind)
 *       openAt(mark, NodeKind.FEATURE)} for each {@link NodeKind#FEATURE} node.</li>
 *   <li>{@link #diagnostic(Diagnostic)} delivers finalized syntax diagnostics (after tag-block error consolidation) in
 *       non-decreasing offset order, immediately before {@link NodeKind#FILE} closes.</li>
 * </ul>
 *
 * @since 0.1.0
 */
public interface TreeSink {

    /**
     * Opens a new node as the next child of the currently open node.
     *
     * @param kind what the node is
     */
    void open(NodeKind kind);

    /**
     * Marks a speculative child position inside the currently open node, to be completed later by
     * {@link #openAt(int, NodeKind)} or released by {@link #drop(int)}.
     *
     * @return an opaque handle for {@link #openAt(int, NodeKind)} and {@link #drop(int)}
     */
    int mark();

    /**
     * Wraps the elements emitted under the currently open node since {@code mark} into a newly opened node of
     * {@code kind}.
     *
     * @param mark a handle returned by {@link #mark()} at the current open-node depth
     * @param kind what the node is
     */
    void openAt(int mark, NodeKind kind);

    /**
     * Releases an unused speculative {@code mark} at the current open-node depth without wrapping its children.
     *
     * @param mark a handle returned by {@link #mark()} at the current open-node depth
     */
    default void drop(int mark) {}

    /**
     * Closes the most recently opened node.
     */
    void close();

    /**
     * Emits the next contiguous token of the input text under the currently open node.
     *
     * @param token the token
     */
    void token(SyntaxToken token);

    /**
     * Records the dialect and Extended Gherkin mode resolved for the currently open {@link NodeKind#FEATURE} node.
     *
     * @param dialect  the feature's dialect
     * @param extended whether the feature is in Extended Gherkin
     */
    default void featureHeader(GherkinDialect dialect, boolean extended) {}

    /**
     * Receives a finalized syntax diagnostic in non-decreasing offset order before {@link NodeKind#FILE} closes.
     *
     * @param diagnostic the syntax diagnostic
     */
    default void diagnostic(Diagnostic diagnostic) {}
}
