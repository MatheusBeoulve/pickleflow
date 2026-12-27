package io.github.pickleflow.starter.standalone.injection;

import com.google.inject.AbstractModule;
import com.google.inject.Singleton;
import com.google.inject.matcher.Matchers;
import com.google.inject.name.Names;
import org.aopalliance.intercept.MethodInterceptor;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

/** The bindings of the injection scenarios, with an interceptor recording what {@link Audited} marks. */
public final class InjectionModule extends AbstractModule {

    /** The methods the interceptor saw, by name. */
    static final List<String> AUDITED = new CopyOnWriteArrayList<>();

    @Override
    protected void configure() {
        bind(Greeter.class).annotatedWith(Names.named("formal")).toInstance(new Greeter("Good day"));
        bind(Greeter.class).annotatedWith(Names.named("casual")).toInstance(new Greeter("Hi"));
        bindConstant().annotatedWith(Names.named("injection.greeting")).to("hello");
        bind(Ledger.class).in(Singleton.class);
        MethodInterceptor audit = invocation -> {
            AUDITED.add(invocation.getMethod().getName());
            return invocation.proceed();
        };
        bindInterceptor(Matchers.any(), Matchers.annotatedWith(Audited.class), audit);
    }
}
