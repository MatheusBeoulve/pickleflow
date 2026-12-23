package io.github.pickleflow.indexer;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** Records calls made by compiled test glue executed via {@link IndexerTestHarness}. */
public final class IndexerCalls {

    private static final List<String> CALLS = Collections.synchronizedList(new ArrayList<>());

    private IndexerCalls() {}

    public static void add(String entry) {
        CALLS.add(entry);
    }

    public static List<String> take() {
        synchronized (CALLS) {
            List<String> copy = List.copyOf(CALLS);
            CALLS.clear();
            return copy;
        }
    }
}
