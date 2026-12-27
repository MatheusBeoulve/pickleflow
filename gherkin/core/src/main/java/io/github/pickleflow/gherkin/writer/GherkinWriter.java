package io.github.pickleflow.gherkin.writer;

import io.github.pickleflow.gherkin.model.Background;
import io.github.pickleflow.gherkin.model.Comment;
import io.github.pickleflow.gherkin.model.DataTable;
import io.github.pickleflow.gherkin.model.DocString;
import io.github.pickleflow.gherkin.model.Examples;
import io.github.pickleflow.gherkin.model.Feature;
import io.github.pickleflow.gherkin.model.GherkinException;
import io.github.pickleflow.gherkin.model.Rule;
import io.github.pickleflow.gherkin.model.Scenario;
import io.github.pickleflow.gherkin.model.StepNode;
import io.github.pickleflow.gherkin.model.Tag;
import io.github.pickleflow.gherkin.model.dialect.GherkinDialect;
import io.github.pickleflow.gherkin.model.dialect.GherkinDialects;
import io.github.pickleflow.gherkin.api.docstring.DocStringLanguages;
import io.github.pickleflow.gherkin.parser.GherkinParser;
import io.github.pickleflow.gherkin.syntax.GherkinFormatter;
import io.github.pickleflow.gherkin.syntax.GherkinSyntaxParser;
import io.github.pickleflow.gherkin.tag.TagSyntax;
import org.jspecify.annotations.Nullable;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Deque;
import java.util.List;
import java.util.Objects;
import java.util.function.Predicate;
import java.util.regex.Pattern;

/**
 * Validates model constraints and formats features with {@link GherkinFormatter}
 * so {@link io.github.pickleflow.gherkin.parser.GherkinParser} reads them back to the same model.
 *
 * <p>Two spaces per level (or as configured by {@link GherkinFormatter.Options}); a blank line before each background,
 * scenario, rule and examples; table columns aligned; tags in their order, consecutive attribute-free tags sharing a
 * line and each tag with attributes on its own (spread over lines past {@code tagWrapColumn}). Every comment is
 * printed before the first element at or after its line, at that element's depth. Missing {@code # extended: true} and
 * {@code # language:} headers are added; a feature is written as extended when it is, or when any of its tags has
 * attributes, which only Extended Gherkin can hold.</p>
 *
 * <p>A feature that Gherkin cannot hold is refused with a {@link GherkinException} rather than written so that it
 * would read back differently: a name, step text or comment with a line break, a description line that would read as
 * a comment, tag, table row, DocString, header or step, or, in an extended feature, an attribute-free tag whose name
 * would read as attributes.</p>
 *
 * <p>The model does not record which header keyword a file used: headers are printed with their dialect's canonical
 * keyword, the first it declares ({@code Feature}, {@code Funcionalidade}, ...). Steps keep the keyword they were
 * written with.</p>
 *
 * @since 0.1.0
 */
public final class GherkinWriter {

    private static final Pattern LANGUAGE_HEADER = Pattern.compile("\\s*language\\s*:.*");
    private static final Pattern EXTENDED_HEADER = Pattern.compile("\\s*extended\\s*:.*", Pattern.CASE_INSENSITIVE);
    private static final Pattern EXTENDED_TRUE = Pattern.compile("\\s*extended\\s*:\\s*true\\s*",
            Pattern.CASE_INSENSITIVE);
    /** Characters an attribute-free tag name cannot hold in Extended Gherkin, where they open attributes. */
    private static final String ANNOTATION_SYNTAX = "()[]{},=\"'#";

    private final GherkinDialects dialects;
    private final DocStringLanguages languages;
    private final GherkinFormatter.Options options;
    private final GherkinSyntaxParser syntaxParser;

    /**
     * Writes English, printing DocStrings as written.
     */
    public GherkinWriter() {
        this(GherkinDialects.standard());
    }

    /**
     * Prints DocStrings as written.
     *
     * @param dialects the dialects keywords are written from
     */
    public GherkinWriter(GherkinDialects dialects) {
        this(dialects, DocStringLanguages.none());
    }

