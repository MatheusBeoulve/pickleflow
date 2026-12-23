package io.github.pickleflow.gherkin.tag;

import io.github.pickleflow.gherkin.DefaultGherkin;
import io.github.pickleflow.gherkin.model.Feature;
import io.github.pickleflow.gherkin.model.tag.AttributeType;
import io.github.pickleflow.gherkin.model.tag.MetaTagViolation;
import io.github.pickleflow.gherkin.model.tag.MetaTagViolation.Kind;
import io.github.pickleflow.gherkin.model.tag.MetaTarget;
import io.github.pickleflow.gherkin.model.tag.TagType;
import io.github.pickleflow.gherkin.syntax.tag.MetaTagValidator;
import org.junit.jupiter.api.Test;

import java.util.List;

import static io.github.pickleflow.gherkin.model.tag.AttributeType.Kind.INT;
import static io.github.pickleflow.gherkin.model.tag.AttributeType.Kind.STRING;
import static io.github.pickleflow.gherkin.model.testing.TagTypeBuilder.tagType;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.groups.Tuple.tuple;

class MetaTagValidatorTest {

    private static final TagType RETRY = tagType("Retry")
            .targets(MetaTarget.SCENARIO)
            .attribute("maxAttempts", AttributeType.of(INT))
            .build();

    private static final TagType ISSUE = tagType("Issue")
            .targets(MetaTarget.FEATURE, MetaTarget.SCENARIO)
            .repeatable()
            .attribute("value", AttributeType.of(STRING))
            .build();

    private static final TagType TEAM = tagType("Team")
            .deprecated("use @Owner")
            .attribute("value", AttributeType.of(STRING))
            .build();

    private static final MetaTagValidator VALIDATOR = MetaTagValidator.of(List.of(RETRY, ISSUE, TEAM));

    private static final Feature FEATURE = DefaultGherkin.standard().parse("""
            # extended: true
            @Retry(maxAttempts = 3) @Team("core") @smoke
            Feature: Checkout

              @Retry(maxAttempts = 2) @Retry(maxAttempts = 3) @Issue("1") @Issue("2")
              Scenario: Pays
                Given a cart

              @Retry(maxAttempts = "many") @Unknown(level = 1)
              Scenario: Fails
                Given a cart
            """, null).get(0);

    @Test
    void reportsWrongTargetsRepeatsInvalidAttributesAndDeprecations() {
        List<MetaTagViolation> violations = VALIDATOR.validate(FEATURE);

        assertThat(violations).extracting(MetaTagViolation::kind, MetaTagViolation::tag, MetaTagViolation::target)
                .containsExactly(
                        tuple(Kind.NOT_ALLOWED_HERE, "Retry", MetaTarget.FEATURE),
                        tuple(Kind.DEPRECATED, "Team", MetaTarget.FEATURE),
                        tuple(Kind.REPEATED, "Retry", MetaTarget.SCENARIO),
                        tuple(Kind.INVALID, "Retry", MetaTarget.SCENARIO));
        assertThat(violations.get(2).line()).isEqualTo(5);
        assertThat(violations.get(2).column()).isEqualTo(27);
        assertThat(violations.get(0)).hasToString("line 2:1: @Retry (NOT_ALLOWED_HERE): @Retry is allowed on [SCENARIO], "
                + "not on a feature");
    }

    @Test
    void acceptsOnlyTagsWithASchemaWhenStrict() {
        assertThat(VALIDATOR.validate(FEATURE)).noneMatch(violation -> violation.kind() == Kind.UNKNOWN);
        assertThat(VALIDATOR.strict().validate(List.of(FEATURE)))
                .filteredOn(violation -> violation.kind() == Kind.UNKNOWN)
                .extracting(MetaTagViolation::tag).containsExactly("smoke", "Unknown");
        assertThat(VALIDATOR.strict(true).validate(List.of(FEATURE)))
                .filteredOn(violation -> violation.kind() == Kind.UNKNOWN)
                .extracting(MetaTagViolation::tag).containsExactly("Unknown");
    }
}
