package io.github.pickleflow.gherkin.parser;

import io.github.pickleflow.gherkin.DefaultGherkin;
import io.github.pickleflow.gherkin.TestDialects;
import io.github.pickleflow.gherkin.api.Gherkin;
import io.github.pickleflow.gherkin.api.GherkinSyntaxException;
import io.github.pickleflow.gherkin.model.Feature;
import io.github.pickleflow.gherkin.model.StepKeyword;
import io.github.pickleflow.gherkin.model.StepNode;
import io.github.pickleflow.gherkin.model.Tag;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class LocalizedDialectsTest {

    private static final Gherkin BUILT_IN = DefaultGherkin.builder().dialects(TestDialects.all()).build();

    @Test
    void readsOnlyEnglishByDefault() {
        assertThatThrownBy(() -> DefaultGherkin.standard().parse("# language: pt\nFuncionalidade: Pagamento\n", null))
                .isInstanceOf(GherkinSyntaxException.class);
    }

    @Test
    void readsAndWritesTheBuiltInPortugueseAndSpanish() {
        Feature portuguese = BUILT_IN.parse("""
                # extended: true
                # language: pt
                @TentarNovamente(3)
                Funcionalidade: Pagamento com cartão
                  Cenário: Pagamento aprovado
                    Dado um carrinho com total 149,99
                """, null).get(0);
        assertThat(portuguese.language()).isEqualTo("pt");
        assertThat(portuguese.tags()).containsExactly(Tag.of("TentarNovamente", 3));
        assertThat(portuguese.scenarios().get(0).steps()).extracting(StepNode::keyword).containsExactly(StepKeyword.GIVEN);
        assertThat(BUILT_IN.parse(BUILT_IN.write(List.of(portuguese)), null).get(0).name()).isEqualTo(portuguese.name());

        Feature spanish = BUILT_IN.parse("""
                # language: es
                Característica: Pago
                  Escenario: Aprobado
                    Dado un carrito
                    Cuando paga
                    Entonces se aprueba
                """, null).get(0);
        assertThat(spanish.scenarios().get(0).steps()).extracting(StepNode::keyword)
                .containsExactly(StepKeyword.GIVEN, StepKeyword.WHEN, StepKeyword.THEN);
    }
}
