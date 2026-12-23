package com.acme.shop.glue;

import io.github.pickleflow.gherkin.model.DataTable;
import io.github.pickleflow.gherkin.model.DocString;
import io.github.pickleflow.glue.annotation.api.DataTableType;
import io.github.pickleflow.glue.annotation.api.DefaultConverter;
import io.github.pickleflow.glue.annotation.api.DocStringType;
import io.github.pickleflow.glue.annotation.api.ParameterType;

import java.lang.reflect.Type;
import java.time.Duration;
import java.util.List;
import java.util.Map;

/**
 * Shared parameter, table, DocString, and default converters for the store domain.
 */
public class ShopConverters {

    public record Sku(String code) {}

    public record LineItem(String sku, int quantity) {}

    public record JsonPayload(String body) {}

    public record CustomerProfile(String name, String tier) {}

    public record Envelope(String kind, String content) {}

    @ParameterType(value = "{sku}", regexps = "SKU-\\d+", description = "Store catalog SKU")
    public Sku sku(String raw) {
        return new Sku(raw);
    }

    @DataTableType
    public List<LineItem> lineItems(DataTable table) {
        return table.asMaps().stream()
                .map(row -> new LineItem(row.get("sku"), Integer.parseInt(row.get("qty"))))
                .toList();
    }

    @DataTableType
    public CustomerProfile customerProfile(DataTable table) {
        return new CustomerProfile(table.cell(1, 0), table.cell(1, 1));
    }

    @DataTableType
    public Envelope tableEnvelope(DataTable table) {
        return new Envelope("table", table.cell(0, 0));
    }

    @DocStringType("json")
    public JsonPayload jsonPayload(String body) {
        return new JsonPayload(body.strip());
    }

    @DocStringType("xml")
    public Envelope xmlEnvelope(String body) {
        return new Envelope("xml", body.strip());
    }

    @DefaultConverter
    public Object convert(Object from, Type target) {
        if (target == Duration.class) {
            return Duration.ofSeconds(Long.parseLong(from.toString()));
        }
        if (from instanceof DataTable table) {
            return table.asMap();
        }
        if (from instanceof DocString docString) {
            return Map.of(docString.contentType(), docString.content());
        }
        return from.toString();
    }
}
