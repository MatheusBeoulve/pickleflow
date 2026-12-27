package io.github.pickleflow.starter.cdi.scenarios;

import io.github.pickleflow.config.api.Configuration;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;

/** The application's order service. */
@ApplicationScoped
public class Orders {
    private final Stock stock;
    private final Configuration configuration;

    @Inject
    public Orders(Stock stock, Configuration configuration) {
        this.stock = stock;
        this.configuration = configuration;
    }

    /** For CDI's client proxy. */
    protected Orders() {
        this.stock = null;
        this.configuration = null;
    }

    String place(String item) {
        String accepted = configuration.get("shop.accepted", String.class).orElse("accepted");
        return stock.available(item) > 0 ? accepted : "rejected";
    }
}
