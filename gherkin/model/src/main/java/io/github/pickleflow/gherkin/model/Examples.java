package io.github.pickleflow.gherkin.model;

import org.jspecify.annotations.Nullable;

import java.net.URI;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Immutable representation of an Examples table in a Gherkin Scenario Outline.
 *
 * @param name        examples block title (defaults to empty string)
 * @param description the description lines under its header as Gherkin keeps them: as written, indentation
 *                    included, from its first text line to its last (defaults to empty string)
 * @param tags        unmodifiable list of tags applied to this examples block
 * @param headers     unmodifiable list of column header names
 * @param rows        deeply unmodifiable list of parameter data rows
 * @param rowLocations where each row was read from (its first {@code |}), one per row; {@link Location#UNKNOWN} for a
 *                     row built in code
 * @param sourceUri    the file they were read from, or {@code null}
 * @param line        1-based line number in the source document (defaults to {@code 1})
 * @param column       1-based column of its keyword, or {@code 0} if unknown
 * @param rawKeyword  its keyword as written, such as {@code Exemplos}, or {@code null} when not known
 * @since 0.1.0
 */
public record Examples(
        String name,
        String description,
        List<Tag> tags,
        List<String> headers,
        List<List<String>> rows,
        List<Location> rowLocations,
        @Nullable URI sourceUri,
        int line,
        int column,
        @Nullable String rawKeyword
) implements Located {

    /**
     * Fills what is missing: a {@code null} name, description, tag, header or row list becomes empty, and no row
     * locations make every row's unknown; a line below 1 becomes 1 and a negative column 0.
     *
     * @throws IllegalArgumentException if row locations are given but not one per row
     */
    @SuppressWarnings("ConstantValue") // defensive: callers outside NullAway (Wasm/JS data, reflection, JSON) may pass null
    public Examples {
        name = name != null ? name : "";
        description = description != null ? description : "";
        tags = tags != null ? List.copyOf(tags) : List.of();
        headers = headers != null ? List.copyOf(headers) : List.of();
        if (rows == null || rows.isEmpty()) {
            rows = List.of();
        } else {
            List<List<String>> copy = new ArrayList<>(rows.size());
            for (List<String> row : rows) {
                copy.add(row == null || row.isEmpty()
                        ? List.of()
                        : Collections.unmodifiableList(new ArrayList<>(row)));
            }
            rows = Collections.unmodifiableList(copy);
        }
        if (rowLocations == null || rowLocations.isEmpty()) {
            rowLocations = Collections.nCopies(rows.size(), Location.UNKNOWN);
        } else if (rowLocations.size() != rows.size()) {
            throw new IllegalArgumentException("Examples have " + rows.size() + " rows but " + rowLocations.size()
                    + " row locations");
        } else {
            rowLocations = rowLocations.stream().map(at -> at != null ? at : Location.UNKNOWN).toList();
        }
        line = line > 0 ? line : 1;
        column = Math.max(column, 0);
    }

    /**
     * Constructs an Examples table with line number defaulted to {@code 1}.
     *
     * @param name        examples block name
     * @param description description text
     * @param tags        tags applied to this examples block
     * @param headers     column header names
     * @param rows        parameter data rows
     */
    public Examples(String name, String description, List<Tag> tags, List<String> headers, List<List<String>> rows) {
        this(name, description, tags, headers, rows, List.of(), null, 1, 0);
    }

    /**
     * @param index the 0-based index of a row
     * @return where the row was read from: its first {@code |}, or {@link Location#UNKNOWN}
     */
    public Location rowLocation(int index) {
        return rowLocations.get(index);
    }

    /**
     * Returns the number of data rows in this examples table.
     *
     * @return row count
     */
    public int rowCount() {
        return rows.size();
    }

    /**
     * Converts each row into an unmodifiable map keyed by {@link #headers()}.
     *
     * @return unmodifiable list of parameter maps
     */
    @SuppressWarnings("DataFlowIssue") // preserves Map<String, String> API and null for missing cells
    public List<Map<String, String>> asMaps() {
        if (rows.isEmpty()) {
            return List.of();
        }
        List<Map<String, String>> result = new ArrayList<>(rows.size());
        for (List<String> row : rows) {
            Map<String, String> map = new LinkedHashMap<>();
            for (int j = 0; j < headers.size(); j++) {
                map.put(headers.get(j), j < row.size() ? row.get(j) : null);
            }
            result.add(Collections.unmodifiableMap(map));
        }
        return Collections.unmodifiableList(result);
    }

    /**
     * A examples whose keyword as written is not known.
     *
     * @param name see the component
     * @param description see the component
     * @param tags see the component
     * @param headers see the component
     * @param rows see the component
     * @param rowLocations see the component
     * @param sourceUri see the component
     * @param line see the component
     * @param column see the component
     */
    public Examples(
            String name,
            String description,
            List<Tag> tags,
            List<String> headers,
            List<List<String>> rows,
            List<Location> rowLocations,
            @Nullable URI sourceUri,
            int line,
            int column) {
        this(name, description, tags, headers, rows, rowLocations, sourceUri, line, column, null);
    }

    /**
     * Returns a new {@link Builder} for constructing {@link Examples} instances.
     *
     * @return a new builder
     */
    public static Builder builder() {
        return new Builder();
    }

    /**
     * Returns a new {@link Builder} pre-populated with this examples block's values.
     *
     * @return a pre-populated builder
     */
    public Builder toBuilder() {
        return new Builder()
                .name(name)
                .description(description)
                .tags(tags)
                .headers(headers)
                .rows(rows)
                .rowLocations(rowLocations)
                .sourceUri(sourceUri)
                .line(line)
                .column(column)
                .rawKeyword(rawKeyword);
    }

    /**
     * Fluent builder for constructing {@link Examples} instances.
     */
    public static final class Builder {

        private String name = "";
        private String description = "";
        private final List<Tag> tags = new ArrayList<>();
        private final List<String> headers = new ArrayList<>();
        private final List<List<String>> rows = new ArrayList<>();
        private final List<Location> rowLocations = new ArrayList<>();
        private @Nullable URI sourceUri;
        private int line = 1;
        private int column;
        private @Nullable String rawKeyword;

        private Builder() {}

        /**
         * @param name the Examples' name, empty for none
         * @return this builder
         */
        public Builder name(String name) {
            this.name = name;
            return this;
        }

        /**
         * @param description the description lines under the header
         * @return this builder
         */
        public Builder description(String description) {
            this.description = description;
            return this;
        }

        /**
         * @param tags the tags, replacing any given before; {@code null} ones are left out
         * @return this builder
         */
        public Builder tags(@Nullable List<? extends @Nullable Tag> tags) {
            this.tags.clear();
            if (tags != null) {
                for (Tag tag : tags) {
                    if (tag != null) {
                        this.tags.add(tag);
                    }
                }
            }
            return this;
        }

        /**
         * @param tag a tag to add after the others; {@code null} adds nothing
         * @return this builder
         */
        public Builder addTag(@Nullable Tag tag) {
            if (tag != null) {
                this.tags.add(tag);
            }
            return this;
        }

        /**
         * @param headers the column names, replacing any given before
         * @return this builder
         */
        public Builder headers(@Nullable List<String> headers) {
            this.headers.clear();
            if (headers != null) {
                this.headers.addAll(headers);
            }
            return this;
        }

        /**
         * @param headers the column names, replacing any given before
         * @return this builder
         */
        public Builder headers(String @Nullable... headers) {
            this.headers.clear();
            if (headers != null) {
                this.headers.addAll(Arrays.asList(headers));
            }
            return this;
        }

        /**
         * Replaces the rows; their locations become unknown until {@linkplain #rowLocations(List) given}.
         *
         * @param rows the rows
         * @return this builder
         */
        public Builder rows(@Nullable List<? extends @Nullable List<String>> rows) {
            this.rows.clear();
            this.rowLocations.clear();
            if (rows != null) {
                for (List<String> row : rows) {
                    if (row != null) {
                        addRow(row);
                    }
                }
            }
            return this;
        }

        /**
         * @param row a row to add after the others, read from no known place; {@code null} adds nothing
         * @return this builder
         */
        public Builder addRow(@Nullable List<String> row) {
            return addRow(row, Location.UNKNOWN);
        }

        /**
         * @param row      the row's cells
         * @param location where the row was read from
         * @return this builder
         */
        public Builder addRow(@Nullable List<String> row, @Nullable Location location) {
            if (row != null) {
                this.rows.add(new ArrayList<>(row));
                this.rowLocations.add(location != null ? location : Location.UNKNOWN);
            }
            return this;
        }

        /**
         * @param cells the cells of a row to add after the others, read from no known place
         * @return this builder
         */
        public Builder addRow(String @Nullable... cells) {
            if (cells != null) {
                addRow(Arrays.asList(cells));
            }
            return this;
        }

        /**
         * @param locations where each row was read from, one per row in order
         * @return this builder
         * @throws IllegalArgumentException if there is not one location per row
         */
        public Builder rowLocations(List<Location> locations) {
            @SuppressWarnings("ConstantValue") // defensive: throws IAE if unannotated callers pass null
            boolean invalid = locations == null || locations.size() != rows.size();
            if (invalid) {
                throw new IllegalArgumentException("Give one location per row: " + rows.size());
            }
            this.rowLocations.clear();
            this.rowLocations.addAll(locations);
            return this;
        }

        /**
         * @param sourceUri the file the examples were read from, or {@code null}
         * @return this builder
         */
        public Builder sourceUri(@Nullable URI sourceUri) {
            this.sourceUri = sourceUri;
            return this;
        }

        /**
         * @param line the 1-based line of the header
         * @return this builder
         */
        public Builder line(int line) {
            this.line = line;
            return this;
        }

        /**
         * @param column the 1-based column of the keyword, or {@code 0} if unknown
         * @return this builder
         */
        public Builder column(int column) {
            this.column = column;
            return this;
        }

        /**
         * @param rawKeyword the keyword as written, such as {@code Exemplos}, or {@code null}
         * @return this builder
         */
        public Builder rawKeyword(@Nullable String rawKeyword) {
            this.rawKeyword = rawKeyword;
            return this;
        }

        /** @return the Examples */
        public Examples build() {
            return new Examples(name, description, tags, headers, rows, rowLocations, sourceUri, line, column, rawKeyword);
        }
    }
}
