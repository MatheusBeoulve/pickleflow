package shop;

import io.github.pickleflow.glue.annotation.api.DocStringType;
import io.github.pickleflow.glue.annotation.api.ParameterType;

public class ShopTypes {

    @ParameterType(value = "{money}", regexps = "\\d+ EUR")
    public Money money(String raw) {
        return new Money(raw);
    }

    @DocStringType("receipt")
    public Receipt receipt(String raw) {
        return new Receipt(raw);
    }
}
