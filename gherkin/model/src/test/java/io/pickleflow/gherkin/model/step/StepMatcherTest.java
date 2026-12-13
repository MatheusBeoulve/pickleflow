package io.pickleflow.gherkin.model.step;

import io.pickleflow.gherkin.model.StepKeyword;
import io.pickleflow.gherkin.model.ValueSyntax;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;

class StepMatcherTest {

    @Test
    void capturesOfItsStepsAreThoseCompiledWithIt() {
        StepType add = StepType.of("Cart#add", StepType.Kind.GIVEN, "I add {int} of {string}");
        StepType broken = StepType.of("Cart#broken", StepType.Kind.GIVEN, "I add {missing}");
        StepMatcher matcher = StepMatcher.of(List.of(add, broken), ParameterTypeSchema.defaults());

        assertThat(matcher.captures(add)).contains(StepMatcher.captures(add, ParameterTypeSchema.defaults()));
        assertThat(matcher.captures(broken)).as("a pattern that cannot compile").isEmpty();
        assertThat(matcher.captures(StepType.of("Other#step", StepType.Kind.GIVEN, "something else")))
                .as("a step the matcher was not made of").isEmpty();
    }

    private static final List<ParameterTypeSchema> DEFAULTS = ParameterTypeSchema.defaults();

    /** A JBehave-like notation: {@code $name}, nothing in the defaults. */
    private static final List<ParameterTypeSchema> DOLLARS = List.of(
            new ParameterTypeSchema("$int", List.of("-?\\d+"), 0, "", "int", ""),
            new ParameterTypeSchema("$integer", List.of("\\d+"), 0, "", "java.math.BigInteger", ""),
            new ParameterTypeSchema("$string", List.of("\"([^\"]*)\"", "<<(\\w*)>>"), 1, "",
                    ParameterTypeSchema.ANY, ""));

    @Test
    void theDefaultsWriteParametersAsCucumberExpressionsDo() {
        StepType step = step("{word} has {int} items worth {float}/{double} in {string} or {biginteger}, {}");
        String text = "ana has -3 items worth .5/1e3 in 'the \\'shop\\'' or 7, at last";

        assertThat(StepMatcher.captures(step, DEFAULTS))
                .containsExactly("{word}", "{int}", "{float}", "{double}", "{string}", "{biginteger}", "{}");
        assertThat(texts(step, DEFAULTS, text))
                .containsExactly("ana", "-3", ".5", "1e3", "'the \\'shop\\''", "7", "at last");
        assertThat(values(step, DEFAULTS, text))
                .containsExactly("ana", "-3", ".5", "1e3", "the \\'shop\\'", "7", "at last");
        assertThat(values(step("I have {} items"), DEFAULTS, "I have  items")).containsExactly("");
    }

    @Test
    void aVocabularyMayWriteParametersItsOwnWay() {
        StepType step = step("I pay $int and $string");

        assertThat(StepMatcher.captures(step, DOLLARS)).containsExactly("$int", "$string");
        assertThat(texts(step, DOLLARS, "I pay -4 and \"cash\"")).containsExactly("-4", "\"cash\"");
        assertThat(StepMatcher.of(List.of(step), DEFAULTS).match(null, "I pay -4 and \"cash\"", 0))
                .as("without its parameter types, $int is plain text").isEmpty();
        assertThat(texts(step, DEFAULTS, "I pay $int and $string")).isEmpty();
    }

    @Test
    void theLongestPlaceholderWins() {
        assertThat(StepMatcher.captures(step("$integer then $int"), DOLLARS)).containsExactly("$integer", "$int");
        List<ParameterTypeSchema> reversed = new ArrayList<>(DOLLARS);
        Collections.reverse(reversed);
        assertThat(StepMatcher.captures(step("$integer then $int"), reversed)).containsExactly("$integer", "$int");
        assertThat(texts(step("$int's"), DOLLARS, "7's")).as("a name ends where its letters do").containsExactly("7");
        assertThatThrownBy(() -> StepMatcher.captures(step("$intx"), DOLLARS))
                .as("a name nothing closes reads whole").hasMessageStartingWith("Unknown parameter type '$intx'");
    }