    /**
     * @param dialects  the dialects keywords are written from
     * @param languages the languages that format DocString content of their content types; content no language
     *                  formats is printed as written
     */
    public GherkinWriter(GherkinDialects dialects, DocStringLanguages languages) {
        this(dialects, languages, GherkinFormatter.Options.DEFAULT);
    }

    /**
     * @param dialects  the dialects keywords are written from
     * @param languages the languages that format DocString content of their content types
     * @param options   formatting options passed to {@link GherkinFormatter}
     */
    public GherkinWriter(GherkinDialects dialects, DocStringLanguages languages, GherkinFormatter.Options options) {
        this.dialects = Objects.requireNonNull(dialects, "dialects");
        this.languages = Objects.requireNonNull(languages, "languages");
        this.options = Objects.requireNonNull(options, "options");
        this.syntaxParser = new GherkinSyntaxParser(this.dialects);
    }

    /**
     * @param feature the feature
     * @return its text
     * @throws GherkinException if the feature's language has no dialect here, or the feature cannot be written
     */
    public String write(Feature feature) {
        String raw = new Page(Objects.requireNonNull(feature, "feature"), null).print();
        return GherkinFormatter.format(syntaxParser.parse(raw), languages, options);
    }

    /**
     * Prints the features of one file, a blank line apart; a feature gets only the headers that differ from the one
     * before it.
     *
     * @param features features, in order
     * @return the file's text
     * @throws GherkinException if a feature's language has no dialect here, or a feature cannot be written
     */
    public String write(List<Feature> features) {
        Objects.requireNonNull(features, "features");
        if (features.isEmpty()) {
            return "";
        }
        StringBuilder raw = new StringBuilder();
        Feature previous = null;
        for (Feature feature : features) {
            Objects.requireNonNull(feature, "feature");
            if (previous != null) {
                raw.append('\n');
            }
            raw.append(new Page(feature, previous).print());
            previous = feature;
        }
        return GherkinFormatter.format(syntaxParser.parse(raw.toString()), languages, options);
    }

    /** Whether a feature is written as Extended Gherkin: it says so, or one of its tags has attributes. */
    private static boolean extended(Feature feature) {
        if (feature.extended() || annotated(feature.tags())) {
            return true;
        }
        for (Scenario scenario : feature.scenarios()) {
            if (annotated(scenario)) {
                return true;
            }
        }
        for (Rule rule : feature.rules()) {
            if (annotated(rule.tags()) || rule.scenarios().stream().anyMatch(GherkinWriter::annotated)) {
                return true;
            }
        }
        return false;
    }

    private static boolean annotated(Scenario scenario) {
        return annotated(scenario.tags()) || scenario.examples().stream().anyMatch(examples -> annotated(examples.tags()));
    }

    private static boolean annotated(List<Tag> tags) {
        return tags.stream().anyMatch(Tag::isAnnotation);
    }

    /** Validates one feature and prints unformatted Gherkin for {@link GherkinFormatter} to format. */
    private final class Page {

        private final Feature feature;
        private final @Nullable Feature previous;
        private final GherkinDialect dialect;
        private final boolean extended;
        private final Predicate<String> descriptionLines;
        private final Deque<Comment> comments;
        private final StringBuilder text = new StringBuilder();
        private int depth;

        Page(Feature feature, @Nullable Feature previous) {
            this.feature = feature;
            this.previous = previous;
            this.dialect = dialects.find(feature.language())
                    .orElseThrow(() -> new GherkinException("No dialect for language '" + feature.language() + "'"));
            this.extended = extended(feature);
            this.descriptionLines = GherkinParser.descriptionLines(dialect);
            List<Comment> sorted = new ArrayList<>();
            for (Comment comment : feature.comments()) {
                if (breaks(comment.text())) {
                    throw new GherkinException("Cannot write the comment '" + comment.text() + "': it holds a line break");
                }
                boolean contradicts = extended && EXTENDED_HEADER.matcher(comment.text()).matches()
                        && !EXTENDED_TRUE.matcher(comment.text()).matches();
                sorted.add(contradicts ? new Comment(" extended: true", comment.line()) : comment);
            }
            sorted.sort(Comparator.comparingInt(Comment::line));
            this.comments = new ArrayDeque<>(sorted);
        }

