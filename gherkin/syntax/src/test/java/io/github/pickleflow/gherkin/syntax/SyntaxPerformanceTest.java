package io.github.pickleflow.gherkin.syntax;

import io.github.pickleflow.gherkin.syntax.tag.TagContext;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Guards the performance improvements of step 3 with generous build-time thresholds (using warmup and median over
 * multiple batches to resist GC jitter). See {@link SyntaxBenchmark} for exact timing and memory numbers.
 */
class SyntaxPerformanceTest {

    @Test
    void editorOperationsOnOneThousandLinesStayFast() {
        String text = SyntaxBenchmark.featureFile(5, 19);
        GherkinLanguage language = SyntaxBenchmark.benchmarkLanguage();
        GherkinSyntaxParser parser = new GherkinSyntaxParser(language.dialects());
        GherkinLexer lexer = new GherkinLexer(language.dialects());
        int tagOffset = text.indexOf("@Retry(") + 8;
        int stepOffset = text.indexOf("cart for");

        SyntaxTree tree = warmup(text, language, parser, lexer, tagOffset, stepOffset);
        assertThat(tree.lineCount()).isGreaterThanOrEqualTo(1000);
        assertThat(language.diagnostics(tree)).isEmpty();

        double lexMs = SyntaxBenchmark.medianMs(100, () -> {
            long count = 0;
            lexer.start(text);
            while (lexer.tokenKind() != null) {
                count++;
                lexer.advance();
            }
            return count;
        });
        double parseMs = SyntaxBenchmark.medianMs(100, () -> parser.parse(text).lineCount());
        double diagnosticsMs = SyntaxBenchmark.medianMs(100, () -> {
            SyntaxTree parsed = language.parse(text);
            return language.diagnostics(parsed).size();
        });
        double highlightsMs = SyntaxBenchmark.medianMs(100, () -> {
            SyntaxTree parsed = language.parse(text);
            return language.highlights(parsed).size();
        });
        double outlineMs = SyntaxBenchmark.medianMs(100, () -> DocumentOutline.folds(tree).size()
                + DocumentOutline.symbols(tree).size() + DocumentOutline.runTargets(tree).size());
        double indentAllMs = SyntaxBenchmark.medianMs(50, () -> {
            long sum = 0;
            for (int line = 1; line <= tree.lineCount(); line++) {
                sum += Indentation.of(tree, line);
            }
            return sum;
        });
        double cursorMs = SyntaxBenchmark.medianMs(500, () -> {
            SyntaxToken token = tree.tokenAt(tagOffset);
            return (long) (token != null ? token.end() : 0)
                    + (TagContext.at(tree, tagOffset).isPresent() ? 1 : 0)
                    + (ScenarioOutlines.at(tree, stepOffset).isPresent() ? 1 : 0)
                    + Indentation.of(tree, tree.lineCount() / 2)
                    + Indentation.after(tree, tree.lineCount() / 2);
        });

        // Generous bounds: CI machines under load can run several times slower than a developer laptop.
        assertThat(lexMs).as("lex 1k lines (ms)").isLessThan(15.0);
        assertThat(parseMs).as("parse 1k lines (ms)").isLessThan(15.0);
        assertThat(diagnosticsMs).as("parse + diagnostics 1k lines (ms)").isLessThan(24.0);
        assertThat(highlightsMs).as("parse + highlights 1k lines (ms)").isLessThan(24.0);
        assertThat(outlineMs).as("document outline 1k lines (ms)").isLessThan(9.0);
        assertThat(indentAllMs).as("indentation of all 1k lines (ms)").isLessThan(15.0);
        assertThat(cursorMs).as("cursor lookup + tag/outline context + indentation (ms)").isLessThan(3.0);
    }

    @Test
    void binarySearchPositionLookupsStayLogarithmicOnSingleLargeFeature() {
        String text = SyntaxBenchmark.featureFile(1, 960);
        GherkinSyntaxParser parser = new GherkinSyntaxParser(SyntaxBenchmark.benchmarkLanguage().dialects());
        SyntaxTree tree = parser.parse(text);
        assertThat(tree.lineCount()).isGreaterThanOrEqualTo(9900);

        // Warmup
        for (int i = 0; i < 10; i++) {
            for (int o = 0; o < text.length(); o += 50) {
                tree.tokenAt(o);
            }
            for (int line = 1; line <= tree.lineCount(); line++) {
                Indentation.of(tree, line);
            }
        }

        double lookup50Ms = SyntaxBenchmark.medianMs(10, () -> {
            long sum = 0;
            for (int o = 0; o < text.length(); o += 50) {
                SyntaxToken token = tree.tokenAt(o);
                if (token != null) {
                    sum += token.end();
                }
            }
            return sum;
        });
        double indentAllMs = SyntaxBenchmark.medianMs(10, () -> {
            long sum = 0;
            for (int line = 1; line <= tree.lineCount(); line++) {
                sum += Indentation.of(tree, line);
            }
            return sum;
        });

        assertThat(lookup50Ms).as("tokenAt every 50 chars across 10k-line single feature (ms)").isLessThan(30.0);
        assertThat(indentAllMs).as("indentation of all 10k lines under one feature (ms)").isLessThan(45.0);
    }

    @Test
    void tagLinesBeforeAPendingExtendedFlagAreReadOnce() {
        GherkinSyntaxParser parser = new GherkinSyntaxParser(SyntaxBenchmark.benchmarkLanguage().dialects());
        String few = "# extended: true\n" + "@T(1)\n".repeat(2_000) + "Feature: F\n";
        String many = "# extended: true\n" + "@T(1)\n".repeat(16_000) + "Feature: F\n";
        for (int i = 0; i < 5; i++) {
            parser.parse(few);
            parser.parse(many);
        }
        assertThat(parser.parse(many).errors()).isEmpty();

        double fewMs = SyntaxBenchmark.medianMs(5, () -> parser.parse(few).lineCount());
        double manyMs = SyntaxBenchmark.medianMs(5, () -> parser.parse(many).lineCount());

        assertThat(manyMs).as("8 times the tag lines (%.1f ms) against %.1f ms: linear is 8 times, reading ahead from "
                + "each line 64 times", manyMs, fewMs).isLessThan(Math.max(24 * fewMs, 50.0));
    }

    private static SyntaxTree warmup(String text, GherkinLanguage language, GherkinSyntaxParser parser,
                                     GherkinLexer lexer, int tagOffset, int stepOffset) {
        SyntaxTree tree = parser.parse(text);
        for (int i = 0; i < 30; i++) {
            lexer.start(text);
            while (lexer.tokenKind() != null) {
                lexer.advance();
            }
            tree = language.parse(text);
            language.diagnostics(tree);
            language.highlights(tree);
            DocumentOutline.folds(tree);
            DocumentOutline.symbols(tree);
            DocumentOutline.runTargets(tree);
            Indentation.of(tree, 1 + (i % tree.lineCount()));
            Indentation.after(tree, 1 + (i % tree.lineCount()));
            tree.tokenAt(tagOffset);
            TagContext.at(tree, tagOffset);
            ScenarioOutlines.at(tree, stepOffset);
        }
        return tree;
    }
}
