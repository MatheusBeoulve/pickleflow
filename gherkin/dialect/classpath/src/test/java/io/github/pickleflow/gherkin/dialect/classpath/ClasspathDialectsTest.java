package io.github.pickleflow.gherkin.dialect.classpath;

import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

class ClasspathDialectsTest {

    private static final String KLINGON = """
            {"format": 1, "dialects": [{"code": "tlh", "name": "Klingon", "nativeName": "tlhIngan",
              "aliases": ["klingon"], "keywords": {"feature": ["Qap"], "rule": ["ghunmeH"], "background": ["mo'"],
              "scenario": ["lut"], "scenarioOutline": ["lut chovnatlh"], "examples": ["ghantoH"],
              "given": ["ghu'"], "when": ["qaSDI'"], "then": ["vaj"], "and": ["'ej"], "but": ["'ach"]}}]}
            """;

    @Test
    void looksUpEachCodeOnceRegionalCodesThenTheirLanguageButNotBuiltInEnglish() {
        assertThat(ClasspathDialects.paths(List.of("pt-BR", "PT_br", "en", "en-GB", "pt", "an alias", "es")))
                .containsExactly("pickleflow/dialects/pt_br/dialect.json", "pickleflow/dialects/pt/dialect.json",
                        "pickleflow/dialects/en_gb/dialect.json", "pickleflow/dialects/es/dialect.json");
    }

    @Test
    void readsADialectFileAddingItToEnglish() {
        List<String> opened = new ArrayList<>();
        ClasspathDialects.Found found = ClasspathDialects.find(Set.of("tlh"), path -> {
            opened.add(path);
            return new ByteArrayInputStream(KLINGON.getBytes(StandardCharsets.UTF_8));
        });

        assertThat(opened).containsExactly("pickleflow/dialects/tlh/dialect.json");
        assertThat(found.problems()).isEmpty();
        assertThat(found.dialects().find("klingon").orElseThrow().featureKeywords()).containsExactly("Qap");
        assertThat(found.dialects().find("en")).isPresent();
    }

    @Test
    void aMissingFileLeavesEnglishOnlyAndABrokenOneIsAProblem() {
        Map<String, String> files = Map.of("pickleflow/dialects/xx/dialect.json", "{ not json");

        ClasspathDialects.Found found = ClasspathDialects.find(List.of("zz", "xx"), path -> files.containsKey(path)
                ? new ByteArrayInputStream(files.get(path).getBytes(StandardCharsets.UTF_8)) : null);

        assertThat(found.dialects().dialects()).hasSize(1);
        assertThat(found.problems()).singleElement().asString().startsWith("pickleflow/dialects/xx/dialect.json: ");
    }
}
