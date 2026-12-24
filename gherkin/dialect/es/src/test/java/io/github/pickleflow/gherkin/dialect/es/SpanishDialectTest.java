package io.github.pickleflow.gherkin.dialect.es;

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

class SpanishDialectTest {

    private static final String FEATURE = """
            # language: es
            Característica: Pagos
              Antecedentes:
                Dado un carrito
              Escenario: Pagar
                Cuando pago
                Y confirmo
                Entonces recibo un recibo
            """;

    @Test
    void theFileOnTheClassPathIsFoundByItsCodeAndAliases() {
        ClasspathDialects.Found found = ClasspathDialects.find(GherkinSyntaxParser.languages(FEATURE),
                SpanishDialectTest.class.getClassLoader());

        assertThat(found.problems()).isEmpty();
        GherkinDialect spanish = found.dialects().find("es").orElseThrow();
        assertThat(spanish.name()).isEqualTo("Spanish");
        assertThat(spanish.nativeName()).isEqualTo("español");
        assertThat(found.dialects().find("spanish")).contains(spanish);
        assertThat(found.dialects().find("es-MX")).contains(spanish);
        assertThat(found.dialects().find("en")).isPresent();
    }

    @Test
    void featuresInSpanishParseWithIt() {
        ClasspathDialects.Found found = ClasspathDialects.find(Set.of("es"), SpanishDialectTest.class.getClassLoader());

        List<Feature> features = new GherkinParser(found.dialects()).read(FEATURE);

        Feature feature = features.get(0);
        assertThat(feature.language()).isEqualTo("es");
        assertThat(feature.name()).isEqualTo("Pagos");
        assertThat(feature.background().steps()).extracting(StepNode::keyword).containsExactly(StepKeyword.GIVEN);
        assertThat(feature.scenarios().get(0).steps()).extracting(StepNode::keyword)
                .containsExactly(StepKeyword.WHEN, StepKeyword.AND, StepKeyword.THEN);
    }
}
