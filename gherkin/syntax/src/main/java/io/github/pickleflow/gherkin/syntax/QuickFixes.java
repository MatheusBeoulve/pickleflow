package io.github.pickleflow.gherkin.syntax;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

import static io.github.pickleflow.gherkin.syntax.TableFixes.addOutlineColumn;
import static io.github.pickleflow.gherkin.syntax.TableFixes.cells;
import static io.github.pickleflow.gherkin.syntax.TableFixes.completeOutline;
import static io.github.pickleflow.gherkin.syntax.TableFixes.fitRow;
import static io.github.pickleflow.gherkin.syntax.TagFixes.addExtendedHeader;
import static io.github.pickleflow.gherkin.syntax.TagFixes.addRequiredTag;
import static io.github.pickleflow.gherkin.syntax.TagFixes.fixUnknownTag;
import static io.github.pickleflow.gherkin.syntax.TagFixes.removeTag;
import static io.github.pickleflow.gherkin.syntax.TagFixes.separateTags;
import static io.github.pickleflow.gherkin.syntax.ValueFixes.replaceAttributeValue;
import static io.github.pickleflow.gherkin.syntax.ValueFixes.replaceStepValue;

/**
 * Portable, data-driven quick fixes for {@linkplain Diagnostic diagnostics} in Extended Gherkin: adding the
 * {@code # extended: true} header, separating adjacent tags, removing repeated or misplaced tags, inserting missing
 * required tag attributes, adding required tags, renaming or removing unknown tags and attributes, adding missing
 * Scenario Outline {@code Examples} columns, adding the {@code Examples} an outline lacks or making it a plain
 * scenario, fitting a table row to its table's width, and replacing a step value its parameter type rejects with a
 * sample.
 *
 * <p>Each fix carries a stable {@link Kind}, named {@code arguments} and surgical {@link TextEdit}s matching the host
 * file's line separator, with {@link Fix#title()} wording it in English (so an editor or language server can act on,
 * filter, or localize fixes by {@link Kind} and {@code arguments} just as it does for {@link Problem}).</p>
 *
 * @since 0.1.0
 */
public final class QuickFixes {

    /** What kind of change a quick fix performs: the stable code editors and language servers act on. */
    public enum Kind {
        /** Inserts or updates {@code # extended: true} before the feature. */
        ADD_EXTENDED_HEADER,
        /** Inserts whitespace between two adjacent tags. */
        SEPARATE_TAGS,
        /** Deletes an offending {@code @Tag}. Arguments: {@code tag}. */
        REMOVE_TAG,
        /** Renames an unknown {@code @Tag} to a known one. Arguments: {@code from}, {@code to}. */
        RENAME_TAG,
        /** Adds a missing required attribute to a {@code @Tag}. Arguments: {@code tag}, {@code attribute}. */
        ADD_MISSING_ATTRIBUTE,
        /** Renames an unknown tag attribute. Arguments: {@code tag}, {@code from}, {@code to}. */
        RENAME_ATTRIBUTE,
        /** Removes an unknown tag attribute. Arguments: {@code tag}, {@code attribute}. */
        REMOVE_ATTRIBUTE,
        /** Appends a missing {@code <column>} to the outline's {@code Examples}. Arguments: {@code column}. */
        ADD_OUTLINE_COLUMN,
        /** Adds a required {@code @Tag}, with placeholders for its required attributes, on a line of its own above the
         * innermost element that may carry it: the one missing it, or an enclosing one. Arguments: {@code tag}. */
        ADD_REQUIRED_TAG,
        /** Replaces a step's value that its parameter type rejects with a sample it accepts. Arguments: {@code value},
         * {@code parameterType}, {@code sample}. */
        REPLACE_STEP_VALUE,
        /** Replaces a tag attribute's value its enum does not have with one of its constants, kept quoted when it
         * was. Arguments: {@code tag}, {@code attribute}, {@code from}, {@code to}. */
        REPLACE_ATTRIBUTE_VALUE,
        /** Adds an {@code Examples} table to an outline that has none, a column for each {@code <column>} it names
         * and one row to fill in. Arguments: {@code columns}, its columns joined with {@code ", "}. */
        ADD_EXAMPLES,
        /** Rewrites an outline naming no {@code <column>} and having no {@code Examples} as a plain scenario, with the
         * feature's language's keyword. Arguments: {@code keyword}. */
        CHANGE_TO_SCENARIO,
        /** Adds the cells a table row lacks, empty and as wide as their columns' first cell. Arguments: {@code count}.
         */
        ADD_ROW_CELLS,
        /** Removes the cells of a table row past its table's width. Arguments: {@code count}, and {@code values}, the
         * cells' values quoted and joined with {@code ", "}, empty when every one is blank. */
        REMOVE_ROW_CELLS;

