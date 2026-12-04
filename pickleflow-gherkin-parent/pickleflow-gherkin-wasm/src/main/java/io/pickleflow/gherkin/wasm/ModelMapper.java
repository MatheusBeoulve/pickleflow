package io.pickleflow.gherkin.wasm;

import io.pickleflow.gherkin.model.Background;
import io.pickleflow.gherkin.model.Comment;
import io.pickleflow.gherkin.model.DataTable;
import io.pickleflow.gherkin.model.DocString;
import io.pickleflow.gherkin.model.ExampleRow;
import io.pickleflow.gherkin.model.Examples;
import io.pickleflow.gherkin.model.Feature;
import io.pickleflow.gherkin.model.Rule;
import io.pickleflow.gherkin.model.Scenario;
import io.pickleflow.gherkin.model.StepKeyword;
import io.pickleflow.gherkin.model.StepNode;
import io.pickleflow.gherkin.model.Tag;
import io.pickleflow.gherkin.edit.GherkinDocument;
import io.pickleflow.gherkin.syntax.GherkinFormatter;
import io.pickleflow.gherkin.syntax.TextEdit;
import org.jspecify.annotations.Nullable;
import org.teavm.jso.JSObject;
import org.teavm.jso.core.JSArray;
import org.teavm.jso.core.JSMapLike;
import org.teavm.jso.core.JSObjects;
import org.teavm.jso.core.JSString;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Serializes {@code pickleflow-gherkin-api} models and {@link TextEdit}s to/from plain JS objects for
 * {@link GherkinSession} and {@link WasmDocument}.
 */
final class ModelMapper {

    private ModelMapper() {}

    static JSArray<@Nullable JSObject> features(List<Feature> features) {
        JSArray<@Nullable JSObject> array = JsData.array(features.size());
        for (int i = 0; i < features.size(); i++) {
            array.set(i, feature(features.get(i)));
        }
        return array;
    }

    static JSObject feature(Feature feature) {
        JSMapLike<@Nullable JSObject> obj = JsData.object();
        JsData.put(obj, "id", feature.id());
        JsData.put(obj, "language", feature.language());
        JsData.put(obj, "extended", feature.extended());
        JsData.put(obj, "name", feature.name());
        JsData.put(obj, "description", feature.description());
        JsData.put(obj, "line", feature.line());
        JsData.put(obj, "column", feature.column());
        JsData.put(obj, "tags", tags(feature.tags()));
        Background background = feature.background();
        JsData.put(obj, "background", background != null ? background(background) : null);
        JsData.put(obj, "scenarios", scenarios(feature.scenarios()));
        List<Rule> rulesList = feature.rules();
        JSArray<@Nullable JSObject> jsRules = JsData.array(rulesList.size());
        for (int i = 0; i < rulesList.size(); i++) {
            jsRules.set(i, rule(rulesList.get(i)));
        }
        JsData.put(obj, "rules", jsRules);
        List<Comment> commentsList = feature.comments();
        JSArray<@Nullable JSObject> jsComments = JsData.array(commentsList.size());
        for (int i = 0; i < commentsList.size(); i++) {
            Comment comment = commentsList.get(i);
            JSMapLike<@Nullable JSObject> c = JsData.object();
            JsData.put(c, "text", comment.text());
            JsData.put(c, "line", comment.line());
            jsComments.set(i, c);
        }
        JsData.put(obj, "comments", jsComments);
        return obj;
    }

    static JSObject rule(Rule rule) {
        JSMapLike<@Nullable JSObject> obj = JsData.object();
        JsData.put(obj, "id", rule.id());
        JsData.put(obj, "name", rule.name());
        JsData.put(obj, "description", rule.description());
        JsData.put(obj, "line", rule.line());
        JsData.put(obj, "column", rule.column());
        JsData.put(obj, "tags", tags(rule.tags()));
        Background background = rule.background();
        JsData.put(obj, "background", background != null ? background(background) : null);
        JsData.put(obj, "scenarios", scenarios(rule.scenarios()));
        return obj;
    }

