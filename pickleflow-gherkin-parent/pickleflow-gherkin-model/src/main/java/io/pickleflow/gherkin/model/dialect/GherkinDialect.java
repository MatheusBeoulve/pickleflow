package io.pickleflow.gherkin.model.dialect;

import io.pickleflow.gherkin.model.StepKeyword;
import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Objects;

/**
 * Immutable specification of a Gherkin spoken language dialect (keywords for Feature, Rule,
 * Background, Scenario, Scenario Outline, Examples, and Given/When/Then/And/But/* steps).
 *
 * <p>{@link #ENGLISH}, {@link #SPANISH} and {@link #PORTUGUESE} are built in, and English is the default. Dialects
 * are given to a {@link GherkinDialects} set ({@link GherkinDialects#builtIn()} holds the three), which the parser
 * and writer read keywords from. A project adds its own by building a {@link GherkinDialects} set that holds them.</p>
 *
 * <p>Keywords keep the order they are declared in. The first of a kind (other than {@code *}) is its canonical
 * keyword, which the writer prints ({@link #defaultFeatureKeyword()}, ...); the parser matches every keyword, the
 * longest first, whatever the declared order.</p>
 *
 * @param languageCode            lowercase ISO language code (e.g. {@code "en"}, {@code "pt"})
 * @param name                    English dialect name
 * @param nativeName              localized dialect name
 * @param featureKeywords         Feature header keywords, in declared order (the first is canonical)
 * @param ruleKeywords            Rule header keywords, in declared order (the first is canonical)
 * @param backgroundKeywords      Background header keywords, in declared order (the first is canonical)
 * @param scenarioKeywords        Scenario header keywords, in declared order (the first is canonical)
 * @param scenarioOutlineKeywords Scenario Outline header keywords, in declared order (the first is canonical)
 * @param examplesKeywords        Examples header keywords, in declared order (the first is canonical)
 * @param givenKeywords           Given step keywords, in declared order (the first is canonical)
 * @param whenKeywords            When step keywords, in declared order (the first is canonical)
 * @param thenKeywords            Then step keywords, in declared order (the first is canonical)
 * @param andKeywords             And step keywords, in declared order (the first is canonical)
 * @param butKeywords             But step keywords, in declared order (the first is canonical)
 * @since 0.1.0
 */
