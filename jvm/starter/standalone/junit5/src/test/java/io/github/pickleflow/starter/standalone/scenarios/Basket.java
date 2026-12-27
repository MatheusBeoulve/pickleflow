package io.github.pickleflow.starter.standalone.scenarios;

import java.util.ArrayList;
import java.util.List;

/** What a scenario's glue shares: Guice would make one for each lookup, the scenario makes one. */
public final class Basket {
    final List<String> ordered = new ArrayList<>();
}