    static JSObject background(Background background) {
        JSMapLike<@Nullable JSObject> obj = JsData.object();
        JsData.put(obj, "name", background.name());
        JsData.put(obj, "description", background.description());
        JsData.put(obj, "line", background.line());
        JsData.put(obj, "column", background.column());
        JsData.put(obj, "steps", steps(background.steps()));
        return obj;
    }

    static JSArray<@Nullable JSObject> scenarios(List<Scenario> scenarios) {
        JSArray<@Nullable JSObject> array = JsData.array(scenarios.size());
        for (int i = 0; i < scenarios.size(); i++) {
            array.set(i, scenario(scenarios.get(i)));
        }
        return array;
    }

    static JSObject scenario(Scenario scenario) {
        JSMapLike<@Nullable JSObject> obj = JsData.object();
        JsData.put(obj, "id", scenario.id());
        JsData.put(obj, "keyword", scenario.keyword());
        JsData.put(obj, "outline", scenario.isOutline());
        JsData.put(obj, "name", scenario.name());
        JsData.put(obj, "description", scenario.description());
        JsData.put(obj, "line", scenario.line());
        JsData.put(obj, "column", scenario.column());
        JsData.put(obj, "tags", tags(scenario.tags()));
        JsData.put(obj, "steps", steps(scenario.steps()));
        List<Examples> examplesList = scenario.examples();
        JSArray<@Nullable JSObject> jsExamples = JsData.array(examplesList.size());
        for (int i = 0; i < examplesList.size(); i++) {
            jsExamples.set(i, examples(examplesList.get(i)));
        }
        JsData.put(obj, "examples", jsExamples);
        ExampleRow origin = scenario.origin();
        if (origin != null) {
            JSMapLike<@Nullable JSObject> jsOrigin = JsData.object();
            JsData.put(jsOrigin, "examplesName", origin.examples().name());
            JsData.put(jsOrigin, "index", origin.index());
            JsData.put(jsOrigin, "number", origin.number());
            JsData.put(jsOrigin, "values", JsData.toJs(origin.values()));
            JsData.put(jsOrigin, "line", origin.location().line());
            JsData.put(jsOrigin, "column", origin.location().column());
            JsData.put(obj, "exampleRow", jsOrigin);
        } else {
            JsData.put(obj, "exampleRow", (JSObject) null);
        }
        return obj;
    }

    static JSObject examples(Examples examples) {
        JSMapLike<@Nullable JSObject> obj = JsData.object();
        JsData.put(obj, "name", examples.name());
        JsData.put(obj, "description", examples.description());
        JsData.put(obj, "line", examples.line());
        JsData.put(obj, "column", examples.column());
        JsData.put(obj, "tags", tags(examples.tags()));
        JsData.put(obj, "headers", JsData.toStringArray(examples.headers()));
        JsData.put(obj, "rows", tableRows(examples.rows()));
        return obj;
    }

    static JSArray<@Nullable JSObject> steps(List<StepNode> steps) {
        JSArray<@Nullable JSObject> array = JsData.array(steps.size());
        for (int i = 0; i < steps.size(); i++) {
            StepNode step = steps.get(i);
            JSMapLike<@Nullable JSObject> obj = JsData.object();
            JsData.put(obj, "keyword", step.keyword().name());
            JsData.put(obj, "rawKeyword", step.rawKeyword());
            JsData.put(obj, "text", step.text());
            JsData.put(obj, "line", step.line());
            JsData.put(obj, "column", step.column());
            DataTable dataTable = step.dataTable();
            JsData.put(obj, "dataTable", dataTable != null ? tableRows(dataTable.rows()) : null);
            DocString docString = step.docString();
            if (docString != null) {
                JSMapLike<@Nullable JSObject> ds = JsData.object();
                JsData.put(ds, "contentType", docString.contentType());
                JsData.put(ds, "content", docString.content());
                JsData.put(ds, "delimiter", docString.delimiter());
                JsData.put(obj, "docString", ds);
            } else {
                JsData.put(obj, "docString", (JSObject) null);
            }
            array.set(i, obj);
        }
        return array;
    }

