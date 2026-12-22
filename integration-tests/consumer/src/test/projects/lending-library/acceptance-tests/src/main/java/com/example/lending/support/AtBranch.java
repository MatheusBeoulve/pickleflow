package com.example.lending.support;

import io.pickleflow.platform.api.ConfigurationScope;
import io.pickleflow.platform.api.Configurer;

/** What {@link Branch} does: the scenarios under it get the {@link LibraryBranch}. */
public final class AtBranch implements Configurer {

    private final LibraryBranch branch;

    public AtBranch(Branch tag) {
        this.branch = new LibraryBranch(tag.value());
    }

    @Override
    public void configure(ConfigurationScope scope) {
        scope.lifetime().addInstance(LibraryBranch.class, branch);
    }
}
