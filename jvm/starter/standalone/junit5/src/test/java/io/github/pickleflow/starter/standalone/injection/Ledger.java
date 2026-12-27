package io.github.pickleflow.starter.standalone.injection;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

/** A singleton of the module: what every step class of a scenario shares. */
public final class Ledger {
    final List<String> entries = new CopyOnWriteArrayList<>();
}
