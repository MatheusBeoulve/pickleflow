package io.github.pickleflow.starter.cdi.scenarios;

/** What orders check. */
public interface Stock {
    int available(String item);

    void stock(String item);
}
