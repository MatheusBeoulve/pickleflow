package io.github.pickleflow.starter.cdi.scenarios;

import jakarta.enterprise.context.ApplicationScoped;

/** The application's stock, which the scenarios' alternative replaces: it has plenty of everything. */
@ApplicationScoped
public class WarehouseStock implements Stock {
    @Override
    public int available(String item) {
        return 5;
    }

    @Override
    public void stock(String item) {
        throw new UnsupportedOperationException("the warehouse is stocked elsewhere");
    }
}
