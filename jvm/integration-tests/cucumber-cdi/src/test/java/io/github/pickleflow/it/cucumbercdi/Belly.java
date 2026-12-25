package io.github.pickleflow.it.cucumbercdi;

import jakarta.annotation.PostConstruct;
import jakarta.enterprise.context.ApplicationScoped;

import java.util.concurrent.atomic.AtomicInteger;

@ApplicationScoped
public class Belly {
    static final AtomicInteger MADE = new AtomicInteger();

    private int cukes;
    private int number;

    @PostConstruct
    void made() {
        number = MADE.incrementAndGet();
    }

    public int getCukes() {
        return cukes;
    }

    public void setCukes(int cukes) {
        this.cukes = cukes;
    }

    public int number() {
        return number;
    }
}
