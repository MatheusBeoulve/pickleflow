package io.github.pickleflow.gherkin.wasm;

import io.github.pickleflow.gherkin.edit.GherkinDocument;
import io.github.pickleflow.gherkin.model.Background;
import io.github.pickleflow.gherkin.model.DataTable;
import io.github.pickleflow.gherkin.model.DocString;
import io.github.pickleflow.gherkin.model.ExampleRow;
import io.github.pickleflow.gherkin.model.Examples;
import io.github.pickleflow.gherkin.model.Feature;
import io.github.pickleflow.gherkin.model.GherkinException;
import io.github.pickleflow.gherkin.model.Rule;
import io.github.pickleflow.gherkin.model.Scenario;
import io.github.pickleflow.gherkin.model.StepKeyword;
import io.github.pickleflow.gherkin.model.StepNode;
import io.github.pickleflow.gherkin.model.Tag;
import io.github.pickleflow.gherkin.syntax.GherkinFormatter;
import io.github.pickleflow.gherkin.syntax.TextEdit;
import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Turns {@code pickleflow-gherkin-api} models into the {@link Plain} values the JavaScript API returns, and reads the
 * models, edits, options and selectors its callers pass, as {@link Plain} values, checking them.
 */
final class ModelMapper {

    private ModelMapper() {}

    static List<@Nullable Object> features(List<Feature> features) {
        return Plain.array(features, ModelMapper::feature);
    }

    static Map<String, @Nullable Object> feature(Feature feature) {
        Map<String, @Nullable Object> item = Plain.object();
        item.put("id", feature.id());
        item.put("language", feature.language());
        item.put("extended", feature.extended());
        item.put("name", feature.name());
        item.put("description", feature.description());
        item.put("line", feature.line());
        item.put("column", feature.column());
        item.put("tags", tags(feature.tags()));
        Background background = feature.background();
        item.put("background", background != null ? background(background) : null);
        item.put("scenarios", scenarios(feature.scenarios()));
        item.put("rules", Plain.array(feature.rules(), ModelMapper::rule));
        item.put("comments", Plain.array(feature.comments(), comment -> {
            Map<String, @Nullable Object> entry = Plain.object();
            entry.put("text", comment.text());
            entry.put("line", comment.line());
            return entry;
        }));
        return item;
    }

    static Map<String, @Nullable Object> rule(Rule rule) {
        Map<String, @Nullable Object> item = Plain.object();
        item.put("id", rule.id());
        item.put("name", rule.name());
        item.put("description", rule.description());
        item.put("line", rule.line());
        item.put("column", rule.column());
        item.put("tags", tags(rule.tags()));
        Background background = rule.background();
        item.put("background", background != null ? background(background) : null);
        item.put("scenarios", scenarios(rule.scenarios()));
        return item;
    }

    static Map<String, @Nullable Object> background(Background background) {
        Map<String, @Nullable Object> item = Plain.object();
        item.put("name", background.name());
        item.put("description", background.description());
        item.put("line", background.line());
        item.put("column", background.column());
        item.put("steps", steps(background.steps()));
        return item;
    }

    static List<@Nullable Object> scenarios(List<Scenario> scenarios) {
        return Plain.array(scenarios, ModelMapper::scenario);
    }

    static Map<String, @Nullable Object> scenario(Scenario scenario) {
        Map<String, @Nullable Object> item = Plain.object();
        item.put("id", scenario.id());
        item.put("keyword", scenario.keyword());
        item.put("outline", scenario.isOutline());
        item.put("name", scenario.name());
        item.put("description", scenario.description());
        item.put("line", scenario.line());
        item.put("column", scenario.column());
        item.put("tags", tags(scenario.tags()));
        item.put("steps", steps(scenario.steps()));
        item.put("examples", Plain.array(scenario.examples(), ModelMapper::examples));
        ExampleRow origin = scenario.origin();
        if (origin != null) {
            Map<String, @Nullable Object> row = Plain.object();
            row.put("examplesName", origin.examples().name());
            row.put("index", origin.index());
            row.put("number", origin.number());
            row.put("values", origin.values());
            row.put("line", origin.location().line());
            row.put("column", origin.location().column());
            item.put("exampleRow", row);
        } else {
            item.put("exampleRow", null);
        }
        return item;
    }

