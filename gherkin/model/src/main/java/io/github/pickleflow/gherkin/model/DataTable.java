package io.github.pickleflow.gherkin.model;

import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Immutable representation of a data table argument attached to a Gherkin step.
 *
 * <p>Data tables are pipe-delimited grids in feature files. By convention, the first
 * row represents column headers and subsequent rows represent data rows.</p>
 *
 * @param rows deeply unmodifiable list of table rows
 * @since 0.1.0
 */
public record DataTable(List<List<String>> rows) {

    /** Copies the rows, reading {@code null} rows, or no rows, as empty. */
    @SuppressWarnings("ConstantValue") // defensive: callers outside NullAway (Wasm/JS data, reflection, JSON) may pass null
    public DataTable {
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
    }

    /**
     * Returns an empty {@link DataTable}.
     *
     * @return empty data table
     */
    public static DataTable empty() {
        return new DataTable(List.of());
    }

    /**
     * Creates a {@link DataTable} containing a defensive immutable copy of the given rows.
     *
     * @param rows table rows
     * @return new {@link DataTable}
     */
    public static DataTable of(List<List<String>> rows) {
        return new DataTable(rows);
    }

    /**
     * Returns {@code true} if the table contains no rows.
     *
     * @return {@code true} when empty
     */
    public boolean isEmpty() {
        return rows.isEmpty();
    }

    /**
     * Returns the header row (first row) of the table.
     *
     * @return unmodifiable header values, or an empty list if the table has no rows
     */
    public List<String> headers() {
        return rows.isEmpty() ? List.of() : rows.get(0);
    }

    /**
     * Returns all data rows (every row except the first header row).
     *
     * @return unmodifiable data rows, or an empty list if the table has zero or one rows
     */
    public List<List<String>> dataRows() {
        return rows.size() <= 1 ? List.of() : rows.subList(1, rows.size());
    }

    /**
     * Returns the total number of rows, including the header row.
     *
     * @return row count
     */
    public int rowCount() {
        return rows.size();
    }

    /**
     * Returns the number of columns in the first row, or {@code 0} if empty.
     *
     * @return column count
     */
    public int columnCount() {
        return rows.isEmpty() ? 0 : rows.get(0).size();
    }

    /**
     * Returns the value of a specific cell.
     *
     * @param row zero-based row index
     * @param col zero-based column index
     * @return cell value
     * @throws IndexOutOfBoundsException if the indices are out of range
     */
    public String cell(int row, int col) {
        Objects.checkIndex(row, rows.size());
        List<String> r = rows.get(row);
        Objects.checkIndex(col, r.size());
        return r.get(col);
    }

    /**
     * Converts data rows into an unmodifiable list of maps keyed by header column names.
     *
     * @return unmodifiable list of row maps, or empty list if fewer than two rows exist
     */
    @SuppressWarnings("DataFlowIssue") // preserves Map<String, String> API (CucumberAdapters) and null for missing cells
    public List<Map<String, String>> asMaps() {
        if (rows.size() <= 1) {
            return List.of();
        }
        List<String> headerRow = rows.get(0);
        List<Map<String, String>> result = new ArrayList<>(rows.size() - 1);
        for (int i = 1; i < rows.size(); i++) {
            List<String> row = rows.get(i);
            Map<String, String> map = new LinkedHashMap<>();
            for (int j = 0; j < headerRow.size(); j++) {
                map.put(headerRow.get(j), j < row.size() ? row.get(j) : null);
            }
            result.add(Collections.unmodifiableMap(map));
        }
        return Collections.unmodifiableList(result);
    }

    /**
     * Converts a single-column table (or the first column of each row) into a flat list of strings.
     *
     * @return unmodifiable list of values
     */
    public List<String> asList() {
        if (rows.isEmpty()) {
            return List.of();
        }
        List<String> result = new ArrayList<>(rows.size());
        for (List<String> row : rows) {
            if (!row.isEmpty()) {
                result.add(row.get(0));
            }
        }
        return Collections.unmodifiableList(result);
    }

    /**
     * Converts a two-column key-value table into an unmodifiable map preserving row order.
     *
     * @return unmodifiable key-value map
     */
    @SuppressWarnings("DataFlowIssue") // preserves Map<String, String> API and null for missing cells
    public Map<String, String> asMap() {
        if (rows.isEmpty()) {
            return Map.of();
        }
        Map<String, String> map = new LinkedHashMap<>();
        for (List<String> row : rows) {
            if (!row.isEmpty()) {
                String key = row.get(0);
                String value = row.size() > 1 ? row.get(1) : null;
                map.put(key, value);
            }
        }
        return Collections.unmodifiableMap(map);
    }

    /**
     * Returns the entire table (all rows including headers) as an unmodifiable 2D list of strings.
     *
     * @return unmodifiable 2D list of cells
     */
    public List<List<String>> asLists() {
        return rows;
    }

    /**
     * Returns a new transposed {@link DataTable} with rows and columns swapped.
     *
     * @return transposed {@link DataTable}
     */
    public DataTable transpose() {
        if (rows.isEmpty()) {
            return empty();
        }
        int colCount = columnCount();
        List<List<String>> transposed = new ArrayList<>(colCount);
        for (int c = 0; c < colCount; c++) {
            List<String> newRow = new ArrayList<>(rows.size());
            for (List<String> row : rows) {
                newRow.add(c < row.size() ? row.get(c) : "");
            }
            transposed.add(newRow);
        }
        return new DataTable(transposed);
    }

    /**
     * Returns a new {@link Builder} for constructing {@link DataTable} instances.
     *
     * @return a new builder
     */
    public static Builder builder() {
        return new Builder();
    }

    /**
     * Returns a new {@link Builder} pre-populated with this table's rows.
     *
     * @return a pre-populated builder
     */
    public Builder toBuilder() {
        return new Builder().rows(rows);
    }

    /**
     * Fluent builder for constructing {@link DataTable} instances.
     */
    public static final class Builder {

        private final List<List<String>> rows = new ArrayList<>();

        private Builder() {}

        /**
         * @param rows the rows, replacing any given before; {@code null} ones are left out
         * @return this builder
         */
        public Builder rows(@Nullable List<? extends @Nullable List<String>> rows) {
            this.rows.clear();
            if (rows != null) {
                for (List<String> row : rows) {
                    if (row != null) {
                        this.rows.add(new ArrayList<>(row));
                    }
                }
            }
            return this;
        }

        /**
         * @param row a row to add after the others; {@code null} adds nothing
         * @return this builder
         */
        public Builder addRow(@Nullable List<String> row) {
            if (row != null) {
                this.rows.add(new ArrayList<>(row));
            }
            return this;
        }

        /**
         * @param cells the cells of a row to add after the others
         * @return this builder
         */
        public Builder addRow(String @Nullable... cells) {
            if (cells != null) {
                this.rows.add(new ArrayList<>(Arrays.asList(cells)));
            }
            return this;
        }

        /** @return the table */
        public DataTable build() {
            return new DataTable(rows);
        }
    }
}
