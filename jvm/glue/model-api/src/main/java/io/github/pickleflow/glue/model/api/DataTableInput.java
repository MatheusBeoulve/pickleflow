package io.github.pickleflow.glue.model.api;

import java.util.Objects;

/**
 * What a table converter method takes.
 *
 * @since 0.1.0
 */
public sealed interface DataTableInput {

    /** PickleFlow's {@code DataTable}. */
    record PickleFlowTable() implements DataTableInput {}

    /**
     * What an adapter makes of PickleFlow's {@code DataTable}.
     *
     * @param adapter the adapter
     */
    record AdaptedTable(TypeAdapter adapter) implements DataTableInput {

        /**
         * @throws NullPointerException if {@code adapter} is {@code null}
         */
        public AdaptedTable {
            Objects.requireNonNull(adapter, "adapter");
        }
    }

    /** Each row as a {@code Map<String, String>} of the header's names, the method called once a row. */
    record EntryMap() implements DataTableInput {}

    /** Each row as a {@code List<String>}, the method called once a row. */
    record RowList() implements DataTableInput {}

    /** Each cell as a {@code String}, the method called once a cell. */
    record CellList() implements DataTableInput {}
}
