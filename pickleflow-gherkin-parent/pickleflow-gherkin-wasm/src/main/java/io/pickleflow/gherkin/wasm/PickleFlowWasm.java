package io.pickleflow.gherkin.wasm;

import io.pickleflow.gherkin.model.vocabulary.GherkinVocabulary;
import io.pickleflow.gherkin.model.vocabulary.Vocabularies;
import org.jspecify.annotations.Nullable;
import org.teavm.jso.JSExport;
import org.teavm.jso.JSExportClasses;
import org.teavm.jso.JSObject;
import org.teavm.jso.core.JSMapLike;
import org.teavm.jso.core.JSObjects;

import java.util.List;

/**
 * WebAssembly entry points compiled by TeaVM and wrapped by {@code pickleflow-gherkin.mjs}.
 *
 * @since 0.1.0
 */
@JSExportClasses({PickleFlowWasm.class, GherkinSession.class, WasmDocument.class})
public final class PickleFlowWasm {

    private PickleFlowWasm() {}

    /**
     * Required by TeaVM WebAssembly GC compilation; all real entry points are {@code @JSExport}ed methods.
     *
     * @param args unused
     */
    public static void main(String[] args) {}

    /**
     * Creates a stateless session configured with {@code vocabularyData} (or {@link GherkinVocabulary#standard()} when
     * {@code null}/{@code undefined}).
     *
     * @param vocabularyData     plain JS object from {@code JSON.parse}
     * @param strictTags         whether non-provided tag information fails or warns validation
     * @param allowFlags         whether annotation-free marker tags are allowed under {@code strictTags}
     * @param strictTagsSeverity {@code "WARNING"} or {@code "ERROR"} for strict-tag findings
     * @return a configured {@link GherkinSession}
     */
    @JSExport
    public static GherkinSession create(@Nullable JSObject vocabularyData, boolean strictTags, boolean allowFlags,
                                       @Nullable String strictTagsSeverity) {
        Vocabularies.Reading reading = (vocabularyData == null || JSObjects.isUndefined(vocabularyData))
                ? new Vocabularies.Reading(GherkinVocabulary.standard(), List.of())
                : Vocabularies.read(JsData.fromJs(vocabularyData));
        return new GherkinSession(reading, strictTags, allowFlags, strictTagsSeverity);
    }

    /**
     * @return the built-in standard vocabulary as plain JS data
     */
    @JSExport
    public static @Nullable JSObject standardVocabulary() {
        return JsData.toJs(Vocabularies.write(GherkinVocabulary.standard()));
    }

    /**
     * Validates and normalizes untrusted vocabulary data from {@code JSON.parse}.
     *
     * @param vocabularyData parsed JSON value
     * @return {@code { vocabulary, problems }}
     */
    @JSExport
    public static JSObject readVocabulary(@Nullable JSObject vocabularyData) {
        Vocabularies.Reading reading = Vocabularies.read(JsData.fromJs(vocabularyData));
        JSMapLike<@Nullable JSObject> out = JsData.object();
        JsData.put(out, "vocabulary", JsData.toJs(Vocabularies.write(reading.vocabulary())));
        JsData.put(out, "problems", SyntaxMapper.vocabularyProblems(reading.problems()));
        return out;
    }
}
