package io.pickleflow.gherkin.syntax;

import io.pickleflow.gherkin.model.dialect.GherkinDialect;
import io.pickleflow.gherkin.model.dialect.GherkinDialects;
import org.jspecify.annotations.Nullable;

import java.util.Objects;

/**
 * Reads Gherkin text into a {@link SyntaxTree} that holds every character of it, and never fails: what is out of
 * place is kept in {@link NodeKind#ERROR} nodes, or where it is, and reported as {@link Diagnostic}s of a syntax
 * {@link Problem}. A text with no
 * errors is valid Gherkin.
 *
 * <p>The grammar, top-down: a file is features; a feature is tags, a header, a description, an optional background,
 * scenarios, then rules; a rule is the same without rules; a scenario is steps and then examples; a step takes one
 * DocString or one table. Tags precede the feature, rule, scenario or examples they belong to. Extended Gherkin tags
 * follow the annotation-like grammar:</p>
 *
 * <pre>
 * tags      := tag*                      (separated by whitespace, '#' starts a comment to the end of the line)
 * tag       := '@' name [ '(' arguments ')' ]
 * arguments := value [','] | pair (',' pair)* [',']
 * pair      := word '=' value
 * value     := string | number | true | false | word | object | '[' values ']'
 * object    := '{' [ arguments ] '}'
 * </pre>
 *
 * <p>Parsers are immutable and thread-safe.</p>
 *
 * @since 0.1.0
 */
public final class GherkinSyntaxParser {

    private final GherkinDialects dialects;
    private final GherkinDialect defaultDialect;
    private final @Nullable KeywordTable[] tables;

    /**
     * A parser of English features.
     */
    public GherkinSyntaxParser() {
        this(GherkinDialects.standard());
    }

    /**
     * @param dialects the dialects a {@code # language:} header may name
     */
    public GherkinSyntaxParser(GherkinDialects dialects) {
        this.dialects = Objects.requireNonNull(dialects, "dialects");
        this.defaultDialect = GherkinLexer.defaultDialectOf(dialects);
        this.tables = GherkinLexer.buildTables(dialects, defaultDialect);
    }

    /**
     * @param text Gherkin text
     * @return its tree
     */
    public SyntaxTree parse(CharSequence text) {
        String source = Objects.requireNonNull(text, "text").toString();
        TreeBuilder builder = new TreeBuilder();
        new GherkinGrammar(source, dialects, defaultDialect, tables, false, builder).file();
        return builder.build(source);
    }

    /**
     * Parses {@code text} directly into {@code sink} without allocating a {@link SyntaxTree}.
     *
     * @param text Gherkin text
     * @param sink the sink receiving syntax nodes, tokens, feature headers, and syntax diagnostics
     */
    public void parse(CharSequence text, TreeSink sink) {
        Objects.requireNonNull(text, "text");
        Objects.requireNonNull(sink, "sink");
        new GherkinGrammar(text.toString(), dialects, defaultDialect, tables, false, sink).file();
    }

    /**
     * Reads text that is only Extended Gherkin tags and comments, such as {@code @Retry(maxAttempts = 3)}, into a
     * tree whose file holds one {@link NodeKind#TAGS} node (none when there is no tag).
     *
     * @param text tags, possibly over several lines
     * @return its tree
     */
    public SyntaxTree parseTags(CharSequence text) {
        String source = Objects.requireNonNull(text, "text").toString();
        TreeBuilder builder = new TreeBuilder();
        new GherkinGrammar(source, dialects, defaultDialect, tables, true, builder).tagText();
        return builder.build(source);
    }

    /**
     * Reads text that is only Extended Gherkin tags and comments directly into {@code sink}.
     *
     * @param text tags, possibly over several lines
     * @param sink the sink receiving syntax nodes, tokens, and syntax diagnostics
     */
    public void parseTags(CharSequence text, TreeSink sink) {
        Objects.requireNonNull(text, "text");
        Objects.requireNonNull(sink, "sink");
        new GherkinGrammar(text.toString(), dialects, defaultDialect, tables, true, sink).tagText();
    }
}
