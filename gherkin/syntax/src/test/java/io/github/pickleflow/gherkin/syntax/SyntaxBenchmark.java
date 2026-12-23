package io.github.pickleflow.gherkin.syntax;

import io.github.pickleflow.gherkin.model.tag.AttributeType;
import io.github.pickleflow.gherkin.model.tag.MetaTarget;
import io.github.pickleflow.gherkin.model.tag.TagType;
import io.github.pickleflow.gherkin.syntax.tag.TagContext;

import java.time.Duration;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicLong;

import static io.github.pickleflow.gherkin.model.tag.AttributeType.Kind.INT;
import static io.github.pickleflow.gherkin.model.tag.AttributeType.Kind.STRING;
import static io.github.pickleflow.gherkin.model.testing.TagTypeBuilder.tagType;

/**
 * Benchmarks lexing, parsing, editor analyses, lookups and retained tree memory on 1,000-line and 10,000-line
 * feature files. Run directly via {@link #main(String[])}; Surefire skips this class because it does not end in
 * {@code Test}.
 */
public final class SyntaxBenchmark {

    private static final TagType EPIC = tagType("Epic")
            .targets(MetaTarget.FEATURE, MetaTarget.RULE)
            .attribute("value", AttributeType.of(STRING))
            .build();

    private static final TagType RETRY = tagType("Retry")
            .targets(MetaTarget.SCENARIO)
            .attribute("maxAttempts", AttributeType.of(INT), 3)
            .build();

    private static final AtomicLong SINK = new AtomicLong();

    private SyntaxBenchmark() {}

    static long sink() {
        return SINK.get();
    }

    static GherkinLanguage benchmarkLanguage() {
        return GherkinLanguage.builder()
                .dialects(TestDialects.all())
                .tagTypes(List.of(EPIC, RETRY))
                .build();
    }

    static String featureFile(int features, int scenariosPerFeature) {
        StringBuilder sb = new StringBuilder(features * scenariosPerFeature * 280);
        sb.append("# extended: true\n");
        for (int f = 0; f < features; f++) {
            sb.append("@Epic(\"Payments\")\n");
            sb.append("Feature: Feature ").append(f).append("\n");
            sb.append("  As a shopper\n");
            sb.append("  Background:\n");
            sb.append("    Given a session\n");
            for (int s = 0; s < scenariosPerFeature; s++) {
                sb.append("  @smoke @Retry(maxAttempts = 3)\n");
                sb.append("  Scenario Outline: Scenario ").append(f).append('_').append(s).append(" <kind>\n");
                sb.append("    Given a cart for \"Pays <kind>\" with <kind>\n");
                sb.append("      | sku | qty |\n");
                sb.append("      | A   | 1   |\n");
                sb.append("    When I pay\n");
                if (s % 10 == 0) {
                    sb.append("    And payload:\n");
                    sb.append("      ```json\n");
                    sb.append("      {\"x\": \"y\"}\n");
                    sb.append("      ```\n");
                }
                sb.append("    Then it succeeds\n");
                sb.append("    Examples:\n");
                sb.append("      | kind |\n");
                sb.append("      | card |\n");
            }
        }
        return sb.toString();
    }

    public static void main(String[] args) throws InterruptedException {
        GherkinLanguage language = benchmarkLanguage();
        GherkinSyntaxParser parser = new GherkinSyntaxParser(language.dialects());
        GherkinLexer lexer = new GherkinLexer(language.dialects());

        run("1k-multi", featureFile(5, 19), language, parser, lexer, 200, false);
        run("10k-multi", featureFile(25, 38), language, parser, lexer, 25, true);
        run("10k-single", featureFile(1, 960), language, parser, lexer, 25, false);
    }