    @Test
    void everythingButAPlaceholderIsPlainText() {
        String plain = "a { x } {\"a\": 1} {} cucumber(s) a/b ^.*$ [x] \\d costs $5";

        assertThat(texts(step(plain), List.of(), plain)).isEmpty();
        assertThat(StepMatcher.of(List.of(step("I have cucumber(s)")), DEFAULTS).match(null, "I have cucumbers", 0))
                .as("no optional text").isEmpty();
        assertThat(texts(step("costs $5 or {x y}"), DOLLARS, "costs $5 or {x y}")).isEmpty();
        assertThat(texts(step("costs {money}"), DOLLARS, "costs {money}")).as("not how $ types are written").isEmpty();
        assertThat(texts(step("costs $money"), DEFAULTS, "costs $money")).as("not how {} types are written").isEmpty();
    }

    @ParameterizedTest
    @ValueSource(strings = {"a {missing} step", "a {my-type} step", "{Int}", "a {list.of} step"})
    void aPlaceholderNamingNoParameterTypeIsAMistake(String pattern) {
        StepType step = step(pattern);
        String unknown = pattern.substring(pattern.indexOf('{'), pattern.indexOf('}') + 1);

        assertThatThrownBy(() -> StepMatcher.captures(step, DEFAULTS)).isInstanceOf(IllegalArgumentException.class)
                .hasMessage("Unknown parameter type '" + unknown + "' in step expression '" + pattern + "'");
        StepMatcher matcher = StepMatcher.of(List.of(step), DEFAULTS);
        assertThat(matcher.invalidSteps()).containsExactly(new StepMatcher.InvalidStep(step,
                "Unknown parameter type '" + unknown + "' in step expression '" + pattern + "'"));
        assertThat(matcher.match(null, pattern, 0)).as("never matches").isEmpty();
    }

    @Test
    void aMistypedPlaceholderOfADollarNotationIsAMistakeToo() {
        assertThatThrownBy(() -> StepMatcher.captures(step("I pay $amount now"), DOLLARS))
                .hasMessage("Unknown parameter type '$amount' in step expression 'I pay $amount now'");
        assertThatThrownBy(() -> StepMatcher.captures(step("I pay $inte_ger"), DOLLARS))
                .as("not $int followed by e_ger").hasMessageStartingWith("Unknown parameter type '$inte_ger'");
    }

    @Test
    void theValueGroupPicksTheValueOutOfWhatMatched() {
        StepType step = step("I say $string and $string to $int");

        assertThat(StepMatcher.of(List.of(step), DOLLARS).match(null, "I say \"hi\" and <<yo>> to 3", 0).get(0)
                .arguments()).extracting(StepMatcher.Argument::text, StepMatcher.Argument::value).containsExactly(
                tuple(new StepMatcher.Span(6, 10), new StepMatcher.Span(7, 9)),
                tuple(new StepMatcher.Span(15, 21), new StepMatcher.Span(17, 19)),
                tuple(new StepMatcher.Span(25, 26), new StepMatcher.Span(25, 26)));
        String outline = "I say <a> and <b> to <c>";
        assertThat(StepMatcher.of(List.of(step), DOLLARS).match(null, outline, 0, true).get(0).arguments())
                .as("an outline placeholder is its own value").extracting(arg -> arg.valueIn(outline))
                .containsExactly("<a>", "<b>", "<c>");
        List<ParameterTypeSchema> percent = List.of(new ParameterTypeSchema("{percent}",
                List.of("(a|b)-(?<n>\\d+)%"), 2, "", "int", ""));
        assertThat(values(step("{percent} off"), percent, "b-15% off")).containsExactly("15");
    }