public record GherkinDialect(
        String languageCode,
        String name,
        String nativeName,
        List<String> featureKeywords,
        List<String> ruleKeywords,
        List<String> backgroundKeywords,
        List<String> scenarioKeywords,
        List<String> scenarioOutlineKeywords,
        List<String> examplesKeywords,
        List<String> givenKeywords,
        List<String> whenKeywords,
        List<String> thenKeywords,
        List<String> andKeywords,
        List<String> butKeywords
) {

    /**
     * Trims and lower-cases the language code, takes the name for a missing native name, and copies the keyword
     * lists, reading {@code null} ones as empty.
     *
     * @throws IllegalArgumentException if the language code or name is {@code null} or blank
     */
    public GherkinDialect {
        if (languageCode == null || languageCode.isBlank()) {
            throw new IllegalArgumentException("languageCode must not be blank");
        }
        if (name == null || name.isBlank()) {
            throw new IllegalArgumentException("name must not be blank");
        }
        languageCode = languageCode.trim().toLowerCase(Locale.ROOT);
        nativeName = (nativeName != null && !nativeName.isBlank()) ? nativeName : name;
        featureKeywords = copy(featureKeywords);
        ruleKeywords = copy(ruleKeywords);
        backgroundKeywords = copy(backgroundKeywords);
        scenarioKeywords = copy(scenarioKeywords);
        scenarioOutlineKeywords = copy(scenarioOutlineKeywords);
        examplesKeywords = copy(examplesKeywords);
        givenKeywords = copy(givenKeywords);
        whenKeywords = copy(whenKeywords);
        thenKeywords = copy(thenKeywords);
        andKeywords = copy(andKeywords);
        butKeywords = copy(butKeywords);
    }

    /** An unmodifiable copy in declared order. */
    private static List<String> copy(List<String> input) {
        return Collections.unmodifiableList(new ArrayList<>(Objects.requireNonNullElse(input, List.of())));
    }

    // ── Default Canonical Keywords for Writing ──────────────────────────────

    /** @return the keyword a writer uses for this header: the first that is not {@code *}, else {@code Feature} */
    public String defaultFeatureKeyword() {
        return firstNonStarOrDefault(featureKeywords, "Feature");
    }

    /** @return the keyword a writer uses for this header: the first that is not {@code *}, else {@code Rule} */
    public String defaultRuleKeyword() {
        return firstNonStarOrDefault(ruleKeywords, "Rule");
    }

    /** @return the keyword a writer uses for this header: the first that is not {@code *}, else {@code Background} */
    public String defaultBackgroundKeyword() {
        return firstNonStarOrDefault(backgroundKeywords, "Background");
    }

    /** @return the keyword a writer uses for this header: the first that is not {@code *}, else {@code Scenario} */
    public String defaultScenarioKeyword() {
        return firstNonStarOrDefault(scenarioKeywords, "Scenario");
    }

    /**
     * @return the keyword a writer uses for this header: the first that is not {@code *}, else {@code Scenario Outline}
     */
    public String defaultScenarioOutlineKeyword() {
        return firstNonStarOrDefault(scenarioOutlineKeywords, "Scenario Outline");
    }

    /** @return the keyword a writer uses for this header: the first that is not {@code *}, else {@code Examples} */
    public String defaultExamplesKeyword() {
        return firstNonStarOrDefault(examplesKeywords, "Examples");
    }

    /**
     * @param keyword the canonical keyword; {@code null} reads as {@link StepKeyword#GIVEN}
     * @return the keyword a writer uses for it: the first that is not {@code *}, else the English one ({@code *} for
     *         {@link StepKeyword#STAR})
     */
    public String defaultStepKeyword(StepKeyword keyword) {
        if (keyword == null) {
            return defaultStepKeyword(StepKeyword.GIVEN);
        }
        return switch (keyword) {
            case GIVEN -> firstNonStarOrDefault(givenKeywords, StepKeyword.GIVEN.getValue());
            case WHEN -> firstNonStarOrDefault(whenKeywords, StepKeyword.WHEN.getValue());
            case THEN -> firstNonStarOrDefault(thenKeywords, StepKeyword.THEN.getValue());
            case AND -> firstNonStarOrDefault(andKeywords, StepKeyword.AND.getValue());
            case BUT -> firstNonStarOrDefault(butKeywords, StepKeyword.BUT.getValue());
            case STAR -> StepKeyword.STAR.getValue();
        };
    }

    private static String firstNonStarOrDefault(List<String> list, String fallback) {
        for (String s : list) {
            if (!"*".equals(s.trim())) {
                return s;
            }
        }
        return fallback;
    }

    /** English, the dialect of a feature without a {@code # language:} header. */
    public static final GherkinDialect ENGLISH = builder("en", "English", "English")
            .featureKeywords("Feature", "Business Need", "Ability")
            .ruleKeywords("Rule")
            .backgroundKeywords("Background")
            .scenarioKeywords("Scenario", "Example")
            .scenarioOutlineKeywords("Scenario Outline", "Scenario Template")
            .examplesKeywords("Examples", "Scenarios")
            .givenKeywords("Given")
            .whenKeywords("When")
            .thenKeywords("Then")
            .andKeywords("And")
            .butKeywords("But")
            .build();

    /** Spanish ({@code # language: es}). */
    public static final GherkinDialect SPANISH = builder("es", "Spanish", "español")
            .featureKeywords("Característica", "Caracteristica", "Necesidad del negocio", "Requisito")
            .ruleKeywords("Regla")
            .backgroundKeywords("Antecedentes", "Contexto")
            .scenarioKeywords("Escenario", "Ejemplo")
            .scenarioOutlineKeywords("Esquema del escenario")
            .examplesKeywords("Ejemplos", "Escenarios")
            .givenKeywords("Dado", "Dada", "Dados", "Dadas")
            .whenKeywords("Cuando")
            .thenKeywords("Entonces")
            .andKeywords("Y", "E")
            .butKeywords("Pero")
            .build();

    /** Portuguese ({@code # language: pt}). */
    public static final GherkinDialect PORTUGUESE = builder("pt", "Portuguese", "português")
            .featureKeywords("Funcionalidade", "Característica", "Caracteristica", "Necessidade do Negócio",
                    "Necessidade do Negocio")
            .ruleKeywords("Regra")
            .backgroundKeywords("Contexto", "Cenário de Fundo", "Cenario de Fundo", "Fundo")
            .scenarioKeywords("Cenário", "Cenario", "Exemplo")
            .scenarioOutlineKeywords("Esquema do Cenário", "Esquema do Cenario", "Delineação do Cenário",
                    "Delineacao do Cenario")
            .examplesKeywords("Exemplos", "Cenários", "Cenarios")
            .givenKeywords("Dado", "Dada", "Dados", "Dadas")
            .whenKeywords("Quando")
            .thenKeywords("Então", "Entao")
            .andKeywords("E")
            .butKeywords("Mas")
            .build();

    // ── Builder ─────────────────────────────────────────────────────────────

    /**
     * @param languageCode the code {@code # language:} names it by, such as {@code pt}
     * @param name         its name in English
     * @param nativeName   its name in its own language; blank takes {@code name}
     * @return a builder with no keywords yet
     */
    public static Builder builder(String languageCode, String name, String nativeName) {
        return new Builder(languageCode, name, nativeName);
    }

    /** Builds a {@link GherkinDialect}; each keyword list replaces any given before. */
    public static final class Builder {
        private final String languageCode;
        private final String name;
        private final String nativeName;
        private List<String> featureKeywords = List.of();
        private List<String> ruleKeywords = List.of();
        private List<String> backgroundKeywords = List.of();
        private List<String> scenarioKeywords = List.of();
        private List<String> scenarioOutlineKeywords = List.of();
        private List<String> examplesKeywords = List.of();
        private List<String> givenKeywords = List.of();
        private List<String> whenKeywords = List.of();
        private List<String> thenKeywords = List.of();
        private List<String> andKeywords = List.of();
        private List<String> butKeywords = List.of();

        private Builder(String languageCode, String name, String nativeName) {
            this.languageCode = languageCode;
            this.name = name;
            this.nativeName = nativeName;
        }

        /**
         * @param keywords the words for {@code Feature}; a writer uses the first that is not {@code *}
         * @return this builder
         */
        public Builder featureKeywords(String... keywords) {
            this.featureKeywords = List.of(keywords);
            return this;
        }

        /**
         * @param keywords the words for {@code Rule}; a writer uses the first that is not {@code *}
         * @return this builder
         */
        public Builder ruleKeywords(String... keywords) {
            this.ruleKeywords = List.of(keywords);
            return this;
        }

        /**
         * @param keywords the words for {@code Background}; a writer uses the first that is not {@code *}
         * @return this builder
         */
        public Builder backgroundKeywords(String... keywords) {
            this.backgroundKeywords = List.of(keywords);
            return this;
        }

        /**
         * @param keywords the words for {@code Scenario}; a writer uses the first that is not {@code *}
         * @return this builder
         */
        public Builder scenarioKeywords(String... keywords) {
            this.scenarioKeywords = List.of(keywords);
            return this;
        }

        /**
         * @param keywords the words for {@code Scenario Outline}; a writer uses the first that is not {@code *}
         * @return this builder
         */
        public Builder scenarioOutlineKeywords(String... keywords) {
            this.scenarioOutlineKeywords = List.of(keywords);
            return this;
        }

        /**
         * @param keywords the words for {@code Examples}; a writer uses the first that is not {@code *}
         * @return this builder
         */
        public Builder examplesKeywords(String... keywords) {
            this.examplesKeywords = List.of(keywords);
            return this;
        }

        /**
         * @param keywords the words for {@code Given}; a writer uses the first that is not {@code *}
         * @return this builder
         */
        public Builder givenKeywords(String... keywords) {
            this.givenKeywords = List.of(keywords);
            return this;
        }

        /**
         * @param keywords the words for {@code When}; a writer uses the first that is not {@code *}
         * @return this builder
         */
        public Builder whenKeywords(String... keywords) {
            this.whenKeywords = List.of(keywords);
            return this;
        }

        /**
         * @param keywords the words for {@code Then}; a writer uses the first that is not {@code *}
         * @return this builder
         */
        public Builder thenKeywords(String... keywords) {
            this.thenKeywords = List.of(keywords);
            return this;
        }

        /**
         * @param keywords the words for {@code And}; a writer uses the first that is not {@code *}
         * @return this builder
         */
        public Builder andKeywords(String... keywords) {
            this.andKeywords = List.of(keywords);
            return this;
        }

        /**
         * @param keywords the words for {@code But}; a writer uses the first that is not {@code *}
         * @return this builder
         */
        public Builder butKeywords(String... keywords) {
            this.butKeywords = List.of(keywords);
            return this;
        }

        /**
         * @return the dialect
         * @throws IllegalArgumentException if the language code or name is blank
         */
        public GherkinDialect build() {
            return new GherkinDialect(
                    languageCode,
                    name,
                    nativeName,
                    featureKeywords,
                    ruleKeywords,
                    backgroundKeywords,
                    scenarioKeywords,
                    scenarioOutlineKeywords,
                    examplesKeywords,
                    givenKeywords,
                    whenKeywords,
                    thenKeywords,
                    andKeywords,
                    butKeywords
            );
        }
    }

    @Override
    public boolean equals(@Nullable Object o) {
        if (this == o) {
            return true;
        }
        if (!(o instanceof GherkinDialect that)) {
            return false;
        }
        return Objects.equals(languageCode, that.languageCode);
    }

    @Override
    public int hashCode() {
        return Objects.hashCode(languageCode);
    }

    @Override
    public String toString() {
        return "GherkinDialect[" + languageCode + " (" + name + ")]";
    }
}