    private static JSArray<@Nullable JSObject> tableRows(List<List<String>> rows) {
        JSArray<@Nullable JSObject> jsRows = JsData.array(rows.size());
        for (int i = 0; i < rows.size(); i++) {
            jsRows.set(i, JsData.toStringArray(rows.get(i)));
        }
        return jsRows;
    }

    static JSArray<@Nullable JSObject> tags(List<Tag> tags) {
        JSArray<@Nullable JSObject> array = JsData.array(tags.size());
        for (int i = 0; i < tags.size(); i++) {
            array.set(i, toJs(tags.get(i)));
        }
        return array;
    }

    static JSObject toJs(Tag tag) {
        JSMapLike<@Nullable JSObject> obj = JsData.object();
        JsData.put(obj, "name", tag.name());
        JsData.put(obj, "attributes", JsData.toJs(tag.attributes()));
        JsData.put(obj, "line", tag.line());
        JsData.put(obj, "column", tag.column());
        return obj;
    }

    static GherkinFormatter.Options parseFormatOptions(@Nullable JSObject options, String text) {
        if (options == null || JSObjects.isUndefined(options)) {
            return GherkinFormatter.Options.preservingLineSeparator(text);
        }
        if (!JsData.isPlainObject(options)) {
            throw new IllegalArgumentException("Expected formatting options object");
        }
        boolean preserveLineSeparator = JsData.getBoolean(options, "preserveLineSeparator", true);
        GherkinFormatter.Options resolved = preserveLineSeparator
                ? GherkinFormatter.Options.preservingLineSeparator(text)
                : GherkinFormatter.Options.DEFAULT;
        String indent = JsData.getString(options, "indent");
        if (indent != null) {
            resolved = resolved.withIndent(indent);
        }
        Integer tagWrapColumn = JsData.getInt(options, "tagWrapColumn");
        if (tagWrapColumn != null) {
            resolved = resolved.withTagWrapColumn(tagWrapColumn);
        }
        String lineSeparator = JsData.getString(options, "lineSeparator");
        if (lineSeparator != null) {
            resolved = resolved.withLineSeparator(lineSeparator);
        }
        return resolved;
    }

    static String applyTextEdits(String text, @Nullable JSObject edits) {
        if (edits == null || !JsData.isArray(edits)) {
            throw new IllegalArgumentException("Expected array of text edits");
        }
        JSArray<@Nullable JSObject> arr = edits.cast();
        List<TextEdit> parsed = new ArrayList<>(arr.getLength());
        for (int i = 0; i < arr.getLength(); i++) {
            JSObject entry = arr.get(i);
            if (entry == null || !JsData.isPlainObject(entry)) {
                throw new IllegalArgumentException("Expected edit object at index " + i);
            }
            int offset = JsData.requireInt(entry, "offset");
            int end = JsData.requireInt(entry, "end");
            String replacement = JsData.requireString(entry, "replacement");
            parsed.add(new TextEdit(offset, end, replacement));
        }
        return TextEdit.apply(text, parsed);
    }

    static JSArray<@Nullable JSObject> textEdits(List<TextEdit> edits) {
        JSArray<@Nullable JSObject> array = JsData.array(edits.size());
        for (int i = 0; i < edits.size(); i++) {
            TextEdit edit = edits.get(i);
            JSMapLike<@Nullable JSObject> entry = JsData.object();
            JsData.put(entry, "offset", edit.offset());
            JsData.put(entry, "end", edit.end());
            JsData.put(entry, "replacement", edit.replacement());
            array.set(i, entry);
        }
        return array;
    }

    static JSArray<@Nullable JSObject> scenarioMatches(List<GherkinDocument.ScenarioMatch> matches) {
        JSArray<@Nullable JSObject> array = JsData.array(matches.size());
        for (int i = 0; i < matches.size(); i++) {
            GherkinDocument.ScenarioMatch match = matches.get(i);
            JSMapLike<@Nullable JSObject> entry = JsData.object();
            JsData.put(entry, "feature", match.featureIndex());
            if (match.inRule()) {
                JsData.put(entry, "rule", match.ruleIndex());
            } else {
                JsData.put(entry, "rule", (JSObject) null);
            }
            JsData.put(entry, "scenario", match.scenarioIndex());
            array.set(i, entry);
        }
        return array;
    }

