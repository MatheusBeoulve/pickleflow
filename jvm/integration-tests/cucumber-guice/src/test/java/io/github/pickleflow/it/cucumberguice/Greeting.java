package io.github.pickleflow.it.cucumberguice;

/** Bound only by {@link YourInjectorSource}'s module: glue gets it from that injector or not at all. */
public interface Greeting {
    String text();
}
