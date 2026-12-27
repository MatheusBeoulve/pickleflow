package io.github.pickleflow.reporting.wasm;

import org.jspecify.annotations.Nullable;
import org.teavm.jso.JSExport;
import org.teavm.jso.JSExportClasses;
import org.teavm.jso.core.JSArray;
import org.teavm.jso.core.JSString;

/**
 * WebAssembly entry points compiled by TeaVM and wrapped by {@code pickleflow-reporting.mjs}: PickleFlow's reports,
 * for a host of any language to write from a run's events.
 *
 * @since 0.1.0
 */
@JSExportClasses({PickleFlowReporting.class, WasmReport.class})
public final class PickleFlowReporting {

    private PickleFlowReporting() {
    }

    /**
     * Required by TeaVM WebAssembly GC compilation; all real entry points are {@code @JSExport}ed methods.
     *
     * @param args unused
     */
    public static void main(String[] args) {
        // nothing to start
    }

    /**
     * @param kind {@code console}, {@code junit-xml}, {@code results}, {@code events}, {@code teamcity} or
     *             {@code cucumber-json}, which writes feature files as the run gives them
     * @param detail how much of the tree TeamCity messages show: {@code scenarios}, as TeamCity's tests, {@code steps}
     *               or {@code arounds}, for an IDE
     * @param file the file the results or events are written to, as an absolute {@code file:} URI, for feature files
     *             to be written relative to it; {@code null} or empty to write them as the run gives them
     * @return the report, told of nothing yet
     * @throws IllegalArgumentException if there is no such report or detail, or {@code file} is not a URI
     */
    @JSExport
    public static WasmReport open(String kind, String detail, @Nullable String file) {
        return new WasmReport(PlainReport.open(kind, detail, file));
    }

    /**
     * @return the names of the reports there are
     */
    @JSExport
    public static JSArray<JSString> kinds() {
        JSArray<JSString> kinds = new JSArray<>(PlainReport.KINDS.size());
        for (int i = 0; i < PlainReport.KINDS.size(); i++) {
            kinds.set(i, JSString.valueOf(PlainReport.KINDS.get(i)));
        }
        return kinds;
    }
}
