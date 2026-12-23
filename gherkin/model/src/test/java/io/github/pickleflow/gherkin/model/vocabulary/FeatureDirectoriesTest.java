package io.github.pickleflow.gherkin.model.vocabulary;

import io.github.pickleflow.gherkin.model.step.FeatureDirectories;
import io.github.pickleflow.gherkin.model.step.ParameterTypeSchema;
import io.github.pickleflow.gherkin.model.step.StepMatcher;
import io.github.pickleflow.gherkin.model.step.StepType;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Step definitions and parameter types limited to some feature directories, as package glue is: what a vocabulary
 * holds for each feature file.
 */
class FeatureDirectoriesTest {

    private static final StepType EVERYWHERE = StepType.of("Common#ready", StepType.Kind.GIVEN, "the shop is ready");
    private static final StepType SHOP = StepType.of("shop.Steps#pay", StepType.Kind.WHEN, "the shopper pays {amount}")
            .withFeatureDirectories(List.of("shop"));
    private static final StepType BANK = StepType.of("bank.Steps#pay", StepType.Kind.WHEN, "the client pays {amount}")
            .withFeatureDirectories(List.of("bank", "bank/card"));
    private static final ParameterTypeSchema CENTS = amount("Cents").withFeatureDirectories(List.of("shop"));
    private static final ParameterTypeSchema MONEY = amount("Money").withFeatureDirectories(List.of("bank"));
    private static final ParameterTypeSchema CARD = amount("Card").withFeatureDirectories(List.of("card"));

    private static ParameterTypeSchema amount(String type) {
        return new ParameterTypeSchema("{amount}", List.of("\\d+"), 0, "", type, "");
    }

    private static GherkinVocabulary vocabulary() {
        return GherkinVocabulary.builder().stepTypes(List.of(EVERYWHERE, SHOP, BANK))
                .parameterType(CENTS).parameterType(MONEY).build();
    }

    @Test
    void aDirectoryHoldsTheFeaturesItEnds() {
        assertThat(FeatureDirectories.holds(List.of(), "anything")).isTrue();
        assertThat(FeatureDirectories.holds(List.of("shop"), "src/test/resources/shop")).isTrue();
        assertThat(FeatureDirectories.holds(List.of("shop"), "shop")).isTrue();
        assertThat(FeatureDirectories.holds(List.of("shop"), "src/test/resources/shop/card")).isFalse();
        assertThat(FeatureDirectories.holds(List.of("shop"), "workshop")).isFalse();
        assertThat(FeatureDirectories.holds(List.of("shop"), null)).isTrue();
        assertThat(FeatureDirectories.holds(List.of(""), "anywhere/at/all")).isTrue();
        assertThat(FeatureDirectories.places(List.of(""), "anywhere")).isFalse();
        assertThat(FeatureDirectories.directoryOf("features/shop/cart.feature")).isEqualTo("features/shop");
        assertThat(FeatureDirectories.directoryOf("cart.feature")).isEmpty();
    }

