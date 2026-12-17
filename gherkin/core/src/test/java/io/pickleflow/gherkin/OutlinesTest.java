package io.pickleflow.gherkin;

import io.pickleflow.expression.api.ExpressionContext;
import io.pickleflow.gherkin.api.Gherkin;
import io.pickleflow.gherkin.model.Examples;
import io.pickleflow.gherkin.model.Feature;
import io.pickleflow.gherkin.model.Location;
import io.pickleflow.gherkin.model.Scenario;
import io.pickleflow.gherkin.model.Tag;
import io.pickleflow.gherkin.model.query.ScenarioQuery;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;

class OutlinesTest {

    private static final Feature FEATURE = DefaultGherkin.standard().parse("""
            # extended: true
            @Domain("Billing")
            Feature: Pricing

              Scenario: Plain
                Given nothing to expand

              @Smoke
              Scenario Outline: Discount for <kind>
                Given a <kind> customer of "${<env>.url}"
                And the prices:
                  | item   | price   |
                  | <item> | <price> |
                Then the receipt is:
                  \"\"\"
                  <kind> pays <price> <unknown>
                  \"\"\"

                @Members
                Examples:
                  | kind   | env     | item | price |
                  | member | staging | book | 90    |
                  | vip    | prod    | pen  | 80    |

                Examples: none

              Rule: Refunds
                Scenario Outline: Refund <amount>
                  Given a refund of <amount>
                  Examples:
                    | amount |
                    | 5      |
            """, null).get(0);

    @Test
    void expandsEachRowIntoAScenario() {
        Scenario outline = FEATURE.scenarios().get(1);
        List<Scenario> scenarios = Outlines.expand(outline);

        assertThat(scenarios).extracting(Scenario::name).containsExactly("Discount for member", "Discount for vip");
        Scenario member = scenarios.get(0);
        assertThat(member.isOutline()).isFalse();
        assertThat(member.keyword()).isEqualTo("Scenario Outline");
        assertThat(member.tags()).extracting(Tag::nameWithoutPrefix).containsExactly("Smoke", "Members");
        assertThat(member.steps().get(0).text()).isEqualTo("a member customer of \"${staging.url}\"");
        assertThat(member.steps().get(1).dataTable().rows()).containsExactly(List.of("item", "price"), List.of("book", "90"));
        assertThat(member.steps().get(2).docString().content()).isEqualTo("member pays 90 <unknown>");
        Examples members = outline.examples().get(0);
        assertThat(member.location()).isEqualTo(members.rowLocation(0)).isEqualTo(new Location(22, 7));
        assertThat(scenarios.get(1).location()).isEqualTo(new Location(23, 7));
        assertThat(member.origin().outline()).isSameAs(outline);
        assertThat(member.origin().examples()).isSameAs(members);
        assertThat(member.origin().number()).isEqualTo(1);
        assertThat(member.origin().values()).containsExactly(Map.entry("kind", "member"),
                Map.entry("env", "staging"), Map.entry("item", "book"), Map.entry("price", "90"));
        assertThat(scenarios.get(1).origin().index()).isEqualTo(1);
        assertThat(outline.origin()).isNull();
        assertThat(Outlines.expand(FEATURE.scenarios().get(0))).containsExactly(FEATURE.scenarios().get(0));
        assertThat(ScenarioQuery.from(List.of(Outlines.expand(FEATURE))).outlines().find())
                .extracting(Scenario::name)
                .contains("Discount for member", "Discount for vip");
    }

    @Test
    void expandsWholeFeaturesBeforeTheirValuesAreResolved() {
        Gherkin gherkin = DefaultGherkin.standard();
        Map<String, Object> vars = Map.of("staging.url", "https://staging", "prod.url", "https://prod");
        ExpressionContext context = new ExpressionContext() {
            @Override
            public Optional<Object> variable(String name) {
                return Optional.ofNullable(vars.get(name));
            }

            @Override
            public Optional<Object> bean(String name) {
                return Optional.empty();
            }

            @Override
            public boolean restricted() {
                return false;
            }
        };
        Feature resolved = gherkin.interpolator().resolve(gherkin.expand(FEATURE), context);

        assertThat(resolved.scenarios()).extracting(Scenario::name)
                .containsExactly("Plain", "Discount for member", "Discount for vip");
        assertThat(resolved.scenarios().get(2).steps().get(0).text()).isEqualTo("a vip customer of \"https://prod\"");
        assertThat(resolved.rules().get(0).scenarios()).extracting(Scenario::name).containsExactly("Refund 5");
        assertThat(Outlines.substitute("<a> and <b>", Map.of("a", "1"))).isEqualTo("1 and <b>");
    }
}
