package io.github.pickleflow.gherkin.model.query;

import io.github.pickleflow.gherkin.model.Feature;
import io.github.pickleflow.gherkin.model.Scenario;
import io.github.pickleflow.gherkin.model.Tag;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class QueryLanguageParserTest {

    private static String parsed(String query) {
        return QueryLanguageParser.parse(query).toString();
    }

    @Test
    void parsesTermsIntoExpressions() {
        assertThat(QueryLanguageParser.parse("@smoke")).isEqualTo(TagQueryExpression.present("smoke"));
        assertThat(QueryLanguageParser.parse("@Priority >= 2"))
                .isEqualTo(TagQueryExpression.value("Priority", TagOperator.GREATER_OR_EQUAL, "2"));
        assertThat(QueryLanguageParser.parse("@Priority>=2"))
                .isEqualTo(TagQueryExpression.value("Priority", TagOperator.GREATER_OR_EQUAL, "2"));
        assertThat(QueryLanguageParser.parse("@Jira(\"PAY-402\")"))
                .isEqualTo(TagQueryExpression.value("Jira", TagOperator.EQUALS, "PAY-402"));
        assertThat(QueryLanguageParser.parse("@Retry(maxAttempts = 3)"))
                .isEqualTo(TagQueryExpression.attribute("Retry", "maxAttempts", TagOperator.EQUALS, "3"));
        assertThat(QueryLanguageParser.parse("@Desc(\"a = b\")"))
                .isEqualTo(TagQueryExpression.value("Desc", TagOperator.EQUALS, "a = b"));
        assertThat(QueryLanguageParser.parse("@wip()")).isEqualTo(TagQueryExpression.present("wip"));
        assertThat(QueryLanguageParser.parse("FEATURE:Checkout*"))
                .isEqualTo(new FeatureQueryExpression(NamePattern.of("Checkout*")));
        assertThat(QueryLanguageParser.parse("scenario:'Buy item'"))
                .isEqualTo(new ScenarioQueryExpression(NamePattern.of("Buy item")));
        assertThat(QueryLanguageParser.parse("rule:Tiers")).isEqualTo(new RuleQueryExpression(NamePattern.of("Tiers")));
        assertThat(QueryLanguageParser.parse("step:*items*")).isEqualTo(new StepQueryExpression(NamePattern.of("*items*")));
        assertThat(QueryLanguageParser.parse("file:**/billing/**"))
                .isEqualTo(new FileQueryExpression(NamePattern.of("**/billing/**")));
        assertThat(QueryLanguageParser.parse("is:Outline")).isEqualTo(new KindQueryExpression(KindQueryExpression.Kind.OUTLINE));
        assertThat(QueryLanguageParser.parse("checkout")).isEqualTo(new TextQueryExpression(NamePattern.of("checkout")));
        assertThat(QueryLanguageParser.parse("*")).isSameAs(MatchAll.INSTANCE).hasToString("*");
        assertThat(QueryLanguageParser.parse("\"*\"")).isEqualTo(new TextQueryExpression(NamePattern.of("*")));
        assertThat(QueryLanguageParser.parse("feature:and")).isEqualTo(new FeatureQueryExpression(NamePattern.of("and")));
        assertThat(QueryLanguageParser.parse("@Gate(not = ie)"))
                .isEqualTo(TagQueryExpression.attribute("Gate", "not", TagOperator.EQUALS, "ie"));
        assertThat(QueryLanguageParser.parse("@Mode(mode = AND)"))
                .isEqualTo(TagQueryExpression.attribute("Mode", "mode", TagOperator.EQUALS, "AND"));
        assertThat(QueryLanguageParser.parse("@Mode = NOT"))
                .isEqualTo(TagQueryExpression.value("Mode", TagOperator.EQUALS, "NOT"));
        assertThat(QueryLanguageParser.parse("@Audit(by.role = admin)"))
                .isEqualTo(TagQueryExpression.attribute("Audit", "by.role", TagOperator.EQUALS, "admin"));
        assertThat(QueryLanguageParser.parse("@Owners({ name = Julia })"))
                .isEqualTo(TagQueryExpression.object("Owners",
                        TagObjectFilter.attribute("name", TagOperator.EQUALS, "Julia")));
        assertThat(QueryLanguageParser.parse("@Owners = { name = Julia }"))
                .isEqualTo(TagQueryExpression.object("Owners",
                        TagObjectFilter.attribute("name", TagOperator.EQUALS, "Julia")));
        assertThat(QueryLanguageParser.parse("@Owners({})"))
                .isEqualTo(TagQueryExpression.object("Owners", TagObjectFilter.any()));
        assertThat(QueryLanguageParser.parse("@Owners = {}"))
                .isEqualTo(TagQueryExpression.object("Owners", TagObjectFilter.any()));
        assertThat(QueryLanguageParser.parse("@Audit(by = { id = U100 })"))
                .isEqualTo(TagQueryExpression.object("Audit", "by",
                        TagObjectFilter.attribute("id", TagOperator.EQUALS, "U100")));
        assertThat(QueryLanguageParser.parse("@Issues({ \"101\" })"))
                .isEqualTo(TagQueryExpression.object("Issues", TagObjectFilter.value(TagOperator.EQUALS, "101")));
        assertThat(QueryLanguageParser.parse("@Owners({ not = ie })"))
                .isEqualTo(TagQueryExpression.object("Owners",
                        TagObjectFilter.attribute("not", TagOperator.EQUALS, "ie")));
        assertThat(QueryLanguageParser.parse("@Gate(not = { id = 1 })"))
                .isEqualTo(TagQueryExpression.object("Gate", "not",
                        TagObjectFilter.attribute("id", TagOperator.EQUALS, "1")));
        assertThat(QueryLanguageParser.parse("  ")).isSameAs(MatchAll.INSTANCE);
        assertThat(QueryLanguageParser.parse(null)).isSameAs(MatchAll.INSTANCE);
    }

    @Test
    void negatedTagArgumentStillRequiresTheTagToBePresent() {
        QueryExpression query = QueryLanguageParser.parse("@Retry(NOT critical = true)");
        Feature missing = Feature.builder().name("F")
                .addScenario(Scenario.builder().name("No retry").build()).build();
        Feature ok = Feature.builder().name("F")
                .addScenario(Scenario.builder().name("Ok").addTag(Tag.of("Retry", Map.of("maxAttempts", 1))).build()).build();
        Feature critical = Feature.builder().name("F")
                .addScenario(Scenario.builder().name("Crit").addTag(Tag.of("Retry", Map.of("critical", true))).build()).build();

        assertThat(query.matches(ModelQueryTarget.of(missing, missing.scenarios().get(0)))).isFalse();
        assertThat(query.matches(ModelQueryTarget.of(ok, ok.scenarios().get(0)))).isTrue();
        assertThat(query.matches(ModelQueryTarget.of(critical, critical.scenarios().get(0)))).isFalse();
    }

    @ParameterizedTest
    @CsvSource(delimiterString = "=>", quoteCharacter = '`', value = {
            "@a or @b and @c => (@a or (@b and @c))",
            "@a and @b or @c => ((@a and @b) or @c)",
            "(@a or @b) and @c => ((@a or @b) and @c)",
            "@a @b => (@a and @b)",
            "@smoke feature:Checkout => (@smoke and feature:Checkout)",
            "not @a and @b => (not (@a) and @b)",
            "!@a || @b && @c => (not (@a) or (@b and @c))",
            "NOT not @a => @a",
            "@Retry(maxAttempts >= 3, critical = true) => (@Retry(maxAttempts >= 3) and @Retry(critical = true))",
            "@Smoke AND @Retry(maxAttempts >= 2) AND NOT @wip => (@Smoke and @Retry(maxAttempts >= 2) and not (@wip))",
            "@Retry(maxAttempts >= 3 OR critical = true) => (@Retry(maxAttempts >= 3) or @Retry(critical = true))",
            "@Retry(maxAttempts >= 2 AND NOT critical = true) => (@Retry(maxAttempts >= 2) and not (@Retry(critical = true)))",
            "@Retry(NOT critical = true) => (@Retry and not (@Retry(critical = true)))",
            "@Retry(NOT NOT critical = true) => @Retry(critical = true)",
            "@Retry(maxAttempts >= 3, (delayMs > 0 OR critical = true))"
                    + " => (@Retry(maxAttempts >= 3) and (@Retry(delayMs > 0) or @Retry(critical = true)))",
            "@Owners({ name = Julia, access = FULL }) => @Owners({ (name = Julia and access = FULL) })",
            "@Owners({ name = Julia AND access = FULL }) => @Owners({ (name = Julia and access = FULL) })",
            "@Owners({ name = Julia OR access = FULL }) => @Owners({ (name = Julia or access = FULL) })",
            "@Owners({ name = Julia AND (access = FULL OR access = LIMITED) })"
                    + " => @Owners({ (name = Julia and (access = FULL or access = LIMITED)) })",
            "@Owners({ NOT access = FULL }) => @Owners({ not (access = FULL) })",
            "@Owners({ NOT NOT access = FULL }) => @Owners({ access = FULL })",
            "@Audit(by = { id = U100 AND meta = { region = EU OR tier <= 2 } })"
                    + " => @Audit(by = { (id = U100 and meta = { (region = EU or tier <= 2) }) })",
    })
    void appliesPrecedenceAndImplicitAnd(String query, String expected) {
        assertThat(parsed(query)).isEqualTo(expected);
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "@smoke and not @slow",
            "(@a or @b) and not (@c)",
            "@Priority(>= 2) and @Jira(\"PAY 402\")",
            "@Retry(reason ~= \"^net\") or @Owner(team != core)",
            "feature:\"Card Checkout\" and scenario:Buy* and rule:Tiers",
            "file:**/checkout/** and step:\"<count> items\" and is:outline",
            "\"and\" or 'with \"quotes\"' or plain",
            "*",
            "\"*\"",
            "not (*)",
            "@Gate(not = ie)",
            "@Audit(by.role = admin)",
            "@Owners({ name = Julia and (access = FULL or access = LIMITED) })",
            "@Owners({ not (access = FULL) })",
            "@Owners({})",
            "@Audit(by = { id = U100 and meta = { region = EU or tier <= 2 } })",
            "@Issues({ \"101\" })",
            "@Retry(maxAttempts >= 2 or not (critical = true))",
            "@Retry(not (critical = true))",
            "@Owners(\"{a}b\")",
            "@Owners({ not = ie })",
            "@Owners({ not {} })",
            "@Owners(not {})",
    })
    void rendersTextItReadsBack(String query) {
        QueryExpression expression = QueryLanguageParser.parse(query);

        assertThat(QueryLanguageParser.parse(expression.toString())).isEqualTo(expression);
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', quoteCharacter = '`', value = {
            "@smoke and                         | Expected a term                                    | 10",
            "(@a or @b                          | Expected ')' to close the '('                      | 9",
            "@a)                                | Unexpected ')'                                     | 2",
            "not                                | Expected a term                                    | 3",
            "@a , @b                            | Unexpected ','                                     | 3",
            "@                                  | Expected a tag name after '@'                      | 0",
            "@Retry(maxAttempts >               | Expected a value                                   | 20",
            "@Retry(x = 1                       | Expected ')' to close the arguments                | 12",
            "@Priority >=                       | Expected a value                                   | 12",
            "featur:Checkout                    | Unknown selector 'featur:'                         | 0",
            "feature:\"\"                       | Expected a value after 'feature:'                  | 8",
            "tag:smoke                          | Unknown selector 'tag:'                            | 0",
            "path:a                             | Unknown selector 'path:'                           | 0",
            "is:rule                            | Unknown kind 'is:rule'                             | 3",
            "@Retry(x == 1)                     | Unknown operator '=='                              | 9",
            "is:background                      | Unknown kind 'is:background'                       | 3",
            "\"open                             | Unterminated string                                | 0",
            "@Jira ~= \"(\"                     | Invalid regular expression '('                     | 9",
            ">= 2                               | Unexpected '>='                                    | 0",
            "@Owners({ a = 1, b = 2 OR c = 3 }) | Cannot mix ',' and 'OR' without parentheses        | 23",
            "@Owners({ a = 1 OR b = 2, c = 3 }) | Cannot mix ',' and 'OR' without parentheses        | 24",
            "@Retry(a = 1, b = 2 OR c = 3)      | Cannot mix ',' and 'OR' without parentheses        | 20",
            "@Retry(a = 1 OR b = 2, c = 3)      | Cannot mix ',' and 'OR' without parentheses        | 21",
            "@Owners({ name = Julia)            | Expected '}' to close the '{'                      | 22",
            "@Audit(by != { id = 1 })           | Object filter '{...}' only supports '='            | 10",
            "@Owners != { name = Julia }        | Object filter '{...}' only supports '='            | 8",
            "@Audit(.role = admin)              | Invalid attribute path '.role'                     | 7",
            "@Audit(by. = admin)                | Invalid attribute path 'by.'                       | 7",
            "@Audit(by..role = admin)           | Invalid attribute path 'by..role'                  | 7",
            "@Owners({ a..b = 1 })              | Invalid attribute path 'a..b'                      | 10",
            "{ name = Julia }                   | Unexpected '{'                                     | 0",
            "@smoke }                           | Unexpected '}'                                     | 7",
            "@Owners({ name ~= \"(\" })          | Invalid regular expression '('                     | 18",
    })
    void rejectsMalformedText(String query, String message, int position) {
        assertThatThrownBy(() -> QueryLanguageParser.parse(query))
                .isInstanceOfSatisfying(QuerySyntaxException.class, e -> {
                    assertThat(e.getMessage()).contains(message);
                    assertThat(e.position()).isEqualTo(position);
                    assertThat(e.query()).isEqualTo(query);
                });
    }

    @Test
    void refusesNestingDeeperThanItsLimitInsteadOfOverflowing() {
        int deep = QueryLanguageParser.MAX_DEPTH + 1;
        String parentheses = "(".repeat(deep) + "@a" + ")".repeat(deep);
        String negations = "not ".repeat(deep * 2) + "@a";
        String tagGroups = "@T(" + "(".repeat(deep) + "x = 1" + ")".repeat(deep) + ")";
        String objects = "@T(" + "a = {".repeat(deep) + "b = 1" + "}".repeat(deep) + ")";
        for (String query : List.of(parentheses, negations, tagGroups, objects, "(".repeat(100_000))) {
            assertThatThrownBy(() -> QueryLanguageParser.parse(query)).as(query.substring(0, 12))
                    .isInstanceOf(QuerySyntaxException.class)
                    .hasMessageContaining("nests more than " + QueryLanguageParser.MAX_DEPTH + " levels deep");
        }
        int allowed = QueryLanguageParser.MAX_DEPTH - 1;
        assertThat(QueryLanguageParser.parse("(".repeat(allowed) + "@a" + ")".repeat(allowed))).hasToString("@a");
    }

    @Test
    void aLongChainRendersAsOneGroupItReadsBack() {
        String or = String.join(" or ", IntStream.range(0, 5_000).mapToObj(i -> "@t" + i).toList());
        String objects = "@T({ " + String.join(" or ", IntStream.range(0, 5_000).mapToObj(i -> "a = " + i).toList())
                + " })";
        for (String query : List.of(or, objects)) {
            QueryExpression expression = QueryLanguageParser.parse(query);

            assertThat(expression.toString()).doesNotContain("((");
            assertThat(QueryLanguageParser.parse(expression.toString())).hasToString(expression.toString());
        }
    }
}
