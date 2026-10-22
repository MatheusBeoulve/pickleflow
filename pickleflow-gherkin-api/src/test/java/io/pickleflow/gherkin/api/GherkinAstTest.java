package io.pickleflow.gherkin.api;

import io.pickleflow.gherkin.model.Background;
import io.pickleflow.gherkin.model.Comment;
import io.pickleflow.gherkin.model.DataTable;
import io.pickleflow.gherkin.model.DocString;
import io.pickleflow.gherkin.model.Examples;
import io.pickleflow.gherkin.model.Feature;
import io.pickleflow.gherkin.model.Rule;
import io.pickleflow.gherkin.model.Scenario;
import io.pickleflow.gherkin.model.StepKeyword;
import io.pickleflow.gherkin.model.StepNode;
import io.pickleflow.gherkin.model.Tag;
import io.pickleflow.gherkin.model.Word;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.net.URI;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@DisplayName("Gherkin AST & Descriptor Record Contract Tests")
class GherkinAstTest {

    @Test
    @DisplayName("Comment and DocString normalize defaults and support toBuilder")
    void commentAndDocStringContracts() {
        Comment comment = Comment.of(" header comment ", 3);
        assertThat(comment.text()).isEqualTo(" header comment ");
        assertThat(comment.line()).isEqualTo(3);

        Comment updatedComment = comment.toBuilder().line(5).build();
        assertThat(updatedComment.text()).isEqualTo(" header comment ");
        assertThat(updatedComment.line()).isEqualTo(5);
        assertThat(Comment.of(null).text()).isEmpty();
        assertThat(Comment.of(null).line()).isEqualTo(-1);

        DocString doc = DocString.of("json", "{\"a\":1}");
        assertThat(doc.contentType()).isEqualTo("json");
        assertThat(doc.content()).isEqualTo("{\"a\":1}");
        DocString updatedDoc = doc.toBuilder().content("{\"a\":2}").build();
        assertThat(updatedDoc.contentType()).isEqualTo("json");
        assertThat(updatedDoc.content()).isEqualTo("{\"a\":2}");
        assertThat(DocString.of(null).content()).isEmpty();
    }

    @Test
    @DisplayName("DataTable enforces deep immutability and converts headers, maps, lists, and transpose")
    void dataTableOperations() {
        List<String> mutableRow = new ArrayList<>(List.of("name", "role"));
        List<List<String>> sourceRows = new ArrayList<>(List.of(
                mutableRow,
                List.of("Alice", "Admin"),
                List.of("Bob", "Viewer")
        ));

        DataTable table = DataTable.of(sourceRows);
        mutableRow.set(0, "tampered");
        sourceRows.clear();

        assertThat(table.isEmpty()).isFalse();
        assertThat(table.rowCount()).isEqualTo(3);
        assertThat(table.columnCount()).isEqualTo(2);
        assertThat(table.headers()).containsExactly("name", "role");
        assertThat(table.dataRows()).hasSize(2);
        assertThat(table.cell(1, 0)).isEqualTo("Alice");
        assertThat(table.asMaps()).containsExactly(
                Map.of("name", "Alice", "role", "Admin"),
                Map.of("name", "Bob", "role", "Viewer")
        );
        assertThat(table.asList()).containsExactly("name", "Alice", "Bob");
        assertThat(table.asMap()).containsEntry("Alice", "Admin").containsEntry("Bob", "Viewer");
        assertThat(table.asLists()).hasSize(3);

        DataTable transposed = table.transpose();
        assertThat(transposed.rows()).containsExactly(
                List.of("name", "Alice", "Bob"),
                List.of("role", "Admin", "Viewer")
        );

        DataTable appended = table.toBuilder().addRow("Charlie", "Guest").build();
        assertThat(appended.rowCount()).isEqualTo(4);
        assertThat(DataTable.empty().isEmpty()).isTrue();
        assertThatThrownBy(() -> table.rows().add(List.of("x"))).isInstanceOf(UnsupportedOperationException.class);
        assertThatThrownBy(() -> table.rows().get(0).add("x")).isInstanceOf(UnsupportedOperationException.class);
    }

