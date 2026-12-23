package io.github.pickleflow.gherkin.parser;

import io.github.pickleflow.gherkin.model.Feature;
import io.github.pickleflow.gherkin.api.GherkinSyntaxException;
import io.github.pickleflow.gherkin.model.dialect.GherkinDialect;
import io.github.pickleflow.gherkin.model.dialect.GherkinDialects;
import io.github.pickleflow.gherkin.syntax.GherkinLexer;
import io.github.pickleflow.gherkin.syntax.GherkinSyntaxParser;
import io.github.pickleflow.gherkin.syntax.Diagnostic;
import io.github.pickleflow.gherkin.syntax.SyntaxTree;
import io.github.pickleflow.gherkin.syntax.TokenKind;
import org.jspecify.annotations.Nullable;

import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.function.Predicate;

/**
 * Reads Extended Gherkin text into {@link Feature}s.
 *
 * <p>A file may hold several features, and switch dialect with a {@code # language:} header before any of them;
 * English is the default and the only built-in dialect; others are given in the {@link GherkinDialects}. Tags follow the
 * annotation-like syntax of {@link io.github.pickleflow.gherkin.tag.TagSyntax}. Comments are kept, so
 * {@link io.github.pickleflow.gherkin.writer.GherkinWriter} prints a file back as it was read. The text is read into a
 * {@link SyntaxTree} by {@link GherkinSyntaxParser}, which editors use too; when it has errors, one
 * {@link GherkinSyntaxException} is thrown holding all of them ({@link GherkinSyntaxException#issues()}), its message
 * and line those of the first.
 * Parsers are immutable and thread-safe.</p>
 *
 * @since 0.1.0
 */
public final class GherkinParser {

    private final GherkinSyntaxParser syntax;

    /**
     * A parser of English features.
     */
    public GherkinParser() {
        this(GherkinDialects.standard());
    }

    /**
     * @param dialects the dialects a {@code # language:} header may name
     */
    public GherkinParser(GherkinDialects dialects) {
        this.syntax = new GherkinSyntaxParser(Objects.requireNonNull(dialects, "dialects"));
    }

    /**
     * Which lines read back as description text in {@code dialect}, rather than as something else: a comment
     * ({@code #}), tags ({@code @}), a table row ({@code |}), a DocString ({@code """} or {@code ```}), a header
     * ({@code Scenario:}) or a step ({@code Given ...}). Writers use it to refuse descriptions they cannot write.
     *
     * @param dialect the dialect the text is in
     * @return whether a line, of any indentation, reads as description text; a blank line does
     */
    public static Predicate<String> descriptionLines(GherkinDialect dialect) {
        GherkinDialects dialects = GherkinDialects.of(Objects.requireNonNull(dialect, "dialect"));
        return line -> {
            if (line.isBlank()) {
                return true;
            }
            GherkinLexer lexer = new GherkinLexer(dialects, dialect);
            lexer.start(line);
            while (lexer.tokenKind() == TokenKind.WHITESPACE) {
                lexer.advance();
            }
            return lexer.tokenKind() == TokenKind.TEXT;
        };
    }

    /**
     * @param text Gherkin text
     * @return its features, in order
     * @throws GherkinSyntaxException if the text is not valid Gherkin, with every problem of it
     */
    public List<Feature> read(String text) {
        return read(text, null);
    }

    /**
     * @param text   Gherkin text
     * @param source where it was read from, recorded in the features and errors; {@code null} if unknown
     * @return its features, in order
     * @throws GherkinSyntaxException if the text is not valid Gherkin, with every problem of it
     */
    public List<Feature> read(String text, @Nullable URI source) {
        return features(syntax.parse(Objects.requireNonNull(text, "text")), source);
    }

    /**
     * Assembles the features of a tree already parsed, such as one a tool parsed to report diagnostics: the model then
     * comes from the very parse those diagnostics were reported on, in the dialects it was parsed in.
     *
     * @param tree   the tree of Gherkin text, as {@link GherkinSyntaxParser} or a language over it parses it
     * @param source where the text was read from, recorded in the features and errors; {@code null} if unknown
     * @return its features, in order
     * @throws GherkinSyntaxException if the tree has syntax errors, with every one of them
     */
    public static List<Feature> features(SyntaxTree tree, @Nullable URI source) {
        Objects.requireNonNull(tree, "tree");
        if (!tree.errors().isEmpty()) {
            List<GherkinSyntaxException.Issue> issues = new ArrayList<>();
            for (Diagnostic error : tree.errors()) {
                issues.add(new GherkinSyntaxException.Issue(error.problem().name(), tree.line(error.offset()),
                        tree.column(error.offset()), error.message()));
            }
            throw new GherkinSyntaxException(source, issues);
        }
        return new GherkinAssembler(source, tree).features();
    }

    /**
     * @param input  UTF-8 Gherkin text, read to its end but not closed
     * @param source where it was read from; {@code null} if unknown
     * @return its features, in order
     * @throws IOException            if it cannot be read
     * @throws GherkinSyntaxException if the text is not valid Gherkin, with every problem of it
     */
    public List<Feature> read(InputStream input, @Nullable URI source) throws IOException {
        return read(new String(input.readAllBytes(), StandardCharsets.UTF_8), source);
    }

    /**
     * @param file a UTF-8 {@code .feature} file, whose URI becomes the features' source
     * @return its features, in order
     * @throws IOException            if it cannot be read
     * @throws GherkinSyntaxException if the text is not valid Gherkin, with every problem of it
     */
    public List<Feature> read(Path file) throws IOException {
        return read(Files.readString(file, StandardCharsets.UTF_8), file.toUri());
    }
}
