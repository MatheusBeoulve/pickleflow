package io.github.pickleflow.starter.cdi.injection;

import jakarta.annotation.Priority;
import jakarta.interceptor.AroundInvoke;
import jakarta.interceptor.Interceptor;
import jakarta.interceptor.InvocationContext;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

/** Records the methods {@link Audited} marks. */
@Audited
@Interceptor
@Priority(Interceptor.Priority.APPLICATION)
public class AuditInterceptor {

    /** The methods it saw, by name. */
    static final List<String> AUDITED = new CopyOnWriteArrayList<>();

    @AroundInvoke
    Object audit(InvocationContext invocation) throws Exception {
        AUDITED.add(invocation.getMethod().getName());
        return invocation.proceed();
    }
}
