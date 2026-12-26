package io.github.pickleflow.starter.micronauttest.scenarios;

import jakarta.inject.Singleton;

/** The application's order service. */
@Singleton
public class Orders {
    private final Stock stock;

    public Orders(Stock stock) {
        this.stock = stock;
    }

    String place(String item) {
        return stock.available(item) > 0 ? "accepted" : "rejected";
    }
}
