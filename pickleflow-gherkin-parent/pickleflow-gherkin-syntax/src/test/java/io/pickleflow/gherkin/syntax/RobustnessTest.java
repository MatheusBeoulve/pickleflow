package io.pickleflow.gherkin.syntax;

import io.pickleflow.gherkin.model.dialect.GherkinDialect;
import io.pickleflow.gherkin.model.dialect.GherkinDialects;
import io.pickleflow.gherkin.model.step.ParameterTypeSchema;
import io.pickleflow.gherkin.model.step.StepType;
import io.pickleflow.gherkin.model.tag.AttributeType;
import io.pickleflow.gherkin.model.tag.MetaTarget;
import io.pickleflow.gherkin.model.tag.TagAttribute;
import io.pickleflow.gherkin.model.tag.TagType;
import io.pickleflow.gherkin.syntax.tag.TagContext;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Random;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * What the module promises editors, on text being typed: whatever the text, nothing it does fails, its tokens are the
 * text, and the lexer restarted at a token goes on as it did. Texts are random edits of a feature using every
 * construct, from a fixed seed, so a failure reproduces.
 */
class RobustnessTest {

    // CHECKSTYLE.OFF: LineLength the sample keeps a long tag line, as real feature files do
    private static final String SAMPLE = """
            # extended: true
            # language: en
            @Epic("Payments") @Owner(
              team = "checkout-core",
              tier = 1
            )
            Feature: Resilient Card Checkout ${name}
              As a shopper

              Background:
                Given the gateway is "${gateway.url:https://x}"

              @Retry(maxAttempts = 3, delayMs = 250) @Issues([{ "1" }, { "2" }]) @Owners([{ name = Julia, access = FULL }]) @Envs(["a", 'b'])
              Scenario Outline: Pays <kind>
                Given a cart for "#{#scenario.name}" with <kind>
                  | sku | qty |
                  | A   | 1   |
                When I pay:
                  ```json
                  {"x": "${y}", "e": "\\"\\"\\""}
                  ```
                Then it is paid

                @FromExamples
                Examples:
                  | kind |
                  | card |

              Rule: Refunds
                Scenario: Refund
                  * a refund
            """;
    // CHECKSTYLE.ON: LineLength

    /** What edits insert: the characters that open, close or switch Gherkin constructs, and keywords. */
    private static final String ALPHABET = "@#()[]{},=\"'|\\:<>$ \n\tGivenFeature:Scenario\"\"\"```";

    private static final int ROUNDS = 3000;

