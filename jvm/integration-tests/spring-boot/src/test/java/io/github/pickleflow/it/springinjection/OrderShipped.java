package io.github.pickleflow.it.springinjection;

/** Published by a listener when an order it ships is placed. */
public record OrderShipped(String item) {
}