        /**
         * Returns an English title for this fix kind and arguments.
         *
         * @param arguments the fix arguments describing what changes
         * @return an English title for this fix kind and arguments
         */
        public String title(Map<String, String> arguments) {
            Map<String, String> a = Objects.requireNonNull(arguments, "arguments");
            return switch (this) {
                case ADD_EXTENDED_HEADER -> "Add '# extended: true' header";
                case SEPARATE_TAGS -> "Insert space between tags";
                case REMOVE_TAG -> "Remove @" + a.get("tag");
                case RENAME_TAG -> "Rename @" + a.get("from") + " to @" + a.get("to");
                case ADD_MISSING_ATTRIBUTE ->
                        "Add attribute '" + a.get("attribute") + "' to @" + a.get("tag");
                case RENAME_ATTRIBUTE ->
                        "Rename attribute '" + a.get("from") + "' to '" + a.get("to") + "'";
                case REMOVE_ATTRIBUTE -> "Remove attribute '" + a.get("attribute") + "'";
                case ADD_OUTLINE_COLUMN -> "Add column '" + a.get("column") + "' to Examples";
                case ADD_REQUIRED_TAG -> "Add @" + a.get("tag");
                case REPLACE_STEP_VALUE ->
                        "Replace '" + a.get("value") + "' with a sample " + a.get("parameterType") + ": " + a.get("sample");
                case REPLACE_ATTRIBUTE_VALUE ->
                        "Replace " + a.get("attribute") + " '" + a.get("from") + "' with " + a.get("to");
                case ADD_EXAMPLES -> "Add Examples with " + a.get("columns");
                case CHANGE_TO_SCENARIO -> "Change to '" + a.get("keyword") + "'";
                case ADD_ROW_CELLS -> "Add " + cells(a.get("count"), "empty cell");
                case REMOVE_ROW_CELLS -> a.getOrDefault("values", "").isEmpty()
                        ? "Remove " + cells(a.get("count"), "empty cell")
                        : "Remove " + ("1".equals(a.get("count")) ? "cell " : "cells ") + a.get("values");
            };
        }
    }

