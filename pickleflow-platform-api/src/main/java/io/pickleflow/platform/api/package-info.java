/**
 * The execution tree of Extended Gherkin specifications: {@link io.pickleflow.platform.api.Node}s mirroring the feature
 * files, each saying how its children run ({@link io.pickleflow.platform.api.Container#parallelism() parallelism},
 * {@link io.pickleflow.platform.api.OnChildFailure}), what wraps it ({@link io.pickleflow.platform.api.Middleware}),
 * what it must hold ({@link io.pickleflow.platform.api.Constraint}) and which lifetime it opens; the
 * {@link io.pickleflow.platform.api.ExecutableSpecification} service the processor generates per compilation: where its
 * features are and the glue they bind to (step definitions, arounds, observers, tags), which the runtime builds the
 * tree from when a run starts; the {@link io.pickleflow.platform.api.Resolver} every lifetime nodes run in holds,
 * through which placeholders and expressions are resolved; and the {@link io.pickleflow.platform.api.Engine} contract
 * that runs the tree and publishes its {@link io.pickleflow.platform.api.Event}s (per attempt, and once per node with
 * its final result).
 */
@NullMarked
package io.pickleflow.platform.api;

import org.jspecify.annotations.NullMarked;
