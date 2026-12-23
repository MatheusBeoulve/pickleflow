package tck.reach.money;

import io.github.pickleflow.glue.annotation.api.DocStringType;
import io.github.pickleflow.glue.annotation.api.Given;
import io.github.pickleflow.glue.annotation.api.ParameterType;

/** Package glue: its converters serve only this package's steps. */
public class MoneyTypes {

    /** An amount of money. */
    public record Money(long cents) {}

    @ParameterType(value = "{money}", regexps = "\\d+c")
    public Money money(String raw) {
        return new Money(Long.parseLong(raw.substring(0, raw.length() - 1)));
    }

    @DocStringType("receipt")
    public Money receipt(String body) {
        return new Money(0);
    }

    @Given("a wallet with {money}")
    public void wallet(Money money) {}
}
