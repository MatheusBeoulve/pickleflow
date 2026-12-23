package io.github.pickleflow.gherkin.model.query;

import io.github.pickleflow.gherkin.model.Examples;
import io.github.pickleflow.gherkin.model.Feature;
import io.github.pickleflow.gherkin.model.Rule;
import io.github.pickleflow.gherkin.model.Scenario;
import io.github.pickleflow.gherkin.model.Tag;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.regex.PatternSyntaxException;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class TagQueryExpressionTest {

    private static boolean value(Tag tag, TagOperator operator, String value) {
        return TagQueryExpression.value(tag.nameWithoutPrefix(), operator, value).matchesTag(tag);
    }

    @Test
    void comparesNumbersNumericallyAndTextIgnoringCase() {
        Tag priority = Tag.of("Priority", 2);
        Tag env = Tag.of("Env", "Staging");

        assertThat(value(priority, TagOperator.EQUALS, "2.0")).isTrue();
        assertThat(value(priority, TagOperator.NOT_EQUALS, "2.0")).isFalse();
        assertThat(value(priority, TagOperator.GREATER, "1")).isTrue();
        assertThat(value(priority, TagOperator.GREATER_OR_EQUAL, "2")).isTrue();
        assertThat(value(priority, TagOperator.LESS, "2")).isFalse();
        assertThat(value(priority, TagOperator.LESS_OR_EQUAL, "2")).isTrue();
        assertThat(value(env, TagOperator.EQUALS, "staging")).isTrue();
        assertThat(value(env, TagOperator.NOT_EQUALS, "prod")).isTrue();
        // Ordering needs numbers on both sides
        assertThat(value(env, TagOperator.GREATER, "a")).isFalse();
        assertThat(value(env, TagOperator.MATCHES, "^Stag")).isTrue();
        assertThat(value(env, TagOperator.MATCHES, "^stag")).isFalse();
    }

    @Test
    void comparesListsElementWise() {
        Tag environments = Tag.of("Environments", List.of("staging", "prod"));

        assertThat(value(environments, TagOperator.EQUALS, "prod")).isTrue();
        assertThat(value(environments, TagOperator.NOT_EQUALS, "prod")).isFalse();
        assertThat(value(environments, TagOperator.NOT_EQUALS, "qa")).isTrue();
        assertThat(value(environments, TagOperator.MATCHES, "^pr")).isTrue();
    }

    @Test
    void comparesAttributesAndNeverMatchesMissingOnes() {
        Tag retry = Tag.of("Retry", Map.of("maxAttempts", 3, "critical", true));
        TagQueryExpression attempts = TagQueryExpression.attribute("Retry", "maxAttempts", TagOperator.GREATER, "2");

        assertThat(attempts.matchesTag(retry)).isTrue();
        assertThat(TagQueryExpression.attribute("Retry", "critical", TagOperator.EQUALS, "TRUE").matchesTag(retry)).isTrue();
        assertThat(TagQueryExpression.attribute("Retry", "reason", TagOperator.NOT_EQUALS, "x").matchesTag(retry)).isFalse();
        assertThat(attempts.matchesTag(Tag.of("Other", Map.of("maxAttempts", 3)))).isFalse();
        assertThat(TagQueryExpression.value("smoke", TagOperator.EQUALS, "x").matchesTag(Tag.of("smoke"))).isFalse();
    }

    @Test
    void decidesComparisonsAtTheNearestLevelCarryingTheTag() {
        Scenario own = Scenario.builder().name("Own").addTag(Tag.of("Priority", 1)).build();
        Scenario inherited = Scenario.builder().name("Inherited").build();
        Scenario inRule = Scenario.builder().name("In rule").build();
        Rule rule = Rule.builder().name("R").addTag(Tag.of("Priority", 5)).addScenario(inRule).build();
        Feature feature = Feature.builder().name("F").addTag(Tag.of("Priority", 3))
                .addScenario(own).addScenario(inherited).addRule(rule).build();
        TagQueryExpression atLeastTwo = TagQueryExpression.value("Priority", TagOperator.GREATER_OR_EQUAL, "2");

        assertThat(atLeastTwo.matches(ModelQueryTarget.of(feature, own))).isFalse();
        assertThat(atLeastTwo.matches(ModelQueryTarget.of(feature, inherited))).isTrue();
        assertThat(atLeastTwo.matches(ModelQueryTarget.of(feature, inRule))).isTrue();
        assertThat(TagQueryExpression.value("Priority", TagOperator.EQUALS, "3").matches(ModelQueryTarget.of(feature, inRule)))
                .isFalse();
        // Presence looks at every level
        assertThat(TagQueryExpression.present("@priority").matches(ModelQueryTarget.of(feature, own))).isTrue();

        // Examples overrides Scenario
        Scenario outline = Scenario.builder()
                .name("Outline")
                .addTag(Tag.of("Priority", 1))
                .addExamples(Examples.builder().addTag(Tag.of("Priority", 3)).headers("x").addRow("1").build())
                .build();
        Feature withOutline = Feature.builder().name("F2").addScenario(outline).build();
        ModelQueryTarget outlineTarget = ModelQueryTarget.of(withOutline, outline);
        assertThat(TagQueryExpression.value("Priority", TagOperator.EQUALS, "3").matches(outlineTarget)).isTrue();
        assertThat(TagQueryExpression.value("Priority", TagOperator.EQUALS, "1").matches(outlineTarget)).isFalse();
        assertThat(TagQueryExpression.value("Priority", TagOperator.NOT_EQUALS, "3").matches(outlineTarget)).isFalse();
    }

    @Test
    void navigatesDottedPathsWithoutStringifyingMaps() {
        Tag audit = Tag.of("Audit", Map.of(
                "by", Map.of("id", "U100", "role", "admin", "meta", Map.of("region", "EU", "tier", 1)),
                "owners", List.of(Map.of("name", "Roberto"), Map.of("name", "Julia"))));
        Tag dottedKey = Tag.of("Config", Map.of("env.target", "prod"));

        assertThat(TagQueryExpression.attribute("Audit", "by.role", TagOperator.EQUALS, "ADMIN").matchesTag(audit)).isTrue();
        assertThat(TagQueryExpression.attribute("Audit", "by.meta.region", TagOperator.EQUALS, "eu").matchesTag(audit)).isTrue();
        assertThat(TagQueryExpression.attribute("Audit", "owners.name", TagOperator.EQUALS, "Julia").matchesTag(audit)).isTrue();
        assertThat(TagQueryExpression.attribute("Audit", "owners.name", TagOperator.NOT_EQUALS, "Bob").matchesTag(audit))
                .isTrue();
        assertThat(TagQueryExpression.attribute("Audit", "owners.name", TagOperator.NOT_EQUALS, "Julia").matchesTag(audit))
                .isFalse();
        assertThat(TagQueryExpression.attribute("Config", "env.target", TagOperator.EQUALS, "prod").matchesTag(dottedKey))
                .isTrue();

        // Missing path never matches, even with !=, and Map values never match via Map.toString()
        assertThat(TagQueryExpression.attribute("Audit", "by.missing", TagOperator.NOT_EQUALS, "x").matchesTag(audit)).isFalse();
        assertThat(TagQueryExpression.attribute("Audit", "missing.deep", TagOperator.NOT_EQUALS, "x").matchesTag(audit))
                .isFalse();
        assertThat(TagQueryExpression.attribute("Audit", "by", TagOperator.MATCHES, "U100").matchesTag(audit)).isFalse();
        assertThat(TagQueryExpression.attribute("Audit", "by", TagOperator.NOT_EQUALS, "x").matchesTag(audit)).isFalse();
        assertThat(TagQueryExpression.attribute("Audit", "owners", TagOperator.NOT_EQUALS, "x").matchesTag(audit)).isFalse();
    }

    @Test
    void matchesNestedObjectsAndRespectsEffectiveTagOverrides() {
        Tag owners = Tag.of("Owners", List.of(
                Map.of("name", "Roberto da Silva", "access", "FULL", "meta", Map.of("region", "US", "tier", 3)),
                Map.of("name", "Julia", "access", "LIMITED", "meta", Map.of("region", "EU", "tier", 1))));
        Tag audit = Tag.of("Audit", Map.of(
                "by", Map.of("id", "U100", "meta", Map.of("region", "EU", "tier", 2))));
        Tag issues = Tag.of("Issues", List.of(Map.of("value", "101"), Map.of("value", "102")));

        TagObjectFilter nameJulia = TagObjectFilter.attribute("name", TagOperator.EQUALS, "Julia");
        TagObjectFilter accessFull = TagObjectFilter.attribute("access", TagOperator.EQUALS, "FULL");
        TagObjectFilter accessLimited = TagObjectFilter.attribute("access", TagOperator.EQUALS, "LIMITED");

        assertThat(TagQueryExpression.object("Owners", nameJulia.and(accessFull)).matchesTag(owners)).isFalse();
        assertThat(TagQueryExpression.object("Owners", nameJulia.or(accessFull)).matchesTag(owners)).isTrue();
        assertThat(TagQueryExpression.object("Owners", nameJulia.and(accessFull.or(accessLimited))).matchesTag(owners))
                .isTrue();
        assertThat(TagQueryExpression.object("Owners", accessFull.not()).matchesTag(owners)).isTrue();
        assertThat(QueryExpressions.not(TagQueryExpression.object("Owners", accessFull)).matches(
                ModelQueryTarget.of(Feature.builder().name("F").addTag(owners).build()))).isFalse();

        TagObjectFilter byFilter = TagObjectFilter.attribute("id", TagOperator.EQUALS, "U100")
                .and(TagObjectFilter.object("meta",
                        TagObjectFilter.attribute("region", TagOperator.EQUALS, "EU")
                                .or(TagObjectFilter.attribute("tier", TagOperator.LESS_OR_EQUAL, "2"))));
        assertThat(TagQueryExpression.object("Audit", "by", byFilter).matchesTag(audit)).isTrue();
        assertThat(TagQueryExpression.object("Issues", TagObjectFilter.value(TagOperator.EQUALS, "102")).matchesTag(issues))
                .isTrue();
        assertThat(TagQueryExpression.object("Owners", TagObjectFilter.any()).matchesTag(owners)).isTrue();
        assertThat(TagQueryExpression.object("Owners", TagObjectFilter.any()).matchesTag(Tag.of("Owners", List.of())))
                .isFalse();
        assertThat(TagQueryExpression.object("Owners", TagObjectFilter.any()).matchesTag(Tag.of("Owners", "scalar")))
                .isFalse();

        // Nearest level override applies to object filters too
        Scenario overridden = Scenario.builder().name("Overridden")
                .addTag(Tag.of("Owners", List.of(Map.of("name", "Bob", "access", "LIMITED"))))
                .build();
        Scenario inherited = Scenario.builder().name("Inherited").build();
        Feature feature = Feature.builder().name("F")
                .addTag(owners)
                .addScenario(overridden)
                .addScenario(inherited)
                .build();
        QueryExpression hasJulia = TagQueryExpression.object("Owners", nameJulia);
        assertThat(hasJulia.matches(ModelQueryTarget.of(feature, overridden))).isFalse();
        assertThat(hasJulia.matches(ModelQueryTarget.of(feature, inherited))).isTrue();
    }

    @Test
    void rendersAsQueryText() {
        assertThat(TagQueryExpression.present("@smoke").toString()).isEqualTo("@smoke");
        assertThat(TagQueryExpression.value("Jira", TagOperator.EQUALS, "PAY-402").toString()).isEqualTo("@Jira(PAY-402)");
        assertThat(TagQueryExpression.value("Owner", TagOperator.EQUALS, "Core Team").toString())
                .isEqualTo("@Owner(\"Core Team\")");
        assertThat(TagQueryExpression.value("Priority", TagOperator.GREATER_OR_EQUAL, "2").toString())
                .isEqualTo("@Priority(>= 2)");
        assertThat(TagQueryExpression.attribute("Retry", "maxAttempts", TagOperator.LESS, "3").toString())
                .isEqualTo("@Retry(maxAttempts < 3)");
        assertThat(TagQueryExpression.object("Owners",
                TagObjectFilter.attribute("name", TagOperator.EQUALS, "Julia")).toString())
                .isEqualTo("@Owners({ name = Julia })");
        assertThat(TagQueryExpression.object("Owners", TagObjectFilter.any()).toString())
                .isEqualTo("@Owners({})");
        assertThat(TagQueryExpression.object("Audit", "by",
                TagObjectFilter.attribute("id", TagOperator.EQUALS, "U100")).toString())
                .isEqualTo("@Audit(by = { id = U100 })");
    }

    @Test
    void rejectsInvalidArguments() {
        assertThatThrownBy(() -> TagQueryExpression.present("@")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> TagQueryExpression.present("a/b")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> TagQueryExpression.attribute("Tag", " ", TagOperator.EQUALS, "x"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> TagQueryExpression.object("Tag", " ", TagObjectFilter.any()))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> TagQueryExpression.value("Jira", TagOperator.MATCHES, "("))
                .isInstanceOf(PatternSyntaxException.class);
    }
}
