package io.github.pickleflow.gherkin.syntax;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class ProseRangesTest {

    @Test
    void extractsProseExcludingTagNamesAndOutlinePlaceholders() {
        String source = """
                # extended: true
                @Owner(team = "core")
                Feature: Online Store
                  # Regular comment
                  Scenario Outline: Buy <product> and <qty>
                    Given user buys <qty> items for <price>
                """;
        SyntaxTree tree = GherkinLanguage.standard().parse(source);
        List<ProseRanges.Range> ranges = ProseRanges.of(tree);
        List<String> slices = ranges.stream()
                .map(r -> source.substring(r.offset(), r.end()))
                .toList();

        assertThat(slices).contains("Online Store", "Regular comment", "Buy", "and", "user buys", "items for")
                .noneMatch(s -> s.contains("Owner") || s.contains("<product>") || s.contains("<qty>") || s.contains("extended"));
    }
}