    private static void run(String label, String text, GherkinLanguage language, GherkinSyntaxParser parser,
                            GherkinLexer lexer, int batch, boolean measureMemory) throws InterruptedException {
        int tagOffset = text.indexOf("@Retry(") + 8;
        int stepOffset = text.indexOf("cart for");
        SyntaxTree tree = warmup(text, language, parser, lexer, tagOffset, stepOffset);

        double lexMs = medianMs(batch, () -> {
            long count = 0;
            lexer.start(text);
            while (lexer.tokenKind() != null) {
                count++;
                lexer.advance();
            }
            return count;
        });
        double parseMs = medianMs(batch, () -> parser.parse(text).lineCount());
        double diagMs = medianMs(batch, () -> {
            SyntaxTree t = language.parse(text);
            return language.diagnostics(t).size();
        });
        double hiMs = medianMs(batch, () -> {
            SyntaxTree t = language.parse(text);
            return language.highlights(t).size();
        });
        double outlineMs = medianMs(batch, () -> DocumentOutline.folds(tree).size()
                + DocumentOutline.symbols(tree).size() + DocumentOutline.runTargets(tree).size());
        double indentOneMs = medianMs(batch * 10, () -> Indentation.of(tree, tree.lineCount() / 2)
                + Indentation.after(tree, tree.lineCount() / 2));
        double indentAllMs = medianMs(batch, () -> {
            long sum = 0;
            for (int line = 1; line <= tree.lineCount(); line++) {
                sum += Indentation.of(tree, line);
            }
            return sum;
        });
        double cursorMs = medianMs(batch * 10, () -> {
            SyntaxToken tok = tree.tokenAt(tagOffset);
            return (long) (tok != null ? tok.end() : 0)
                    + (TagContext.at(tree, tagOffset).isPresent() ? 1 : 0)
                    + (ScenarioOutlines.at(tree, stepOffset).isPresent() ? 1 : 0);
        });
        double lookup50Ms = medianMs(batch, () -> {
            long sum = 0;
            for (int o = 0; o < text.length(); o += 50) {
                SyntaxToken tok = tree.tokenAt(o);
                if (tok != null) {
                    sum += tok.end();
                }
            }
            return sum;
        });

        System.out.printf(Locale.ROOT,
                "[%s: %d lines, %d chars] Lex: %.3f ms | Parse: %.3f ms | Diag(+parse): %.3f ms | "
                        + "Hi(+parse): %.3f ms | Outline: %.3f ms | Indent1: %.4f ms | IndentAll: %.3f ms | "
                        + "Cursor: %.4f ms | Lookup50: %.3f ms%n",
                label, tree.lineCount(), text.length(), lexMs, parseMs, diagMs, hiMs, outlineMs,
                indentOneMs, indentAllMs, cursorMs, lookup50Ms);

        if (measureMemory) {
            Runtime rt = Runtime.getRuntime();
            gc();
            long before = rt.totalMemory() - rt.freeMemory();
            SyntaxTree[] trees = new SyntaxTree[20];
            for (int i = 0; i < trees.length; i++) {
                trees[i] = parser.parse(text);
            }
            gc();
            long after = rt.totalMemory() - rt.freeMemory();
            double bytesPerTree = (after - before) / (double) trees.length;
            System.out.printf(Locale.ROOT, "  Retained memory/tree: %.2f MB (%.1fx text) [samples=%d]%n",
                    bytesPerTree / (1024.0 * 1024.0), bytesPerTree / text.length(), trees.length);
            SINK.addAndGet(trees[0].lineCount());
        }
    }

    private static SyntaxTree warmup(String text, GherkinLanguage language, GherkinSyntaxParser parser,
                                     GherkinLexer lexer, int tagOffset, int stepOffset) {
        SyntaxTree tree = parser.parse(text);
        long acc = 0;
        for (int i = 0; i < 40; i++) {
            lexer.start(text);
            while (lexer.tokenKind() != null) {
                acc += lexer.tokenEnd();
                lexer.advance();
            }
            tree = language.parse(text);
            acc += language.diagnostics(tree).size();
            acc += language.highlights(tree).size();
            acc += DocumentOutline.folds(tree).size();
            acc += DocumentOutline.symbols(tree).size();
            acc += DocumentOutline.runTargets(tree).size();
            acc += Indentation.of(tree, 1 + (i % tree.lineCount()));
            acc += Indentation.after(tree, 1 + (i % tree.lineCount()));
            acc += TagContext.at(tree, tagOffset).isPresent() ? 1 : 0;
            acc += ScenarioOutlines.at(tree, stepOffset).isPresent() ? 1 : 0;
            SyntaxToken tok = tree.tokenAt(tagOffset);
            acc += tok != null ? tok.end() : 0;
        }
        SINK.addAndGet(acc);
        return tree;
    }

    @FunctionalInterface
    interface Work {
        long run();
    }

    static double medianMs(int batch, Work work) {
        double[] samples = new double[7];
        long acc = 0;
        for (int r = 0; r < samples.length; r++) {
            long start = System.nanoTime();
            for (int i = 0; i < batch; i++) {
                acc += work.run();
            }
            samples[r] = (System.nanoTime() - start) / (batch * 1_000_000.0);
        }
        SINK.addAndGet(acc);
        Arrays.sort(samples);
        return samples[samples.length / 2];
    }

    private static void gc() throws InterruptedException {
        for (int i = 0; i < 3; i++) {
            System.gc();
            Thread.sleep(Duration.ofMillis(60));
        }
    }
}
