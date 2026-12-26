package io.github.pickleflow.starter.micronauttest.scenarios;

import jakarta.inject.Singleton;

/** The application's stock, which the scenarios' mock replaces: it has plenty of everything. */
@Singleton
public class WarehouseStock implements Stock {
    @Override
    public int available(String item) {
        return 5;
    }
}