    @Test
    void readsAnyEditOfAFeatureWithoutFailing() {
        Random random = new Random(42);
        TagType owner = new TagType("com.acme.Owner", "Owner", List.of(), "Owner",
                List.of(MetaTarget.FEATURE, MetaTarget.SCENARIO), false, "",
                List.of(
                        TagAttribute.of("team", AttributeType.of(AttributeType.Kind.STRING), null),
                        TagAttribute.of("tier", AttributeType.of(AttributeType.Kind.INT), 1)));
        TagType retry = new TagType("com.acme.Retry", "Retry", List.of(), "Retry",
                List.of(MetaTarget.SCENARIO), false, "",
                List.of(
                        TagAttribute.of("delayMs", AttributeType.of(AttributeType.Kind.INT), 100),
                        TagAttribute.of("maxAttempts", AttributeType.of(AttributeType.Kind.INT), 3)));
        GherkinLanguage language = GherkinLanguage.builder()
                .dialects(GherkinDialects.builtIn())
                .tagTypes(List.of(owner, retry))
                .parameterType(new ParameterTypeSchema("{item}", List.of("[a-z]+"), 0, "", "String", ""))
                .stepTypes(List.of(
                        StepType.of("fuzz.gateway", StepType.Kind.GIVEN, "the gateway is {string}"),
                        new StepType("fuzz.cart", StepType.Kind.GIVEN, "a cart for {string} with {word}",
                                StepType.PatternKind.EXPRESSION, List.of(), StepType.Argument.DATA_TABLE, "", ""),
                        new StepType("fuzz.pay", StepType.Kind.WHEN, "I pay:",
                                StepType.PatternKind.EXPRESSION, List.of(), StepType.Argument.DOC_STRING, "", ""),
                        StepType.of("fuzz.paid", StepType.Kind.THEN, "it is paid"),
                        StepType.of("fuzz.refund.expr", StepType.Kind.ANY, "a {item}"),
                        StepType.regex("fuzz.refund", StepType.Kind.ANY, "^a (refund)$")))
                .strictTags(true)
                .build();
        GherkinLexer lexer = new GherkinLexer(GherkinDialects.builtIn());
        for (int round = 0; round < ROUNDS; round++) {
            String text = edit(SAMPLE, random);
            SyntaxTree tree = language.parse(text);
            VerifyingSink sink = new VerifyingSink();
            language.parse(text, sink);
            sink.verify(tree, text);

            assertThat(tree.root().text()).as("tokens of\n%s", text).isEqualTo(text);
            language.diagnostics(tree);
            for (QuickFixes.Fix fix : language.quickFixes(tree)) {
                assertThat(fix.title()).isNotBlank();
                String applied = TextEdit.apply(text, fix.edits());
                assertThat(language.parse(applied).root().text()).isEqualTo(applied);
            }
            language.highlights(tree);
            String formatted = language.format(tree);
            assertThat(language.parse(formatted).root().text()).isEqualTo(formatted);
            DocumentOutline.folds(tree);
            DocumentOutline.symbols(tree);
            DocumentOutline.runTargets(tree);
            for (int line = 1; line <= tree.lineCount(); line++) {
                Indentation.of(tree, line);
                Indentation.after(tree, line);
            }
            for (int offset = 0; offset <= text.length(); offset += 5) {
                TagContext.at(tree, offset);
                ScenarioOutlines.at(tree, offset);
                language.complete(tree, offset);
                language.hover(tree, offset);
            }
            if (round % 10 == 0) {
                assertRestarts(lexer, text);
            }
        }
    }

    @Test
    void valuesNestedAnyDepthNeitherOverflowNorPassUnreported() {
        GherkinLanguage language = GherkinLanguage.standard();
        int depth = 50_000;
        for (String[] brackets : new String[][] {{"[", "]"}, {"a={", "}"}, {"{", "}"}}) {
            String text = "# extended: true\n@T(" + brackets[0].repeat(depth) + "1" + brackets[1].repeat(depth)
                    + ")\nFeature: F\n  Scenario: S\n    Given x\n";
            SyntaxTree tree = language.parse(text);

            assertThat(tree.errors()).extracting(Diagnostic::problem).containsExactly(Problem.TAG_TOO_DEEP);
            assertThat(tree.root().text()).isEqualTo(text);
            language.diagnostics(tree);
            language.highlights(tree);
            language.values(tree);
            language.quickFixes(tree);
            assertThat(language.parse(language.format(tree)).root().text()).isEqualTo(language.format(tree));
        }
        String allowed = "# extended: true\n@T(" + "[".repeat(TagGrammar.MAX_NESTING) + "1"
                + "]".repeat(TagGrammar.MAX_NESTING) + ")\nFeature: F\n";
        assertThat(language.parse(allowed).errors()).isEmpty();
    }

    private static String edit(String sample, Random random) {
        StringBuilder text = new StringBuilder(sample);
        for (int edits = 1 + random.nextInt(8); edits > 0; edits--) {
            int at = random.nextInt(text.length() + 1);
            char c = ALPHABET.charAt(random.nextInt(ALPHABET.length()));
            switch (random.nextInt(3)) {
                case 0 -> text.insert(at, c);
                case 1 -> {
                    if (at < text.length()) {
                        text.deleteCharAt(at);
                    }
                }
                default -> {
                    if (at < text.length()) {
                        text.setCharAt(at, c);
                    }
                }
            }
        }
        return text.toString();
    }

    private static void assertRestarts(GherkinLexer lexer, String text) {
        List<String> whole = read(lexer, text, 0, GherkinLexer.INITIAL_STATE);
        List<int[]> starts = new ArrayList<>();
        lexer.start(text);
        for (; lexer.tokenKind() != null; lexer.advance()) {
            starts.add(new int[]{lexer.tokenStart(), lexer.state()});
        }
        for (int i = 0; i < starts.size(); i += 3) {
            assertThat(read(lexer, text, starts.get(i)[0], starts.get(i)[1])).as("restart at token %d of\n%s", i, text)
                    .isEqualTo(whole.subList(i, whole.size()));
        }
    }

