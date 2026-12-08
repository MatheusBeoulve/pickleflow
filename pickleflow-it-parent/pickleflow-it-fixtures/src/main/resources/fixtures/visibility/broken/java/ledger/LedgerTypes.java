package ledger;

import io.pickleflow.gherkin.model.DataTable;
import io.pickleflow.glue.annotation.api.DataTableType;
import io.pickleflow.glue.annotation.api.ParameterType;

public class LedgerTypes {

    @ParameterType(value = "{amount}", regexps = "\\d+")
    public Integer amount(String raw) {
        return Integer.valueOf(raw);
    }

    /** Overlaps {@code books.BookTypes#code}: project glue reaches this package too. */
    @ParameterType(value = "{code}", regexps = "[A-Z]{3}")
    public String code(String raw) {
        return raw;
    }

    @DataTableType
    public Entry entry(DataTable table) {
        return new Entry(table.cell(0, 0));
    }
}
