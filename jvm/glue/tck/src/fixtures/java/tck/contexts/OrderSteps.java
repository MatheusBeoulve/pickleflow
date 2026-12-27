package tck.contexts;

import io.github.pickleflow.glue.annotation.api.Given;
import io.github.pickleflow.glue.annotation.api.Where;

/**
 * Describes the context of the scenarios tagged @orders, which its steps bind in. Its framework makes it, as a
 * {@link Service}, so a lookup method on it is fine.
 */
@ShopScenarios
@Where("@orders")
@Setting
@ShopTest
@Service
public class OrderSteps {

    @Mock
    Object stock;

    @Lookup
    Object stockroom() {
        return new Object();
    }

    @Given("an order")
    public void order() {}
}
