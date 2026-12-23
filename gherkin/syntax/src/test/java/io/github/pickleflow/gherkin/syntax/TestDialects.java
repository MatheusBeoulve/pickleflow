package io.github.pickleflow.gherkin.syntax;

import io.github.pickleflow.gherkin.model.dialect.GherkinDialect;
import io.github.pickleflow.gherkin.model.dialect.GherkinDialects;

/**
 * Copies, for tests, of the Spanish and Portuguese dialects the {@code pickleflow-gherkin-dialect-es} and
 * {@code -pt} jars carry as data: English is the only built-in dialect.
 */
public final class TestDialects {

    /** Spanish ({@code # language: es}). */
    public static final GherkinDialect SPANISH = GherkinDialect.builder("es", "Spanish", "español")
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
    public static final GherkinDialect PORTUGUESE = GherkinDialect.builder("pt", "Portuguese", "português")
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

    private static final GherkinDialects ALL = GherkinDialects.standard()
            .with(SPANISH, "spanish", "español", "espanol")
            .with(PORTUGUESE, "portuguese", "português", "portugues");

    private TestDialects() {}

    /** @return English, Spanish and Portuguese, with the aliases their dialect files give */
    public static GherkinDialects all() {
        return ALL;
    }
}