    /**
     * One quick fix for a {@link Diagnostic}, as non-overlapping {@link TextEdit}s over the parsed text.
     *
     * @param kind       what kind of fix this is
     * @param arguments  named details of the fix ({@code tag}, {@code from}, {@code to}, {@code attribute},
     *                   {@code column}), in deterministic order
     * @param diagnostic the problem this fix resolves
     * @param edits      non-empty surgical edits against the parsed tree's text
     * @param preferred  whether this fix is an unambiguous auto-fix candidate
     */
    public record Fix(Kind kind, Map<String, String> arguments, Diagnostic diagnostic, List<TextEdit> edits,
                      boolean preferred) {

        /**
         * @throws NullPointerException     if any component is {@code null}
         * @throws IllegalArgumentException if {@code edits} is empty
         */
        public Fix {
            Objects.requireNonNull(kind, "kind");
            Objects.requireNonNull(arguments, "arguments");
            Objects.requireNonNull(diagnostic, "diagnostic");
            Objects.requireNonNull(edits, "edits");
            if (arguments.isEmpty()) {
                arguments = Map.of();
            } else {
                Map<String, String> copy = new LinkedHashMap<>(arguments.size());
                arguments.forEach((key, value) -> copy.put(
                        Objects.requireNonNull(key, "argument key"),
                        Objects.requireNonNull(value, "argument value")));
                arguments = Collections.unmodifiableMap(copy);
            }
            edits = List.copyOf(edits);
            if (edits.isEmpty()) {
                throw new IllegalArgumentException("A fix requires at least one edit");
            }
        }

        /**
         * Returns an English title describing this fix.
         *
         * @return an English title describing this fix
         */
        public String title() {
            return kind.title(arguments);
        }
    }

    private QuickFixes() {}

    /**
     * Computes every quick fix available across {@code tree}'s diagnostics, in diagnostic order.
     *
     * @param language configured language rules and tag schemas
     * @param tree     a syntax tree parsed by {@code language}
     * @return quick fixes across the tree
     */
    public static List<Fix> of(GherkinLanguage language, SyntaxTree tree) {
        Objects.requireNonNull(language, "language");
        Objects.requireNonNull(tree, "tree");
        List<Diagnostic> diagnostics = language.diagnostics(tree);
        if (diagnostics.isEmpty()) {
            return List.of();
        }
        List<Fix> fixes = new ArrayList<>();
        for (Diagnostic diagnostic : diagnostics) {
            fixes.addAll(forDiagnostic(language, tree, diagnostic));
        }
        return fixes.isEmpty() ? List.of() : List.copyOf(fixes);
    }

    /**
     * Computes the quick fixes for a single {@link Diagnostic} of {@code tree}.
     *
     * @param language   configured language rules and tag schemas
     * @param tree       a syntax tree parsed by {@code language}
     * @param diagnostic the target diagnostic
     * @return quick fixes for {@code diagnostic}, empty if none applies
     */
    public static List<Fix> forDiagnostic(GherkinLanguage language, SyntaxTree tree, Diagnostic diagnostic) {
        Objects.requireNonNull(language, "language");
        Objects.requireNonNull(tree, "tree");
        Objects.requireNonNull(diagnostic, "diagnostic");
        int textLength = tree.text().length();
        if (diagnostic.offset() < 0 || diagnostic.end() > textLength) {
            return List.of();
        }
        return switch (diagnostic.problem()) {
            case EXTENDED_SYNTAX_WITHOUT_HEADER -> addExtendedHeader(tree, diagnostic);
            case TAGS_NOT_SEPARATED -> separateTags(tree, diagnostic);
            case META_TAG_REPEATED, META_TAG_NOT_ALLOWED_HERE -> removeTag(tree, diagnostic);
            case META_TAG_ATTRIBUTE_MISSING -> AttributeFixes.addMissingAttribute(language, tree, diagnostic);
            case META_TAG_UNKNOWN_ATTRIBUTE -> AttributeFixes.fixUnknownAttribute(language, tree, diagnostic);
            case META_TAG_UNKNOWN -> fixUnknownTag(language, tree, diagnostic);
            case OUTLINE_UNKNOWN_PARAMETER -> addOutlineColumn(tree, diagnostic);
            case META_TAG_MISSING -> addRequiredTag(language, tree, diagnostic);
            case STEP_ARGUMENT_INVALID -> replaceStepValue(tree, diagnostic);
            case META_TAG_ATTRIBUTE_INVALID -> replaceAttributeValue(tree, diagnostic);
            case OUTLINE_WITHOUT_EXAMPLES -> completeOutline(tree, diagnostic);
            case ROW_WIDTH -> fitRow(tree, diagnostic);
            default -> List.of();
        };
    }
}