        String print() {
            headers();
            element(feature.line(), false);
            tags(feature.tags());
            line(dialect.defaultFeatureKeyword().strip() + ":" + named("feature", feature.name()));
            nested(() -> {
                description(feature.description());
                if (feature.background() != null) {
                    background(feature.background());
                }
                feature.scenarios().forEach(this::scenario);
                feature.rules().forEach(this::rule);
            });
            while (!comments.isEmpty()) {
                line("#" + comments.poll().text());
            }
            return text.toString();
        }

        private void headers() {
            boolean saysExtended = comments.stream().anyMatch(c -> EXTENDED_HEADER.matcher(c.text()).matches());
            boolean saysLanguage = comments.stream().anyMatch(c -> LANGUAGE_HEADER.matcher(c.text()).matches());
            boolean wasExtended = previous != null && extended(previous);
            String wasLanguage = previous != null ? previous.language() : "en";
            if (extended != wasExtended && !saysExtended) {
                text.append("# extended: ").append(extended).append('\n');
            }
            if (!feature.language().equalsIgnoreCase(wasLanguage) && !saysLanguage) {
                text.append("# language: ").append(feature.language()).append('\n');
            }
        }

        private void rule(Rule rule) {
            element(rule.line(), true);
            tags(rule.tags());
            line(dialect.defaultRuleKeyword().strip() + ":" + named("rule", rule.name()));
            nested(() -> {
                description(rule.description());
                if (rule.background() != null) {
                    background(rule.background());
                }
                rule.scenarios().forEach(this::scenario);
            });
        }

        private void background(Background background) {
            element(background.line(), true);
            line(dialect.defaultBackgroundKeyword().strip() + ":" + named("background", background.name()));
            nested(() -> {
                description(background.description());
                background.steps().forEach(this::step);
            });
        }

        private void scenario(Scenario scenario) {
            element(scenario.line(), true);
            tags(scenario.tags());
            String keyword = (scenario.isOutline() ? dialect.defaultScenarioOutlineKeyword()
                    : dialect.defaultScenarioKeyword()).strip();
            line(keyword + ":" + named("scenario", scenario.name()));
            nested(() -> {
                description(scenario.description());
                scenario.steps().forEach(this::step);
                scenario.examples().forEach(this::examples);
            });
        }

        private void examples(Examples examples) {
            element(examples.line(), true);
            tags(examples.tags());
            line(dialect.defaultExamplesKeyword().strip() + ":" + named("examples", examples.name()));
            nested(() -> {
                description(examples.description());
                if (!examples.headers().isEmpty()) {
                    List<List<String>> rows = new ArrayList<>();
                    rows.add(examples.headers());
                    rows.addAll(examples.rows());
                    table(rows);
                }
            });
        }

        private void step(StepNode step) {
            element(step.line(), false);
            String keyword = step.rawKeyword() != null && !step.rawKeyword().isBlank()
                    ? step.rawKeyword().strip() : dialect.defaultStepKeyword(step.keyword()).strip();
            if (breaks(step.text())) {
                throw new GherkinException("Cannot write the step '" + keyword + " " + step.text()
                        + "': its text holds a line break");
            }
            line(step.text().isEmpty() ? keyword : keyword + " " + step.text());
            nested(() -> {
                DocString docString = step.docString();
                DataTable table = step.dataTable();
                if (docString != null) {
                    docString(docString);
                } else if (table != null) {
                    table(table.rows());
                }
            });
        }

        private void docString(DocString docString) {
            String fence = docString.delimiter();
            String escapedFence = "\\" + fence.charAt(0) + "\\" + fence.charAt(1) + "\\" + fence.charAt(2);
            line(fence + (docString.contentType() != null ? docString.contentType().strip() : ""));
            String content = docString.content();
            if (!content.isEmpty()) {
                int pos = 0;
                int len = content.length();
                while (true) {
                    int lineEnd = nextLineBreak(content, pos);
                    String escaped = content.substring(pos, lineEnd).replace(fence, escapedFence);
                    if (escaped.isBlank()) {
                        text.append('\n');
                    } else {
                        text.append(margin()).append(escaped).append('\n');
                    }
                    if (lineEnd >= len) {
                        break;
                    }
                    pos = advanceLineBreak(content, lineEnd);
                }
            }
            line(fence);
        }

