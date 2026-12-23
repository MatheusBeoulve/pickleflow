package io.github.pickleflow.interchange.catalog;

import com.networknt.schema.SchemaRegistry;
import com.networknt.schema.SpecificationVersion;
import io.github.pickleflow.interchange.diagnostic.DiagnosticReport;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.io.InputStream;
import java.util.List;
import java.util.Map;
import java.util.Objects;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** What {@link CodeCatalogs} writes is the published shape, and reads back whole. */
class CodeCatalogsTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    private static final CodeCatalog CATALOG = new CodeCatalog("py", List.of(
            new CodeCatalog.Code("STEP_PARAMETER_UNANNOTATED", DiagnosticReport.Severity.ERROR,
                    "A step parameter has no type its pattern converts to", "the step's pattern",
                    List.of(new CodeCatalog.Argument("parameter", false, "the parameter"),
                            new CodeCatalog.Argument("accepted", true, "the types it may have"))),
            new CodeCatalog.Code("SLOW_GLUE", DiagnosticReport.Severity.INFORMATION, "Glue takes long to load", "",
                    List.of())));

    @Test
    void aCatalogIsWrittenInThePublishedShapeAndReadsBack() throws IOException {
        Map<String, Object> data = CodeCatalogs.write(CATALOG);

        try (InputStream in = Objects.requireNonNull(CodeCatalogs.class.getResourceAsStream(CodeCatalogs.SCHEMA))) {
            assertThat(SchemaRegistry.withDefaultDialect(SpecificationVersion.DRAFT_2020_12).getSchema(in)
                    .validate(JSON.valueToTree(data))).isEmpty();
        }
        assertThat(CodeCatalogs.read(JSON.readValue(JSON.writeValueAsString(data), Object.class)))
                .isEqualTo(CATALOG);
        assertThat(CATALOG.code("SLOW_GLUE")).isPresent();
        List<?> codes = (List<?>) data.get("codes");
        assertThat(((Map<?, ?>) codes.get(1)).keySet().stream().map(String::valueOf).toList())
                .as("what a code does not have is left out")
                .containsExactlyInAnyOrder("name", "severity", "summary");
    }

    @Test
    void aCatalogNamesEachCodeOnce() {
        CodeCatalog.Code code = CATALOG.codes().get(1);
        assertThatThrownBy(() -> new CodeCatalog("py", List.of(code, code)))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("twice");
        assertThatThrownBy(() -> new CodeCatalog("Py", List.of())).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new CodeCatalog("foo..bar", List.of())).isInstanceOf(IllegalArgumentException.class);
    }
}
