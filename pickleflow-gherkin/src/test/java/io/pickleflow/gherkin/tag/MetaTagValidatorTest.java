package io.pickleflow.gherkin.tag;

import io.pickleflow.gherkin.DefaultGherkin;
import io.pickleflow.gherkin.jvm.TagTypes;
import io.pickleflow.gherkin.syntax.tag.MetaTagValidator;
import io.pickleflow.gherkin.model.tag.Meta;
import io.pickleflow.gherkin.model.tag.MetaTagViolation;
import io.pickleflow.gherkin.model.tag.MetaTarget;
import io.pickleflow.gherkin.model.Feature;
import io.pickleflow.gherkin.api.Gherkin;
import io.pickleflow.gherkin.model.tag.MetaTagViolation.Kind;
import org.junit.jupiter.api.Test;

import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class MetaTagValidatorTest {

    @Meta(targets = {MetaTarget.SCENARIO})
    @Retention(RetentionPolicy.RUNTIME)
    @interface Retry {
        int maxAttempts();
    }

    @Meta(targets = {MetaTarget.FEATURE, MetaTarget.SCENARIO}, repeatable = true)
    @Retention(RetentionPolicy.RUNTIME)
    @interface Issue {
        String value();
    }

    @Meta(deprecatedReason = "use @Owner")
    @Retention(RetentionPolicy.RUNTIME)
    @interface Team {
        String value();
    }

    private static final MetaTagValidator VALIDATOR = MetaTagValidator.of(List.of(TagTypes.of(Retry.class), TagTypes.of(Issue.class), TagTypes.of(Team.class)));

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
                        org.assertj.core.groups.Tuple.tuple(Kind.NOT_ALLOWED_HERE, "Retry", MetaTarget.FEATURE),
                        org.assertj.core.groups.Tuple.tuple(Kind.DEPRECATED, "Team", MetaTarget.FEATURE),
                        org.assertj.core.groups.Tuple.tuple(Kind.REPEATED, "Retry", MetaTarget.SCENARIO),
                        org.assertj.core.groups.Tuple.tuple(Kind.INVALID, "Retry", MetaTarget.SCENARIO));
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

    @Test
    void refusesTypesThatAreNotMetaTags() {
        assertThatThrownBy(() -> MetaTagValidator.of(List.of(TagTypes.of(Retention.class))))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
