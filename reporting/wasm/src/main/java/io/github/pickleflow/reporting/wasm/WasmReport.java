package io.github.pickleflow.reporting.wasm;

import org.jspecify.annotations.Nullable;
import org.teavm.jso.JSExport;
import org.teavm.jso.JSObject;

/**
 * One report of one run, as JavaScript holds it: told of each event, as {@code JSON.parse} gives it, it answers with
 * what it wrote of it; closed, with what it wrote finishing.
 *
 * @since 0.1.0
 */
public final class WasmReport {

    private final PlainReport report;

    WasmReport(PlainReport report) {
        this.report = report;
    }

    /**
     * @param event an event of the run, in the interchange events format
     * @return what the report wrote of it
     * @throws IllegalArgumentException if it is not an event, or the report was closed
     */
    @JSExport
    public String on(@Nullable JSObject event) {
        return report.on(JsData.read(event));
    }

    /**
     * @return what the report wrote finishing, such as a whole summary; empty once closed
     */
    @JSExport
    public String close() {
        return report.close();
    }
}
