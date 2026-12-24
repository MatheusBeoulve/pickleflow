package io.github.pickleflow.gherkin.syntax;

import io.github.pickleflow.gherkin.model.dialect.GherkinDialect;
import io.github.pickleflow.gherkin.model.dialect.GherkinDialects;
import org.jspecify.annotations.Nullable;

import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.Objects;
import java.util.Set;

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
     * The languages {@code text}'s {@code # language:} headers name, for a host to find their dialects before parsing,
     * as only English is built in. Every such comment counts, wherever it is: a code named in vain is only looked up.
     *
     * @param text Gherkin text
     * @return the codes named, in order, each once
     */
    public static Set<String> languages(CharSequence text) {
        Objects.requireNonNull(text, "text");
        Set<String> languages = new LinkedHashSet<>();
        int length = text.length();
        // a byte order mark opens the first line, as the lexer reads it
        int lineStart = length > 0 && text.charAt(0) == '\uFEFF' ? 1 : 0;
        while (lineStart < length) {
            int lineEnd = lineStart;
            while (lineEnd < length && text.charAt(lineEnd) != '\n' && text.charAt(lineEnd) != '\r') {
                lineEnd++;
            }
            int start = lineStart;
            int end = lineEnd;
            while (start < end && Character.isWhitespace(text.charAt(start))) {
                start++;
            }
            while (end > start && Character.isWhitespace(text.charAt(end - 1))) {
                end--;
            }
            String language = Directives.language(text, start, end);
            if (language != null) {
                languages.add(language);
            }
            lineStart = lineEnd + 1;
        }
        return Collections.unmodifiableSet(languages);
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