        private void table(List<List<String>> rows) {
            int columns = 0;
            for (List<String> row : rows) {
                columns = Math.max(columns, row.size());
            }
            for (List<String> row : rows) {
                StringBuilder printed = new StringBuilder("|");
                for (int c = 0; c < columns; c++) {
                    String value = c < row.size() ? cell(row.get(c)) : "";
                    printed.append(' ').append(value).append(" |");
                }
                line(printed.toString());
            }
        }

        private void tags(List<Tag> tags) {
            for (Tag tag : tags) {
                if (tag.isAnnotation()) {
                    line(TagSyntax.print(tag));
                } else {
                    if (extended && tag.nameWithoutPrefix().chars().anyMatch(c -> ANNOTATION_SYNTAX.indexOf(c) >= 0)) {
                        throw new GherkinException("Cannot write the tag " + tag.name() + " in an extended feature: "
                                + "its name would read as attributes");
                    }
                    line(tag.name());
                }
            }
        }

        /** {@code description} without the margin its text lines share, nor what trails each line. */
        private static String dedent(String description) {
            String[] lines = description.split("\n", -1);
            int margin = Integer.MAX_VALUE;
            for (String line : lines) {
                if (!line.isBlank()) {
                    margin = Math.min(margin, line.length() - line.stripLeading().length());
                }
            }
            StringBuilder dedented = new StringBuilder(description.length());
            for (int i = 0; i < lines.length; i++) {
                dedented.append(i > 0 ? "\n" : "")
                        .append(lines[i].isBlank() ? "" : lines[i].substring(margin).stripTrailing());
            }
            return dedented.toString();
        }

        private void description(String written) {
            if (written.isEmpty()) {
                return;
            }
            // a description holds its lines as written: they are indented anew under their header
            String description = written.isBlank() ? "" : dedent(written);
            if (description.isEmpty()) {
                return;
            }
            int pos = 0;
            int len = description.length();
            while (true) {
                int lineEnd = description.indexOf('\n', pos);
                if (lineEnd < 0) {
                    lineEnd = len;
                }
                String row = description.substring(pos, lineEnd);
                if (row.indexOf('\r') >= 0 || !descriptionLines.test(row)) {
                    throw new GherkinException("Cannot write the description line '" + row.strip()
                            + "': it would read back as " + (row.indexOf('\r') >= 0 ? "two lines" : "Gherkin, not text"));
                }
                if (row.isBlank()) {
                    text.append('\n');
                } else {
                    line(row);
                }
                if (lineEnd >= len) {
                    break;
                }
                pos = lineEnd + 1;
            }
        }

        /** Opens an element at {@code sourceLine}: a separating blank line when asked, then the comments before it. */
        private void element(int sourceLine, boolean separated) {
            if (separated) {
                text.append('\n');
            }
            while (!comments.isEmpty() && comments.peek().line() < sourceLine) {
                line("#" + comments.poll().text());
            }
        }

        private void nested(Runnable body) {
            depth++;
            body.run();
            depth--;
        }

        private void line(String content) {
            text.append(margin()).append(content).append('\n');
        }

        private String margin() {
            return "  ".repeat(depth);
        }

        /** The name after a header keyword, refused when a line break would end the header early. */
        private static String named(String what, String name) {
            if (breaks(name)) {
                throw new GherkinException("Cannot write the " + what + " name '" + name + "': it holds a line break");
            }
            return name.isEmpty() ? "" : " " + name;
        }

        private static boolean breaks(String text) {
            return text.indexOf('\n') >= 0 || text.indexOf('\r') >= 0;
        }

        private static String cell(String value) {
            return value.replace("\\", "\\\\").replace("|", "\\|").replace("\n", "\\n").replace("\r", "\\r");
        }

        private static int nextLineBreak(String text, int from) {
            int len = text.length();
            for (int i = from; i < len; i++) {
                char c = text.charAt(i);
                if (c == '\n' || c == '\r') {
                    return i;
                }
            }
            return len;
        }

        private static int advanceLineBreak(String text, int lineEnd) {
            if (lineEnd < text.length() && text.charAt(lineEnd) == '\r'
                    && lineEnd + 1 < text.length() && text.charAt(lineEnd + 1) == '\n') {
                return lineEnd + 2;
            }
            return lineEnd + 1;
        }
    }
}