    @Test
    @DisplayName("Tag normalizes names, copies nested object maps and lists immutably, and ignores case on equality")
    void tagOperationsAndEquality() {
        Tag leaf = Tag.of("Team", "QA");
        Map<String, Object> mid = new java.util.LinkedHashMap<>();
        mid.put("name", "Alice");
        mid.put("team", new java.util.LinkedHashMap<>(Map.of("value", "QA")));
        Tag root = Tag.builder("Audit")
                .attribute("owners", new ArrayList<>(List.of(mid)))
                .build();

        assertThat(leaf.name()).isEqualTo("@Team");
        assertThat(leaf.nameWithoutPrefix()).isEqualTo("Team");
        assertThat(leaf.isAnnotation()).isTrue();
        assertThat(leaf.value()).contains("QA");
        assertThat(leaf.hasAttribute("value")).isTrue();
        assertThat(leaf.matchesName("team")).isTrue();
        assertThat(leaf.matchesName("@TEAM")).isTrue();

        assertThat(Tag.of("smoke").isAnnotation()).isFalse();
        assertThat(Tag.of("SMOKE")).isEqualTo(Tag.of("@smoke"));
        assertThat(Tag.of("SMOKE").hashCode()).isEqualTo(Tag.of("@smoke").hashCode());

        List<?> owners = (List<?>) root.attribute("owners").orElseThrow();
        @SuppressWarnings("unchecked")
        Map<String, Object> copiedMid = (Map<String, Object>) owners.get(0);
        assertThat(copiedMid).containsEntry("name", "Alice");
        assertThat(copiedMid.get("team")).isEqualTo(Map.of("value", "QA"));
        assertThatThrownBy(() -> copiedMid.put("extra", "x")).isInstanceOf(UnsupportedOperationException.class);

        Tag copied = leaf.toBuilder().attribute("active", true).build();
        assertThat(copied.attribute("active")).contains(true);
        assertThat(copied.value()).contains("QA");
    }

    @Test
    @DisplayName("Feature, Rule, Scenario, Background, Examples, and StepNode compose immutable AST hierarchies")
    void astHierarchyAndToBuilder() {
        DataTable table = DataTable.builder().addRow("item").addRow("book").build();
        DocString docString = DocString.of("json", "{}");

        StepNode given = StepNode.given("a clean cart");
        StepNode when = StepNode.builder()
                .keyword(StepKeyword.WHEN)
                .rawKeyword("Cuando")
                .text("items are added")
                .dataTable(table)
                .docString(docString)
                .line(12)
                .build();

        assertThat(given.keyword()).isEqualTo(StepKeyword.GIVEN);
        assertThat(given.hasDataTable()).isFalse();
        assertThat(given.hasDocString()).isFalse();
        assertThat(when.hasDataTable()).isTrue();
        assertThat(when.hasDocString()).isTrue();
        assertThat(when.toBuilder().text("cart is updated").build().text()).isEqualTo("cart is updated");
        assertThat(StepNode.then("ok").keyword()).isEqualTo(StepKeyword.THEN);
        assertThat(StepNode.and("more").keyword()).isEqualTo(StepKeyword.AND);
        assertThat(StepNode.but("less").keyword()).isEqualTo(StepKeyword.BUT);

        Examples examples = Examples.builder()
                .name("Currencies")
                .headers("currency", "rate")
                .addRow("USD", "1.0")
                .line(20)
                .build();
        assertThat(examples.rowCount()).isEqualTo(1);
        assertThat(examples.asMaps()).containsExactly(Map.of("currency", "USD", "rate", "1.0"));
        assertThat(examples.toBuilder().addRow("EUR", "0.9").build().rowCount()).isEqualTo(2);

        Scenario topLevel = Scenario.builder()
                .name("Direct Checkout")
                .addTag(Tag.of("smoke"))
                .addStep(given)
                .line(8)
                .build();
        assertThat(topLevel.isOutline()).isFalse();
        assertThat(topLevel.keyword()).isEqualTo("Scenario");
        assertThat(topLevel.id()).isNotBlank();

        Scenario outline = Scenario.builder()
                .name("Multi Currency Checkout")
                .addStep(when)
                .addExamples(examples)
                .sourceUri(URI.create("classpath:features/checkout.feature"))
                .line(15)
                .build();
        assertThat(outline.isOutline()).isTrue();
        assertThat(outline.keyword()).isEqualTo("Scenario Outline");
        assertThat(outline.toBuilder().name("Renamed").build().name()).isEqualTo("Renamed");

        Background background = Background.builder()
                .name("Session")
                .addStep(given)
                .line(5)
                .build();
        assertThat(background.toBuilder().description("auth").build().description()).isEqualTo("auth");

        Rule rule = Rule.builder()
                .name("Pricing Rules")
                .background(background)
                .addScenario(outline)
                .line(14)
                .build();
        assertThat(rule.id()).isNotBlank();
        assertThat(rule.toBuilder().description("updated").build().description()).isEqualTo("updated");

        Feature feature = Feature.builder()
                .language("en")
                .extended(true)
                .name("Checkout Flow")
                .description("Handles payments")
                .addTag(Tag.of("critical"))
                .background(background)
                .addScenario(topLevel)
                .addRule(rule)
                .addComment(Comment.of("generated"))
                .sourceUri(URI.create("classpath:features/checkout.feature"))
                .line(1)
                .build();

        assertThat(feature.extended()).isTrue();
        assertThat(feature.id()).isNotBlank();
        assertThat(feature.allScenarios()).containsExactly(topLevel, outline).isUnmodifiable();
        assertThat(feature.toBuilder().extended(false).build().extended()).isFalse();
    }

