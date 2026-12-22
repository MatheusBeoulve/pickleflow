package io.pickleflow.it.polyglot.java;

import io.pickleflow.gherkin.model.tag.Meta;
import io.pickleflow.gherkin.model.tag.MetaTarget;
import io.pickleflow.platform.api.Lock;
import io.pickleflow.indexer.api.ConfiguredBy;
import io.pickleflow.indexer.api.Group;
import io.pickleflow.indexer.api.PolicyBy;
import io.pickleflow.indexer.api.SharedResource;

import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;

@Meta(targets = {MetaTarget.FEATURE, MetaTarget.SCENARIO})
@PolicyBy(JavaRetryPolicy.class)
@ConfiguredBy(JavaRetryConfigurer.class)
@Group(value = "polyglot-pool", strategy = Group.Strategy.POOL, concurrency = 2)
@SharedResource(value = "polyglot-ledger", access = Lock.Access.READ)
@Retention(RetentionPolicy.RUNTIME)
public @interface JavaRetry {
    int max() default 2;
    Mode mode() default Mode.SAFE;

    enum Mode { FAST, SAFE }
}
