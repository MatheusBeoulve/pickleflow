package io.pickleflow.processor;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;

class ExpressionCompilerTest {

    @Test
    void compilesBuiltInAndCustomCucumberExpressions() {
        ExpressionCompiler.Result intAndString = ExpressionCompiler.compile(
                "a cart worth {int} item(s) named {string} in USD/EUR", Map.of());
        assertThat(intAndString.isSuccess()).isTrue();
        ExpressionCompiler.Compiled c1 = intAndString.compiled();
        assertThat(c1).isNotNull();
        assertThat(c1.paramNames()).containsExactly("int", "string");

        Pattern p1 = Pattern.compile(c1.regex());
        Matcher m1 = p1.matcher("a cart worth 3 items named \"Book\" in EUR");
        assertThat(m1.matches()).isTrue();
        assertThat(m1.group(1)).isEqualTo("3");
        assertThat(m1.group(2)).isEqualTo("\"Book\"");

        ExpressionCompiler.Result custom = ExpressionCompiler.compile(
                "total is {cents} and {} remains",
                Map.of("cents", List.of("(\\d+)", "0")));
        assertThat(custom.isSuccess()).isTrue();
        Matcher m2 = Pattern.compile(custom.compiled().regex()).matcher("total is 250 and nothing remains");
        assertThat(m2.matches()).isTrue();
        assertThat(m2.group(1)).isEqualTo("250");
        assertThat(m2.group(2)).isEqualTo("nothing");
    }

    @Test
    void supportsRawAnchoredRegexesAndRejectsInvalidExpressions() {
        ExpressionCompiler.Result raw = ExpressionCompiler.compile("^the user has (\\d+) coin(s)?$", Map.of());
        assertThat(raw.isSuccess()).isTrue();
        assertThat(raw.compiled().regexMode()).isTrue();
        assertThat(raw.compiled().paramNames()).hasSize(2);

        assertThat(ExpressionCompiler.compile("", Map.of()).isSuccess()).isFalse();
        assertThat(ExpressionCompiler.compile("a {missing} step", Map.of()).isSuccess()).isFalse();
        assertThat(ExpressionCompiler.compile("unclosed {int step", Map.of()).isSuccess()).isFalse();
        assertThat(ExpressionCompiler.compile("unclosed (opt step", Map.of()).isSuccess()).isFalse();
        assertThat(ExpressionCompiler.compile("^broken [regex", Map.of()).isSuccess()).isFalse();
    }

    @Test
    void whereCompilerFallsBackToTextOnWhitespaceBeforeParen() {
        assertThat(WhereCompiler.compile("@smoke (@fast)").toString())
                .contains("QueryExpression.text(\"@smoke (@fast)\")");
        assertThat(WhereCompiler.compile("(@Retry OR @Reintentar)").toString())
                .isEqualTo("io.pickleflow.gherkin.api.query.QueryExpression.tag(\"Retry\").or(io.pickleflow.gherkin.api.query.QueryExpression.tag(\"Reintentar\"))");
    }
}