    @Test
    @DisplayName("Slug ids keep ASCII behavior, strip diacritics and keep letters of any script")
    void slugIds() {
        assertThat(Scenario.builder().name("Pay with  Card #2!").build().id()).isEqualTo("pay-with-card-2");
        assertThat(Scenario.builder().name("Cenário de Pagamento").build().id()).isEqualTo("cenario-de-pagamento");
        assertThat(Scenario.builder().name("支払い 成功").build().id()).isEqualTo("支払い-成功");
        assertThat(Scenario.builder().name("INVOICE").build().id()).isEqualTo("invoice");
    }

    @Test
    @DisplayName("Tag attribute lists and maps are copied and unmodifiable at every depth")
    @SuppressWarnings("unchecked")
    void tagAttributesAreDeeplyUnmodifiable() {
        List<Object> roles = new ArrayList<>(List.of("admin"));
        List<Object> nested = new ArrayList<>(List.of(new ArrayList<>(List.of("x"))));
        Tag tag = Tag.of("Roles", Map.of("value", roles, "nested", nested));

        roles.add("auditor");
        assertThat(tag.attribute("value")).contains(List.of("admin"));

        assertThatThrownBy(() -> ((List<Object>) tag.attribute("value").orElseThrow()).add("x"))
                .isInstanceOf(UnsupportedOperationException.class);
        List<?> inner = (List<?>) ((List<?>) tag.attribute("nested").orElseThrow()).get(0);
        assertThatThrownBy(() -> ((List<Object>) inner).add("y"))
                .isInstanceOf(UnsupportedOperationException.class);
        assertThat(tag).isEqualTo(Tag.of("@roles", Map.of("value", List.of("admin"), "nested", List.of(List.of("x")))));
    }

    @Test
    @DisplayName("Word recognizes numbers, slices, and Extended Gherkin delimiters")
    void wordNumberRecognition() {
        for (String valid : List.of("3", "3.", ".5", "-3.5e+2", "+1E-4f", "10L", "10d")) {
            assertThat(Word.isNumber(valid)).as("number %s", valid).isTrue();
            String padded = "xx" + valid + "yy";
            assertThat(Word.isNumber(padded, 2, padded.length() - 2)).as("slice %s", valid).isTrue();
        }
        for (String invalid : List.of(".", "-", "+", "", "3e", "3e+", "3LL", "250ms", "1..2", "true")) {
            assertThat(Word.isNumber(invalid)).as("not a number %s", invalid).isFalse();
            String padded = "12" + invalid + "34";
            assertThat(Word.isNumber(padded, 2, padded.length() - 2)).as("slice %s", invalid).isFalse();
        }
        for (char delimiter : "()[]{},=#\"'".toCharArray()) {
            assertThat(Word.isDelimiter(delimiter)).isTrue();
        }
        for (char other : "aZ09_.$@ ".toCharArray()) {
            assertThat(Word.isDelimiter(other)).isFalse();
        }
    }
}