    @Test
    void directoriesAreWrittenOneWay() {
        assertThat(SHOP.withFeatureDirectories(List.of("/shop/", "shop", "bank\\card", "bank//card")).featureDirectories())
                .containsExactly("shop", "bank/card");
        assertThatThrownBy(() -> SHOP.withFeatureDirectories(List.of("  ")))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void aFeatureGetsTheStepsAndParameterTypesOfItsDirectory() {
        GherkinVocabulary shop = vocabulary().forFeature("src/test/resources/shop");

        assertThat(shop.stepTypes()).containsExactly(EVERYWHERE, SHOP);
        assertThat(shop.parameterType("{amount}")).contains(CENTS);
        assertThat(shop.parameterType("{int}")).isPresent();
        assertThat(StepMatcher.of(shop.stepTypes(), shop.parameterTypes()).invalidSteps()).isEmpty();

        GherkinVocabulary bank = vocabulary().forFeature("bank/card");
        assertThat(bank.stepTypes()).containsExactly(EVERYWHERE, BANK);
        assertThat(bank.parameterType("{amount}")).isEmpty();

        assertThat(vocabulary().forFeature("elsewhere").stepTypes()).containsExactly(EVERYWHERE);
    }

    @Test
    void aFeatureWhosePlaceIsNotKnownGetsEveryStepAndOneParameterTypeForEachPlaceholder() {
        GherkinVocabulary unplaced = vocabulary().forFeature(null);

        assertThat(unplaced.stepTypes()).containsExactly(EVERYWHERE, SHOP, BANK);
        assertThat(unplaced.parameterTypes()).filteredOn(type -> type.placeholder().equals("{amount}"))
                .containsExactly(CENTS);
    }

    @Test
    void theMostSpecificParameterTypeIsTheOneMeant() {
        ParameterTypeSchema everywhere = amount("Plain");
        GherkinVocabulary vocabulary = GherkinVocabulary.builder()
                .parameterType(everywhere).parameterType(CARD).parameterType(MONEY.withFeatureDirectories(
                        List.of("bank/card"))).build();

        assertThat(vocabulary.parameterTypes()).contains(everywhere, CARD);
        assertThat(vocabulary.forFeature("x/bank/card").parameterType("{amount}"))
                .get().extracting(ParameterTypeSchema::type).isEqualTo("Money");
        assertThat(vocabulary.forFeature("y/card").parameterType("{amount}")).contains(CARD);
        assertThat(vocabulary.forFeature("z").parameterType("{amount}")).contains(everywhere);
    }

    @Test
    void aVocabularyWithNothingLimitedIsItsOwnForEveryFeature() {
        GherkinVocabulary plain = GherkinVocabulary.builder().stepTypes(List.of(EVERYWHERE)).build();

        assertThat(plain.forFeature("shop")).isSameAs(plain);
    }

    @Test
    void twoParameterTypesShareAPlaceholderOnlyWhereTheyDoNotBothApply() {
        assertThatThrownBy(() -> new GherkinVocabulary(GherkinVocabulary.standard().dialects(), List.of(), List.of(),
                List.of(CENTS, MONEY.withFeatureDirectories(List.of("shop"))), List.of(), List.of(), null))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("'shop'");
        assertThatThrownBy(() -> new GherkinVocabulary(GherkinVocabulary.standard().dialects(), List.of(), List.of(),
                List.of(amount("A"), amount("B")), List.of(), List.of(), null))
                .isInstanceOf(IllegalArgumentException.class);

        assertThat(GherkinVocabulary.builder().parameterType(CENTS).parameterType(CENTS.withSource(null))
                .build().parameterTypes()).filteredOn(type -> type.placeholder().equals("{amount}")).hasSize(1);
    }

    @Test
    void mergingKeepsEachDirectoryItsFirstParameterType() {
        GherkinVocabulary first = GherkinVocabulary.builder().parameterType(CENTS).build();
        GherkinVocabulary second = GherkinVocabulary.builder().parameterType(MONEY)
                .parameterType(amount("Late").withFeatureDirectories(List.of("shop"))).build();

        GherkinVocabulary merged = GherkinVocabulary.merge(List.of(first, second));

        assertThat(merged.parameterTypes()).filteredOn(type -> type.placeholder().equals("{amount}"))
                .containsExactly(CENTS, MONEY);
    }

    @Test
    void theDirectoriesAreWrittenAndReadBack() {
        Map<String, Object> data = Vocabularies.write(vocabulary());

        Vocabularies.Reading reading = Vocabularies.read(data);

        assertThat(reading.problems()).isEmpty();
        assertThat(reading.vocabulary().stepTypes()).containsExactly(EVERYWHERE, SHOP, BANK);
        assertThat(reading.vocabulary().parameterTypes()).contains(CENTS, MONEY);
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> steps = (List<Map<String, Object>>) data.get("stepTypes");
        assertThat(steps.get(0)).doesNotContainKey("featureDirectories");
        assertThat(steps.get(1)).containsEntry("featureDirectories", List.of("shop"));
    }

    @Test
    void aParameterTypeRepeatingAnotherWhereBothApplyIsReported() {
        Map<String, Object> data = new LinkedHashMap<>(Vocabularies.write(vocabulary()));
        @SuppressWarnings("unchecked")
        List<Object> params = new ArrayList<>((List<Object>) data.get("parameterTypes"));
        Map<String, Object> repeat = new LinkedHashMap<>();
        repeat.put("placeholder", "{amount}");
        repeat.put("regexps", List.of("\\d+"));
        repeat.put("featureDirectories", List.of("bank", "elsewhere"));
        params.add(repeat);
        data.put("parameterTypes", params);

        Vocabularies.Reading reading = Vocabularies.read(data);

        assertThat(reading.problems()).singleElement().satisfies(problem -> {
            assertThat(problem.code()).isEqualTo(VocabularyProblem.Code.DUPLICATE);
            assertThat(problem.path()).isEqualTo("parameterTypes[" + (params.size() - 1) + "]");
        });
    }

    @Test
    void aStepIsCheckedWithTheParameterTypesOfWhereItApplies() {
        // {amount} is known only in shop: the bank step cannot compile there, and is left out
        GherkinVocabulary vocabulary = GherkinVocabulary.builder().stepTypes(List.of(SHOP, BANK))
                .parameterType(CENTS).build();

        Vocabularies.Reading reading = Vocabularies.read(Vocabularies.write(vocabulary));

        assertThat(reading.vocabulary().stepTypes()).containsExactly(SHOP);
        assertThat(reading.problems()).singleElement().extracting(VocabularyProblem::path)
                .isEqualTo("stepTypes[1].pattern");
    }
}
