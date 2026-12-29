package io.github.pickleflow.platform.runtime.internal;

import io.github.pickleflow.injection.api.Lifetime;
import io.github.pickleflow.platform.api.Content;
import io.github.pickleflow.platform.api.Node;
import io.github.pickleflow.platform.api.Publisher;
import io.github.pickleflow.platform.api.Value;
import org.jspecify.annotations.Nullable;

import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;

import static io.github.pickleflow.platform.runtime.internal.EngineRun.ACTING;

/**
 * The publisher the engine adds to a lifetime: of the step or around running in the lifetime on the calling
 * thread, else of the node that opened it, while their attempt is open.
 */
final class LifetimePublisher implements Publisher {
    private final EngineRun run;
    private final Node node;
    private final AtomicBoolean open;
    private final Lifetime lifetime;

    LifetimePublisher(EngineRun run, Node node, AtomicBoolean open, Lifetime lifetime) {
        this.run = run;
        this.node = node;
        this.open = open;
        this.lifetime = lifetime;
    }

    @Override
    public void publish(String type, Map<String, Value> data, @Nullable Content content) {
        EngineRun.Acting acting = ACTING.get();
        if (acting != null && acting.isIn(lifetime)) {
            run.publishOf(acting.node(), acting.open(), acting.around(), type, data, content);
        } else {
            run.publishOf(node, open, -1, type, data, content);
        }
    }
}