    @Test
    void aValueTakesItsParameterTypesEscapes() {
        StepType step = step("I say {string} and {word}");
        String text = "I say \"a \\\"b\\\" \\\\ c\" and x\\y";

        List<StepMatcher.Argument> arguments = StepMatcher.of(List.of(step), DEFAULTS).match(null, text, 0).get(0)
                .arguments();
        assertThat(arguments).extracting(StepMatcher.Argument::escape).containsExactly("\\", "");
        assertThat(arguments).extracting(arg -> arg.valueIn(text)).containsExactly("a \"b\" \\ c", "x\\y");
        assertThat(slice(text, arguments.get(0).value())).as("the span keeps what was written")
                .isEqualTo("a \\\"b\\\" \\\\ c");
    }

    @Test
    void outlinePlaceholdersMatchOnlyInAnOutline() {
        StepMatcher matcher = StepMatcher.of(List.of(step("I eat {int} {string}")), DEFAULTS);

        assertThat(matcher.match(null, "I eat <count> <what>", 0)).as("a plain step").isEmpty();
        assertThat(matcher.match(null, "I eat <count> <what>", 0, false)).isEmpty();
        assertThat(matcher.match(null, "I eat <count> <what>", 0, true)).hasSize(1);
        assertThat(matcher.match(null, "I eat 3 'figs'", 0, true)).as("real values in an outline too").hasSize(1);
        assertThat(StepMatcher.of(List.of(step("I eat {}")), DEFAULTS).match(null, "I eat <b>", 0))
                .as("unless a parameter type matches it as text").hasSize(1);
    }

    @Test
    @Timeout(value = 10, unit = TimeUnit.SECONDS)
    void aRunawayRegularExpressionGivesUpInsteadOfHanging() {
        // plain java.util.regex takes about a minute on this text: nested quantifiers backtrack exponentially
        StepMatcher matcher = StepMatcher.of(List.of(regex("^((a*)*)*b$"), regex("^a+$"), step("{runaway} or not")),
                List.of(new ParameterTypeSchema("{runaway}", List.of("((a*)*)*b"), 0, "", "String", "")));

        assertThat(matcher.match(null, "a".repeat(30), 0)).as("over budget for the runaway, matched for the sane one")
                .extracting(match -> match.stepType().pattern()).containsExactly("^a+$");
        assertThat(matcher.match(null, "a".repeat(30) + " or not", 0)).as("a runaway parameter type gives up too")
                .isEmpty();
        assertThat(matcher.match(null, "aab", 0)).extracting(match -> match.stepType().pattern())
                .as("within budget it still matches").containsExactly("^((a*)*)*b$");
    }

