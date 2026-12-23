package io.pickleflow.gherkin.tag;

import io.pickleflow.gherkin.DefaultGherkin;
import io.pickleflow.gherkin.annotation.api.Meta;
import io.pickleflow.gherkin.jvm.TagBinder;
import io.pickleflow.gherkin.jvm.TagTypes;
import io.pickleflow.gherkin.model.Feature;
import io.pickleflow.gherkin.model.query.ModelQueryTarget;
import io.pickleflow.gherkin.model.tag.MetaTagException;
import io.pickleflow.gherkin.model.tag.MetaTagViolation;
import io.pickleflow.gherkin.model.tag.MetaTagViolation.Kind;
import io.pickleflow.gherkin.model.tag.MetaTarget;
import io.pickleflow.gherkin.model.tag.TagValues;
import io.pickleflow.gherkin.syntax.tag.MetaTagValidator;
import org.junit.jupiter.api.Test;

import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.groups.Tuple.tuple;

class TagTypeTest {

    @Meta(targets = {MetaTarget.SCENARIO})
    @Retention(RetentionPolicy.RUNTIME)
    @interface Retry {
        int maxAttempts() default 3;
    }

    @Meta(aliases = {"Dono", "Propietario"})
    @Retention(RetentionPolicy.RUNTIME)
    @interface Owner {
        String team();
    }

    @Test
    void reportsAndRefusesUnknownAttributes() {
        Feature feature = DefaultGherkin.standard().parse("""
                # extended: true
                Feature: Checkout
                  @Retry(maxAtempts = 5)
                  Scenario: Pays
                    Given a cart
                """, null).get(0);

        assertThat(MetaTagValidator.of(List.of(TagTypes.of(Retry.class))).validate(feature)).singleElement()
                .satisfies(violation -> {
                    assertThat(violation.kind()).isEqualTo(Kind.UNKNOWN_ATTRIBUTE);
                    assertThat(violation.message()).isEqualTo("@Retry has no attribute 'maxAtempts'");
                });
        assertThat(TagValues.unknownAttributes(TagTypes.of(Retry.class), TagSyntax.parse("@Retry(maxAtempts = 5)")))
                .containsExactly("maxAtempts");
        assertThat(TagValues.unknownAttributes(TagTypes.of(Owner.class), TagSyntax.parse("@Owner(\"core\")"))).isEmpty();
        assertThatThrownBy(() -> TagBinder.bind(Retry.class, TagSyntax.parse("@Retry(maxAtempts = 5)")))
                .isInstanceOf(MetaTagException.class).hasMessageContaining("no attribute maxAtempts");
    }

    @Test
    void findsTagsByTheirAliasesAndAddedNames() {
        Feature feature = DefaultGherkin.standard().parse("""
                # extended: true
                @Dono(team = "core") @Reintentar(maxAttempts = 2)
                Feature: Checkout
                  Scenario: Pays
                    Given a cart
                """, null).get(0);

        assertThat(TagTypes.of(Owner.class).names()).containsExactly("Owner", "Dono", "Propietario");
        assertThat(TagBinder.find(ModelQueryTarget.of(feature), Owner.class)).get().extracting(Owner::team).isEqualTo("core");
        assertThat(MetaTagValidator.of(List.of(TagTypes.of(Owner.class), TagTypes.of(Retry.class)))
                .alias("Reintentar", TagTypes.of(Retry.class)).strict().validate(feature))
                .extracting(MetaTagViolation::kind, MetaTagViolation::tag)
                .containsExactly(tuple(Kind.NOT_ALLOWED_HERE, "Reintentar"));
        assertThat(MetaTagValidator.of(List.of(TagTypes.of(Owner.class), TagTypes.of(Retry.class))).strict().validate(feature))
                .extracting(MetaTagViolation::kind, MetaTagViolation::tag)
                .containsExactly(tuple(Kind.UNKNOWN, "Reintentar"));
        assertThatThrownBy(() -> MetaTagValidator.of(List.of(TagTypes.of(Owner.class)))
                .alias("Reintentar", TagTypes.of(Retry.class)))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Meta
    @Retention(RetentionPolicy.RUNTIME)
    @interface Numbers {
        int i() default 0;

        long l() default 0;

        short s() default 0;

        double d() default 0;

        float f() default 0;
    }

    @Test
    void bindsNumbersOnlyWithoutLosingAnything() {
        Numbers exact = TagBinder.bind(Numbers.class,
                TagSyntax.parse("@Numbers(i = \"3\", l = 5000000000, s = 2.0, d = 1.5, f = 0.25)"));
        assertThat(exact.i()).isEqualTo(3);
        assertThat(exact.l()).isEqualTo(5_000_000_000L);
        assertThat(exact.s()).isEqualTo((short) 2);
        assertThat(exact.d()).isEqualTo(1.5);
        assertThat(exact.f()).isEqualTo(0.25f);

        for (String lossy : List.of("@Numbers(i = 9999999999)", "@Numbers(i = 1.5)", "@Numbers(l = 1.9)",
                "@Numbers(s = 40000)", "@Numbers(i = true)", "@Numbers(i = \"x\")", "@Numbers(d = 1e400)",
                "@Numbers(f = 1e40)")) {
            assertThatThrownBy(() -> TagBinder.bind(Numbers.class, TagSyntax.parse(lossy))).as(lossy)
                    .isInstanceOf(MetaTagException.class);
        }
        Feature feature = DefaultGherkin.standard().parse("# extended: true\n@Numbers(i = 1.5)\nFeature: x\n", null)
                .get(0);
        assertThat(MetaTagValidator.of(List.of(TagTypes.of(Numbers.class))).validate(feature)).singleElement()
                .satisfies(violation -> {
                    assertThat(violation.kind()).isEqualTo(Kind.INVALID);
                    assertThat(violation.message()).contains("'1.5' is not a whole number in the range of int");
                });
    }
}
