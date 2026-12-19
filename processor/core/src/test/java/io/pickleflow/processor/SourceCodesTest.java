package io.pickleflow.processor;

import io.pickleflow.interchange.catalog.CodeCatalog;
import io.pickleflow.interchange.diagnostic.DiagnosticReport;
import org.junit.jupiter.api.Test;

import javax.annotation.processing.Messager;
import javax.annotation.processing.ProcessingEnvironment;
import javax.lang.model.element.Element;
import java.lang.reflect.Proxy;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

/** A glue source reports under its own codes only as its catalog declares them. */
class SourceCodesTest {

    private static final CodeCatalog CODES = new CodeCatalog("acme", List.of(new CodeCatalog.Code("HOOK_BAD",
            DiagnosticReport.Severity.ERROR, "A bad hook", "",
            List.of(new CodeCatalog.Argument("annotation", false, "the hook's annotation")))));

    private final ProblemReport report = new ProblemReport(stub(Messager.class),
            new SourcePositions(stub(ProcessingEnvironment.class)));
    private final Element element = stub(Element.class);

    @Test
    void aSourceCannotOwnPickleFlowsCodesNorShareAnOwnerWithOtherCodes() {
        assertThatIllegalArgumentException().isThrownBy(() -> report.register(new CodeCatalog("jvm", List.of())))
                .withMessageContaining("PickleFlow's");
        assertThatIllegalArgumentException().isThrownBy(() -> report.register(new CodeCatalog("gherkin", List.of())));
        report.register(CODES);
        report.register(CODES);
        assertThatIllegalArgumentException().isThrownBy(() -> report.register(new CodeCatalog("acme", List.of())))
                .withMessageContaining("different codes owned by 'acme'");
    }

    @Test
    void aCodeOrArgumentTheCatalogDoesNotDeclareIsRefused() {
        assertThatIllegalArgumentException().isThrownBy(() -> report.source(CODES, element, "HOOK_WORSE", "worse",
                Map.of(), Map.of())).withMessage("the codes of 'acme' have no HOOK_WORSE");
        assertThatIllegalArgumentException().isThrownBy(() -> report.source(CODES, element, "HOOK_BAD", "bad",
                Map.of("method", "m"), Map.of())).withMessage("acme/HOOK_BAD declares no text argument method");
        assertThatIllegalArgumentException().isThrownBy(() -> report.source(CODES, element, "HOOK_BAD", "bad",
                Map.of(), Map.of("annotation", List.of("@Before")))).withMessage(
                "acme/HOOK_BAD declares no list argument annotation");
    }

    private static <T> T stub(Class<T> type) {
        return type.cast(Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[]{type}, (proxy, method, args) -> {
            throw new UnsupportedOperationException(method.getName());
        }));
    }
}
