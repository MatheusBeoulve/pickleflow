package io.pickleflow.starter.test;

import io.pickleflow.gherkin.model.DataTable;
import io.pickleflow.gherkin.model.DocString;
import io.pickleflow.platform.api.Context;
import io.pickleflow.processor.api.DataTableType;
import io.pickleflow.processor.api.DocStringType;
import io.pickleflow.processor.api.Glue;
import io.pickleflow.processor.api.ParameterType;

import java.util.Map;

@Glue
public class CheckoutConverters {

    @ParameterType(value = "cents", regexps = {"\\d+"})
    static int parseCents(String raw, Context ctx) {
        int multiplier = ctx.configuration().get("cents.multiplier", Integer.class).orElse(1);
        return Integer.parseInt(raw) * multiplier;
    }

    @DataTableType
    static Map<String, String> toMap(DataTable table) {
        return table.asMap();
    }

    @DocStringType("json")
    static String toJson(DocString doc) {
        return doc.content().trim();
    }
}
