package io.pickleflow.platform.api;

import io.pickleflow.config.api.Configuration;
import io.pickleflow.expression.api.ExpressionEngine;
import io.pickleflow.injection.api.ObjectFactory;

import java.util.Objects;

/**
 * Named, discoverable specification tree item (a composite {@link Suite} or leaf test case) returned from
 * {@link ExecutableSpecification}-annotated factory methods.
 */
public interface TestNode extends Invocation {

    /**
     * @return human-readable display name of this node
     */
    String name();

    /**
     * Executes this node as a terminal run: opens and closes its scoped resources, catches execution failures, and
     * returns the terminal outcome {@link Status}.
     *
     * @param context active execution context
     * @return terminal outcome status ({@link Status#PASSED}, {@link Status#FAILED}, or {@link Status#SKIPPED})
     */
    Status run(Context context);

    /**
     * Creates a leaf {@link TestNode} wrapping {@code invocation} under {@code name}.
     *
     * @param name       node display name
     * @param invocation leaf execution body
     * @return leaf test node
     */
    static TestNode of(String name, Invocation invocation) {
        Objects.requireNonNull(name, "name");
        Objects.requireNonNull(invocation, "invocation");
        return new TestNode() {
            @Override
            public String name() {
                return name;
            }

            @Override
            public void proceed(Context context) throws Throwable {
                Objects.requireNonNull(context, "context");
                invocation.proceed(context);
            }

            @Override
            public Status run(Context context) {
                Objects.requireNonNull(context, "context");
                try (ObjectFactory scope = context.objects().openScope()) {
                    Context scopedContext = new Context() {
                        @Override
                        public String name() {
                            return name;
                        }

                        @Override
                        public Configuration configuration() {
                            return context.configuration();
                        }

                        @Override
                        public ObjectFactory objects() {
                            return scope;
                        }

                        @Override
                        public ExpressionEngine expressions() {
                            return context.expressions();
                        }

                        @Override
                        public EventPublisher events() {
                            return context.events();
                        }
                    };
                    invocation.proceed(scopedContext);
                    return Status.PASSED;
                } catch (PendingException pending) {
                    return Status.PENDING;
                } catch (Throwable failure) {
                    return isAbortedException(failure) ? Status.SKIPPED : Status.FAILED;
                }
            }
        };
    }

    private static boolean isAbortedException(Throwable error) {
        for (Class<?> type = error.getClass(); type != null; type = type.getSuperclass()) {
            String name = type.getName();
            if ("org.opentest4j.TestAbortedException".equals(name)
                    || "org.junit.AssumptionViolatedException".equals(name)) {
                return true;
            }
        }
        return false;
    }
}
