package io.pickleflow.processor;

import java.util.ArrayList;
import java.util.List;

/** What the glue of compiled test sources did, in order; the glue reaches it through the test's class loader. */
public final class Calls {

    private static final List<String> CALLS = new ArrayList<>();

    private Calls() {}

    public static synchronized void add(String call) {
        CALLS.add(call);
    }

    static synchronized List<String> take() {
        List<String> calls = List.copyOf(CALLS);
        CALLS.clear();
        return calls;
    }
}
