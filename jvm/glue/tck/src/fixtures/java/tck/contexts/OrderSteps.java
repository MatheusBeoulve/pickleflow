package tck.contexts;

import io.github.pickleflow.glue.annotation.api.Given;
import io.github.pickleflow.glue.annotation.api.Where;

/** Describes the context of the scenarios tagged @orders, which its steps bind in. */
@ShopScenarios
@Where("@orders")
@Setting
@ShopTest
public class OrderSteps {

    @Mock
    Object stock;

    @Given("an order")
    public void order() {}
}