    static Map<String, @Nullable Object> examples(Examples examples) {
        Map<String, @Nullable Object> item = Plain.object();
        item.put("name", examples.name());
        item.put("description", examples.description());
        item.put("line", examples.line());
        item.put("column", examples.column());
        item.put("tags", tags(examples.tags()));
        item.put("headers", examples.headers());
        item.put("rows", examples.rows());
        return item;
    }

    static List<@Nullable Object> steps(List<StepNode> steps) {
        return Plain.array(steps, step -> {
            Map<String, @Nullable Object> item = Plain.object();
            item.put("keyword", step.keyword().name());
            item.put("rawKeyword", step.rawKeyword());
            item.put("text", step.text());
            item.put("line", step.line());
            item.put("column", step.column());
            DataTable dataTable = step.dataTable();
            item.put("dataTable", dataTable != null ? dataTable.rows() : null);
            DocString docString = step.docString();
            if (docString != null) {
                Map<String, @Nullable Object> doc = Plain.object();
                doc.put("contentType", docString.contentType());
                doc.put("content", docString.content());
                doc.put("delimiter", docString.delimiter());
                doc.put("line", docString.line());
                item.put("docString", doc);
            } else {
                item.put("docString", null);
            }
            return item;
        });
    }

    static List<@Nullable Object> tags(List<Tag> tags) {
        return Plain.array(tags, ModelMapper::tag);
    }

    static Map<String, @Nullable Object> tag(Tag tag) {
        Map<String, @Nullable Object> item = Plain.object();
        item.put("name", tag.name());
        item.put("attributes", tag.attributes());
        item.put("line", tag.line());
        item.put("column", tag.column());
        return item;
    }

    static List<@Nullable Object> scenarioMatches(List<GherkinDocument.ScenarioMatch> matches) {
        return Plain.array(matches, match -> {
            Map<String, @Nullable Object> item = Plain.object();
            item.put("feature", match.featureIndex());
            item.put("rule", match.inRule() ? match.ruleIndex() : null);
            item.put("scenario", match.scenarioIndex());
            return item;
        });
    }

    /**
     * @param options {@code { preserveLineSeparator?, indent?, tagWrapColumn?, lineSeparator? }}, or {@code null}
     * @param text    the text to format, whose line separator is kept unless the options say otherwise
     * @return the formatter options they select
     * @throws IllegalArgumentException if {@code options} is not an object or has a property of the wrong type
     */
    static GherkinFormatter.Options parseFormatOptions(@Nullable Object options, String text) {
        if (options == null) {
            return GherkinFormatter.Options.preservingLineSeparator(text);
        }
        if (!Plain.isObject(options)) {
            throw new IllegalArgumentException("Expected formatting options object");
        }
        GherkinFormatter.Options resolved = Plain.getBoolean(options, "preserveLineSeparator", true)
                ? GherkinFormatter.Options.preservingLineSeparator(text)
                : GherkinFormatter.Options.DEFAULT;
        String indent = Plain.getString(options, "indent");
        if (indent != null) {
            resolved = resolved.withIndent(indent);
        }
        Integer tagWrapColumn = Plain.getInt(options, "tagWrapColumn");
        if (tagWrapColumn != null) {
            resolved = resolved.withTagWrapColumn(tagWrapColumn);
        }
        String lineSeparator = Plain.getString(options, "lineSeparator");
        if (lineSeparator != null) {
            resolved = resolved.withLineSeparator(lineSeparator);
        }
        return resolved;
    }

    /**
     * @param text  the text to edit
     * @param edits an array of {@code { offset, end, replacement }}
     * @return {@code text} with the edits applied
     * @throws IllegalArgumentException if {@code edits} is not an array of edits
     */
    static String applyTextEdits(String text, @Nullable Object edits) {
        if (!(edits instanceof List<?> entries)) {
            throw new IllegalArgumentException("Expected array of text edits");
        }
        List<TextEdit> parsed = new ArrayList<>(entries.size());
        for (int i = 0; i < entries.size(); i++) {
            Object entry = entries.get(i);
            if (!Plain.isObject(entry)) {
                throw new IllegalArgumentException("Expected edit object at index " + i);
            }
            parsed.add(new TextEdit(Plain.requireInt(entry, "offset"), Plain.requireInt(entry, "end"),
                    Plain.requireString(entry, "replacement")));
        }
        return TextEdit.apply(text, parsed);
    }

