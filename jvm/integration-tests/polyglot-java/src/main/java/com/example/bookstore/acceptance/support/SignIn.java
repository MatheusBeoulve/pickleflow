package com.example.bookstore.acceptance.support;

import io.pickleflow.platform.api.ConfigurationScope;
import io.pickleflow.platform.api.Configurer;

/** What {@link SignedIn} does. */
public final class SignIn implements Configurer {

    private final Reader reader;

    public SignIn(SignedIn tag) {
        this.reader = new Reader(tag.name(), tag.membership());
    }

    @Override
    @SuppressWarnings("resource") // the scope owns its lifetime and closes it
    public void configure(ConfigurationScope scope) {
        scope.lifetime().addInstance(Reader.class, reader);
    }
}