    private static List<String> read(GherkinLexer lexer, String text, int start, int state) {
        List<String> tokens = new ArrayList<>();
        lexer.start(text, start, text.length(), state);
        for (; lexer.tokenKind() != null; lexer.advance()) {
            tokens.add(lexer.tokenKind() + "@" + lexer.tokenStart() + ".." + lexer.tokenEnd() + "#" + lexer.state());
        }
        return tokens;
    }

    private static final class VerifyingSink implements TreeSink {

        private @Nullable NodeKind[] kinds = new NodeKind[32];
        private int[] markIds = new int[32];
        private int stackDepth;
        private int nextMark = 1;
        private int position;
        private int featureNodes;
        private int featureHeaders;
        private boolean finished;
        private final List<Diagnostic> diagnostics = new ArrayList<>();

        @Override
        public void open(NodeKind kind) {
            assertThat(finished).isFalse();
            if (stackDepth == 0) {
                assertThat(kind).isEqualTo(NodeKind.FILE);
            } else {
                assertThat(kind).isNotEqualTo(NodeKind.FILE);
            }
            push(kind, 0);
        }

        @Override
        public int mark() {
            assertThat(stackDepth).isPositive();
            int id = nextMark++;
            push(null, id);
            return id;
        }

        @Override
        public void openAt(int mark, NodeKind kind) {
            assertThat(stackDepth).isPositive();
            assertThat(markIds[stackDepth - 1]).isEqualTo(mark);
            assertThat(kinds[stackDepth - 1]).isNull();
            assertThat(kind).isNotEqualTo(NodeKind.FILE);
            kinds[stackDepth - 1] = kind;
        }

        @Override
        public void drop(int mark) {
            assertThat(stackDepth).isPositive();
            assertThat(markIds[stackDepth - 1]).isEqualTo(mark);
            assertThat(kinds[stackDepth - 1]).isNull();
            stackDepth--;
        }

        @Override
        public void close() {
            assertThat(stackDepth).isPositive();
            NodeKind popped = kinds[--stackDepth];
            assertThat(popped).isNotNull();
            if (popped == NodeKind.FEATURE) {
                featureNodes++;
            }
            if (stackDepth == 0) {
                assertThat(popped).isEqualTo(NodeKind.FILE);
                finished = true;
            }
        }

        @Override
        public void token(SyntaxToken token) {
            assertThat(stackDepth).isPositive();
            assertThat(token.offset()).isEqualTo(position);
            assertThat(token.end()).isGreaterThan(position);
            position = token.end();
        }

        @Override
        public void featureHeader(GherkinDialect dialect, boolean extended) {
            assertThat(stackDepth).isPositive();
            assertThat(kinds[stackDepth - 1]).isEqualTo(NodeKind.FEATURE);
            featureHeaders++;
        }

        @Override
        public void diagnostic(Diagnostic diagnostic) {
            assertThat(stackDepth).isPositive();
            if (!diagnostics.isEmpty()) {
                assertThat(diagnostic.offset()).isGreaterThanOrEqualTo(diagnostics.get(diagnostics.size() - 1).offset());
            }
            diagnostics.add(diagnostic);
        }

        void verify(SyntaxTree tree, String text) {
            assertThat(finished).isTrue();
            assertThat(stackDepth).isZero();
            assertThat(position).isEqualTo(text.length());
            assertThat(featureHeaders).isEqualTo(featureNodes);
            assertThat(featureNodes).isEqualTo(tree.root().nodes(NodeKind.FEATURE).size());
            assertThat(diagnostics).isEqualTo(tree.errors());
        }

        private void push(@Nullable NodeKind kind, int markId) {
            if (stackDepth == kinds.length) {
                int newCap = kinds.length * 2;
                kinds = Arrays.copyOf(kinds, newCap);
                markIds = Arrays.copyOf(markIds, newCap);
            }
            kinds[stackDepth] = kind;
            markIds[stackDepth] = markId;
            stackDepth++;
        }
    }
}