    /**
     * @param raw a tag object {@code { name, attributes? }}
     * @return the tag
     * @throws IllegalArgumentException if it is not a tag object, or an attribute is {@code null}
     */
    static Tag parseTagObject(@Nullable Object raw) {
        if (!Plain.isObject(raw)) {
            throw new IllegalArgumentException("Expected string or tag object { name, attributes }");
        }
        String name = Plain.requireString(raw, "name");
        Map<?, ?> given = Plain.getObject(raw, "attributes");
        if (given == null) {
            return Tag.of(name);
        }
        Map<String, Object> attributes = new LinkedHashMap<>();
        given.forEach((key, value) -> {
            if (value == null) {
                throw new IllegalArgumentException("Tag attribute '" + key + "' cannot be null");
            }
            attributes.put(String.valueOf(key), value);
        });
        return Tag.of(name, attributes);
    }

    /**
     * @param stepOrKeyword a step object {@code { text, keyword?, rawKeyword?, dataTable?, docString? }}, or a keyword
     * @param text          the step's text, when {@code stepOrKeyword} is a keyword
     * @return the step
     * @throws IllegalArgumentException if they do not describe a step
     */
    static StepNode parseStep(@Nullable Object stepOrKeyword, @Nullable String text) {
        if (stepOrKeyword instanceof String rawKeyword) {
            if (text == null) {
                throw new IllegalArgumentException("Missing required step text argument");
            }
            return StepNode.builder()
                    .keyword(keyword(rawKeyword))
                    .rawKeyword(rawKeyword)
                    .text(text)
                    .build();
        }
        if (!Plain.isObject(stepOrKeyword)) {
            throw new IllegalArgumentException("Expected step object or keyword string");
        }
        String stepText = Plain.requireString(stepOrKeyword, "text");
        String keywordName = Plain.getString(stepOrKeyword, "keyword");
        String rawKeyword = Plain.getString(stepOrKeyword, "rawKeyword");
        StepKeyword keyword = keywordName != null ? keyword(keywordName)
                : rawKeyword != null ? keyword(rawKeyword) : StepKeyword.GIVEN;
        List<List<String>> rows = Plain.getTable(stepOrKeyword, "dataTable");
        Map<?, ?> doc = Plain.getObject(stepOrKeyword, "docString");
        DocString docString = null;
        if (doc != null) {
            String contentType = Plain.getString(doc, "contentType");
            String content = Plain.requireString(doc, "content");
            String delimiter = Plain.getString(doc, "delimiter");
            Integer line = Plain.getInt(doc, "line");
            docString = new DocString(contentType, content,
                    delimiter != null ? delimiter : DocString.QUOTES, line != null ? line : 0);
        }
        return StepNode.builder()
                .keyword(keyword)
                .rawKeyword(rawKeyword != null ? rawKeyword : keywordName)
                .text(stepText)
                .dataTable(rows != null ? DataTable.of(rows) : null)
                .docString(docString)
                .build();
    }

    /**
     * Finds the node a JavaScript selector names among nodes with {@code names}.
     *
     * @param names    the nodes' names, in order
     * @param selector an index, or a name
     * @param label    how messages name the node, such as {@code scenario}
     * @return the index it selects
     * @throws GherkinException         if it names no node
     * @throws IllegalArgumentException if it is neither an index nor a name
     */
    static int resolveIndex(List<String> names, @Nullable Object selector, String label) {
        if (selector == null) {
            throw new IllegalArgumentException("Missing required selector '" + label + "'");
        }
        if (selector instanceof Number number) {
            Integer index = Plain.asInt(number);
            if (index == null) {
                throw new IllegalArgumentException("Expected integer index for '" + label + "'");
            }
            if (index < 0 || index >= names.size()) {
                throw new GherkinException("No " + label + " at index " + index);
            }
            return index;
        }
        if (selector instanceof String name) {
            int index = names.indexOf(name);
            if (index < 0) {
                throw new GherkinException("No " + label + " named '" + name + "'");
            }
            return index;
        }
        throw new IllegalArgumentException("Expected number or string for '" + label + "'");
    }

    /** The step keyword {@code raw} names, or {@code GIVEN} when it names none. */
    private static StepKeyword keyword(String raw) {
        try {
            return StepKeyword.fromString(raw);
        } catch (IllegalArgumentException ignored) {
            return StepKeyword.GIVEN;
        }
    }
}