    @Test
    void parameterTypesMayNotShareAPlaceholder() {
        List<ParameterTypeSchema> clash = List.of(new ParameterTypeSchema("{a}", List.of("x"), 0, "", "int", ""),
                new ParameterTypeSchema("{a}", List.of("y"), 0, "", "int", ""));

        assertThatThrownBy(() -> StepMatcher.of(List.of(step("{a}")), clash))
                .isInstanceOf(IllegalArgumentException.class).hasMessage("Two parameter types use the placeholder {a}");
        assertThatThrownBy(() -> StepMatcher.captures(step("{a}"), clash)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void capturesReportWhyAPatternCannotCompile() {
        StepType broken = StepType.regex("s", StepType.Kind.GIVEN, "^broken [regex");

        assertThatThrownBy(() -> StepMatcher.captures(broken, List.of()))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("Invalid regular expression");
        assertThat(StepMatcher.of(List.of(broken), List.of()).invalidSteps()).singleElement()
                .satisfies(invalid -> assertThat(invalid.reason()).startsWith("Invalid regular expression"));
    }

    @Test
    void aRegularExpressionPassesOnlyItsOutermostGroups() {
        StepType decimal = regex("^I have (\\d+(\\.\\d+)?) items$");

        assertThat(StepMatcher.captures(decimal, DEFAULTS)).containsExactly("");
        assertThat(texts(decimal, DEFAULTS, "I have 1.5 items")).containsExactly("1.5");
        assertThat(texts(regex("^(?:a|b(\\d))+ and (?<n>\\d)$"), DEFAULTS, "b1 and 2")).containsExactly("1", "2");
        assertThat(texts(regex("^(?i)(?<=)x(?=\\d)(\\d)(?!y)$"), DEFAULTS, "X7")).containsExactly("7");
        assertThat(texts(regex("^\\((\\w)\\) [(]\\Q(\\E(\\w)$"), DEFAULTS, "(a) ((b")).containsExactly("a", "b");
    }

    @Test
    void anOptionalGroupLeftOutStillPassesItsArgument() {
        StepMatcher matcher = StepMatcher.of(List.of(regex("^the user has (\\d+) coin(s)?$")), DEFAULTS);

        List<StepMatcher.Argument> one = matcher.match(null, "the user has 1 coin", 0).get(0).arguments();
        assertThat(one).extracting(StepMatcher.Argument::name, StepMatcher.Argument::matched)
                .containsExactly(tuple("arg0", true), tuple("arg1", false));
        assertThat(one.get(1).text()).isNull();
        assertThat(one.get(1).value()).isNull();
        assertThat(matcher.match(null, "the user has 2 coins", 0).get(0).arguments())
                .allMatch(StepMatcher.Argument::matched).hasSize(2);
    }

    @Test
    void anArgumentHasItsTextAndValueTogether() {
        StepMatcher.Span span = new StepMatcher.Span(2, 5);

        assertThatThrownBy(() -> new StepMatcher.Argument("a", "", "", span, null))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new StepMatcher.Argument("a", "", "", span, new StepMatcher.Span(1, 3)))
                .hasMessageContaining("is not within its text");
        assertThatThrownBy(() -> new StepMatcher.Span(3, 2)).hasMessage("Not a range: 3..2");
        assertThatThrownBy(() -> new StepMatcher.Argument("a", "", "\\\\", null, null))
                .hasMessage("An escape is one character or none");
        assertThat(new StepMatcher.Argument("a", "", "", null, null).valueIn("anything")).isNull();
        StepMatcher.Span all = new StepMatcher.Span(0, 9);
        assertThat(new StepMatcher.Argument("a", "", "\\", all, all).valueIn("trailing\\"))
                .as("a last escape stays").isEqualTo("trailing\\");
        StepMatcher.Span seven = new StepMatcher.Span(0, 7);
        assertThat(new StepMatcher.Argument("a", "", "", seven, seven).valueIn("a\\b\\c\\d")).as("no escape")
                .isEqualTo("a\\b\\c\\d");
    }

    @Test
    void groupsInAParameterTypeDoNotShiftTheArgumentsAfterIt() {
        List<ParameterTypeSchema> types = new ArrayList<>(DEFAULTS);
        types.add(new ParameterTypeSchema("{color}", List.of("(?<c>red|blue)(?:ish)?"), 0, "", "Color", ""));
        types.add(new ParameterTypeSchema("{paren}", List.of("\\Q(\\E(\\w+)\\)"), 0, "", "String", ""));

        assertThat(texts(step("I have {color} {int}"), types, "I have redish 3")).containsExactly("redish", "3");
        assertThat(texts(step("{paren} and {int}"), types, "(x) and 4")).containsExactly("(x)", "4");
    }

    @Test
    void stepsMatchTheirKeywordAndReportOffsets() {
        StepType given = StepType.of("g", StepType.Kind.GIVEN, "{int} apples");
        StepType any = StepType.of("a", StepType.Kind.ANY, "{int} apples");
        StepMatcher matcher = StepMatcher.of(List.of(given, any), DEFAULTS);

        assertThat(matcher.match(StepKeyword.WHEN, "3 apples", 0)).extracting(m -> m.stepType().id())
                .containsExactly("a");
        assertThat(matcher.match(null, "3 apples", 10)).extracting(m -> m.stepType().id()).containsExactly("g", "a");
        StepMatcher.Match match = matcher.match(StepKeyword.GIVEN, "3 apples", 10).get(0);
        assertThat(match.offset()).isEqualTo(10);
        assertThat(match.end()).isEqualTo(18);
        assertThat(match.arguments()).containsExactly(new StepMatcher.Argument("{int}", "int", "",
                new StepMatcher.Span(10, 11), new StepMatcher.Span(10, 11)));
        assertThat(matcher.match(StepKeyword.GIVEN, "3 apples", -1)).isEmpty();
        assertThat(matcher.invalidSteps()).isEmpty();
        assertThat(StepMatcher.empty().isEmpty()).isTrue();
        assertThat(StepMatcher.of(List.of(), DEFAULTS)).isSameAs(StepMatcher.empty());
    }

    @Test
    void declaredParametersNameTheArgumentsAndTheTypeOtherwiseDoes() {
        StepType named = StepType.of("n", StepType.Kind.ANY, "{int} of {word} for {}",
                List.of(new StepType.Parameter("count", "Integer")), StepType.Argument.NONE, "");
        StepType regex = new StepType("r", StepType.Kind.ANY, "^(\\d+(x)?) of (\\w+)$", StepType.PatternKind.REGEX,
                List.of(new StepType.Parameter("count", "Integer")), StepType.Argument.NONE, "", "");

        assertThat(StepMatcher.of(List.of(named), DEFAULTS).match(null, "2 of figs for me", 0).get(0).arguments())
                .extracting(StepMatcher.Argument::name, StepMatcher.Argument::type)
                .containsExactly(tuple("count", "Integer"), tuple("{word}", "String"), tuple("{}", "any"));
        assertThat(StepMatcher.of(List.of(regex), DEFAULTS).match(null, "2x of figs", 0).get(0).arguments())
                .extracting(StepMatcher.Argument::name, StepMatcher.Argument::type)
                .containsExactly(tuple("count", "Integer"), tuple("arg1", ""));
    }

    @Test
    void expressionAndPlaceholderSpansMatchStepExpressionParametersUnderConfiguredValueSyntax() {
        List<ParameterTypeSchema> types = new ArrayList<>(DEFAULTS);
        types.add(new ParameterTypeSchema("{sku}", List.of("SKU-(\\d+)"), 1, "", "String", ""));
        StepType typed = step("{int} items of {sku} to {string}");

        String defaultText = "#{#qty + 1} items of ${env.sku:SKU-1} to #{#user.name}";
        StepMatcher defaultMatcher = StepMatcher.of(List.of(typed), types);
        List<StepMatcher.Match> defaultMatches = defaultMatcher.match(StepKeyword.GIVEN, defaultText, 10);
        assertThat(defaultMatches).hasSize(1);
        assertThat(defaultMatches.get(0).arguments())
                .extracting(arg -> defaultText.substring(arg.text().offset() - 10, arg.text().end() - 10),
                        arg -> defaultText.substring(arg.value().offset() - 10, arg.value().end() - 10))
                .containsExactly(
                        tuple("#{#qty + 1}", "#{#qty + 1}"),
                        tuple("${env.sku:SKU-1}", "${env.sku:SKU-1}"),
                        tuple("#{#user.name}", "#{#user.name}"));

        // Quoted expressions inside {string} still match and map their inner span accurately
        String quotedText = "1 items of SKU-7 to \"hello #{'}'} world\"";
        assertThat(defaultMatcher.match(StepKeyword.GIVEN, quotedText, 0).get(0).arguments())
                .extracting(arg -> arg.valueIn(quotedText))
                .containsExactly("1", "7", "hello #{'}'} world");

        // Custom ValueSyntax (Mustache + ERB) works identically, and disabling expressions stops matching #{...}
        ValueSyntax mustache = ValueSyntax.builder().placeholder("{{", "}}").placeholderDefault("|")
                .expression("<%=", "%>").build();
        StepMatcher customMatcher = StepMatcher.of(List.of(step("{int} items to {string}")), DEFAULTS, mustache);
        assertThat(customMatcher.match(StepKeyword.GIVEN, "<%= #count %> items to {{dest|home}}", 0)).hasSize(1);
        assertThat(customMatcher.match(StepKeyword.GIVEN, "#{1} items to 'a'", 0)).isEmpty();

        StepMatcher noExpr = StepMatcher.of(List.of(step("{int} items")), DEFAULTS,
                ValueSyntax.builder().noExpressions().build());
        assertThat(noExpr.match(StepKeyword.GIVEN, "${n} items", 0)).hasSize(1);
        assertThat(noExpr.match(StepKeyword.GIVEN, "#{n} items", 0)).isEmpty();
    }

    @Test
    void aStepNearlyMatchingADefinitionTellsWhichValuesItsParameterTypesReject() {
        List<ParameterTypeSchema> types = new ArrayList<>(DEFAULTS);
        ParameterTypeSchema sku = new ParameterTypeSchema("{sku}", List.of("[A-Z]{3}-\\d{4}"), 0, "", "Sku", "");
        types.add(sku);
        StepMatcher matcher = StepMatcher.of(List.of(
                StepType.of("add", StepType.Kind.WHEN, "I add {int} of {sku} to the cart"),
                StepType.of("other", StepType.Kind.GIVEN, "I add {int} of {sku} to the basket")), types);
        String text = "I add 2 of ab-12 to the cart";

        assertThat(matcher.match(StepKeyword.WHEN, text, 4)).isEmpty();
        assertThat(matcher.nearMisses(text, 4, StepMatcherTest::all)).singleElement().satisfies(nearMiss -> {
            assertThat(nearMiss.stepType().id()).isEqualTo("add");
            assertThat(nearMiss.rejected())
                    .extracting(StepMatcher.Rejected::name, StepMatcher.Rejected::parameterType,
                            StepMatcher.Rejected::value, StepMatcher.Rejected::text)
                    .containsExactly(tuple("{sku}", sku, "ab-12", new StepMatcher.Span(15, 20)));
        });
        assertThat(matcher.nearMisses("I add many of ab-12 to the cart", 0, StepMatcherTest::all)).singleElement()
                .extracting(nearMiss -> nearMiss.rejected().size()).isEqualTo(2);
        assertThat(matcher.nearMisses("I add 2 of ABC-1234 to the cart", 0, StepMatcherTest::all))
                .as("a step that matches is no near miss").isEmpty();
        assertThat(matcher.nearMisses("I remove 2 of ABC-1234", 0, StepMatcherTest::all)).as("other literal text").isEmpty();
        assertThat(matcher.nearMisses("I add 2 of <sku> to the cart", 0, StepMatcherTest::all))
                .as("an outline placeholder stands for any value").isEmpty();
        assertThat(matcher.nearMisses("I add 2 of ${sku} to the cart", 0, StepMatcherTest::all))
                .as("a runtime placeholder stands for any value").isEmpty();
    }

    @Test
    void aStepResolvesToTheDefinitionsForItsKeywordElseToThoseForAnother() {
        StepType given = StepType.of("given", StepType.Kind.GIVEN, "the cart is empty");
        StepType then = StepType.of("then", StepType.Kind.THEN, "the cart is empty");
        StepMatcher matcher = StepMatcher.of(List.of(given, then), DEFAULTS);

        StepMatcher.Resolution own = matcher.resolve(StepKeyword.THEN, "the cart is empty", 0, false, StepMatcherTest::all);
        assertThat(own.matches()).extracting(match -> match.stepType().id()).containsExactly("then");
        assertThat(own.otherKeyword()).isFalse();

        StepMatcher.Resolution other = matcher.resolve(StepKeyword.THEN, "the cart is empty", 0, false,
                stepType -> !stepType.id().equals("then"));
        assertThat(other.matches()).as("its own left out where it is, it runs with another keyword's")
                .extracting(match -> match.stepType().id()).containsExactly("given");
        assertThat(other.otherKeyword()).isTrue();

        StepMatcher.Resolution bullet = matcher.resolve(null, "the cart is empty", 0, false, StepMatcherTest::all);
        assertThat(bullet.matches()).hasSize(2);
        assertThat(bullet.otherKeyword()).as("a bullet step is under no keyword").isFalse();
        assertThat(matcher.resolve(StepKeyword.WHEN, "the cart is full", 0, false, StepMatcherTest::all).matches()).isEmpty();
    }

    @Test
    void nearMissesAndRejectedValuesKeepToTheDefinitionsThatApply() {
        List<ParameterTypeSchema> types = new ArrayList<>(DEFAULTS);
        types.add(new ParameterTypeSchema("{sku}", List.of("[A-Z]{3}-\\d{4}"), 0, "", "Sku", ""));
        StepType add = StepType.of("add", StepType.Kind.WHEN, "I add {sku} to the cart");
        StepMatcher matcher = StepMatcher.of(List.of(add), types);

        assertThat(matcher.nearMisses("I add tea to the cart", 0, stepType -> false)).isEmpty();
        assertThat(matcher.rejected(add, "I add tea to the cart", 6))
                .extracting(StepMatcher.Rejected::value, StepMatcher.Rejected::text)
                .containsExactly(tuple("tea", new StepMatcher.Span(12, 15)));
        assertThat(matcher.rejected(add, "I add ABC-1234 to the cart", 0)).isEmpty();
        assertThat(matcher.rejected(add, "I drop tea", 0)).as("other literal text").isEmpty();
        assertThat(matcher.rejected(StepType.of("x", StepType.Kind.ANY, "I add {sku} to the cart and more"),
                "I add tea to the cart", 0)).as("not one of its definitions").isEmpty();
    }

    @Test
    void aDefinitionNearlyMatchesOnlyWithEnoughLiteralTextAndNeverAsARegex() {
        StepMatcher matcher = StepMatcher.of(List.of(step("I {int}"), regex("^I add (\\d+)$")), DEFAULTS);

        assertThat(matcher.nearMisses("I wonder", 0, StepMatcherTest::all)).isEmpty();
        assertThat(matcher.nearMisses("I add some", 0, StepMatcherTest::all)).isEmpty();
    }

    private static List<String> texts(StepType stepType, List<ParameterTypeSchema> parameterTypes, String text) {
        return match(stepType, parameterTypes, text).arguments().stream()
                .map(arg -> slice(text, arg.text())).toList();
    }

    private static List<String> values(StepType stepType, List<ParameterTypeSchema> parameterTypes, String text) {
        return match(stepType, parameterTypes, text).arguments().stream()
                .map(arg -> slice(text, arg.value())).toList();
    }

    private static StepMatcher.Match match(StepType stepType, List<ParameterTypeSchema> parameterTypes, String text) {
        List<StepMatcher.Match> matches = StepMatcher.of(List.of(stepType), parameterTypes).match(null, text, 0);
        assertThat(matches).as("'%s' matches '%s'", stepType.pattern(), text).hasSize(1);
        return matches.get(0);
    }

    private static String slice(String text, StepMatcher.Span span) {
        assertThat(span).isNotNull();
        return text.substring(span.offset(), span.end());
    }

    private static StepType regex(String pattern) {
        return StepType.regex("r", StepType.Kind.GIVEN, pattern);
    }

    /** Every definition applies. */
    private static boolean all(StepType stepType) {
        return true;
    }

    private static StepType step(String pattern) {
        return StepType.of("s", StepType.Kind.GIVEN, pattern);
    }
}
