package io.github.pickleflow.gherkin.dialect.pt;

import io.github.pickleflow.gherkin.dialect.classpath.ClasspathDialects;
import io.github.pickleflow.gherkin.model.Feature;
import io.github.pickleflow.gherkin.model.StepKeyword;
import io.github.pickleflow.gherkin.model.StepNode;
import io.github.pickleflow.gherkin.model.dialect.GherkinDialect;
import io.github.pickleflow.gherkin.parser.GherkinParser;
import io.github.pickleflow.gherkin.syntax.GherkinSyntaxParser;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

class PortugueseDialectTest {

    private static final String FEATURE = """
            # language: pt-BR
            Funcionalidade: Pagamentos
              Contexto:
                Dado um carrinho
              Cenário: Pagar
                Quando eu pago
                E confirmo
                Então recebo um recibo
            """;

    @Test
    void theFileOnTheClassPathIsFoundByItsCodeAndAliases() {
        ClasspathDialects.Found found = ClasspathDialects.find(GherkinSyntaxParser.languages(FEATURE),
                PortugueseDialectTest.class.getClassLoader());

        assertThat(found.problems()).isEmpty();
        GherkinDialect portuguese = found.dialects().find("pt").orElseThrow();
        assertThat(portuguese.name()).isEqualTo("Portuguese");
        assertThat(portuguese.nativeName()).isEqualTo("português");
        assertThat(found.dialects().find("portuguese")).contains(portuguese);
        assertThat(found.dialects().find("pt-BR")).contains(portuguese);
    }

    @Test
    void featuresInPortugueseParseWithIt() {
        ClasspathDialects.Found found = ClasspathDialects.find(Set.of("pt"),
                PortugueseDialectTest.class.getClassLoader());

        List<Feature> features = new GherkinParser(found.dialects()).read(FEATURE);

        Feature feature = features.get(0);
        assertThat(feature.name()).isEqualTo("Pagamentos");
        assertThat(feature.background().steps()).extracting(StepNode::keyword).containsExactly(StepKeyword.GIVEN);
        assertThat(feature.scenarios().get(0).steps()).extracting(StepNode::keyword)
                .containsExactly(StepKeyword.WHEN, StepKeyword.AND, StepKeyword.THEN);
    }
}