    static @Nullable String asTagString(@Nullable JSObject raw) {
        if (raw != null && !JSObjects.isUndefined(raw) && "string".equals(JSObjects.typeOf(raw))) {
            JSString str = raw.cast();
            return str.stringValue();
        }
        return null;
    }

    static Tag parseTagObject(@Nullable JSObject raw) {
        if (raw == null || JSObjects.isUndefined(raw) || !JsData.isPlainObject(raw)) {
            throw new IllegalArgumentException("Expected string or tag object { name, attributes }");
        }
        String name = JsData.requireString(raw, "name");
        JSObject attrsRaw = JsData.getObject(raw, "attributes");
        if (attrsRaw == null) {
            return Tag.of(name);
        }
        Object converted = JsData.fromJs(attrsRaw);
        if (!(converted instanceof Map<?, ?> map)) {
            throw new IllegalArgumentException("Expected object for 'tag.attributes'");
        }
        Map<String, Object> attributes = new LinkedHashMap<>();
        map.forEach((key, value) -> {
            if (value == null) {
                throw new IllegalArgumentException("Tag attribute '" + key + "' cannot be null");
            }
            attributes.put(String.valueOf(key), value);
        });
        return Tag.of(name, attributes);
    }

    static StepNode parseStep(@Nullable JSObject stepOrKeyword, @Nullable String textArg) {
        if (stepOrKeyword == null || JSObjects.isUndefined(stepOrKeyword)) {
            throw new IllegalArgumentException("Expected step object or keyword string");
        }
        if ("string".equals(JSObjects.typeOf(stepOrKeyword))) {
            JSString str = stepOrKeyword.cast();
            String rawKeyword = str.stringValue();
            if (textArg == null) {
                throw new IllegalArgumentException("Missing required step text argument");
            }
            return StepNode.builder()
                    .keyword(parseFallbackKeyword(rawKeyword))
                    .rawKeyword(rawKeyword)
                    .text(textArg)
                    .build();
        }
        if (!JsData.isPlainObject(stepOrKeyword)) {
            throw new IllegalArgumentException("Expected step object or keyword string");
        }
        String text = JsData.requireString(stepOrKeyword, "text");
        String keywordName = JsData.getString(stepOrKeyword, "keyword");
        String rawKeyword = JsData.getString(stepOrKeyword, "rawKeyword");
        StepKeyword keyword = keywordName != null ? parseFallbackKeyword(keywordName)
                : (rawKeyword != null ? parseFallbackKeyword(rawKeyword) : StepKeyword.GIVEN);
        String resolvedRawKeyword = rawKeyword != null ? rawKeyword : keywordName;
        List<List<String>> rows = JsData.getTable(stepOrKeyword, "dataTable");
        DataTable table = rows != null ? DataTable.of(rows) : null;
        JSObject dsRaw = JsData.getObject(stepOrKeyword, "docString");
        DocString docString = null;
        if (dsRaw != null) {
            String contentType = JsData.getString(dsRaw, "contentType");
            String content = JsData.requireString(dsRaw, "content");
            String delimiter = JsData.getString(dsRaw, "delimiter");
            docString = delimiter != null
                    ? new DocString(contentType, content, delimiter)
                    : new DocString(contentType, content);
        }
        return StepNode.builder()
                .keyword(keyword)
                .rawKeyword(resolvedRawKeyword)
                .text(text)
                .dataTable(table)
                .docString(docString)
                .build();
    }

    private static StepKeyword parseFallbackKeyword(String rawKeyword) {
        try {
            return StepKeyword.fromString(rawKeyword);
        } catch (IllegalArgumentException ignored) {
            return StepKeyword.GIVEN;
        }
    }
}
