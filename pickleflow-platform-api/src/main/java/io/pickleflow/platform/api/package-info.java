/**
 * The execution tree of Extended Gherkin specifications: {@link io.pickleflow.platform.api.Node}s mirroring the feature
 * files, each saying how its children run ({@link io.pickleflow.platform.api.Container#parallelism() parallelism},
 * {@link io.pickleflow.platform.api.OnChildFailure}), what wraps it ({@link io.pickleflow.platform.api.Middleware}),
 * what it must hold ({@link io.pickleflow.platform.api.Constraint}) and which lifetime it opens; the
 * {@link io.pickleflow.platform.api.ExecutableSpecification} (one per feature file) and
 * {@link io.pickleflow.platform.api.RunHooks} (the run-wide arounds and observers of a compilation) services the
 * processor generates; the {@link io.pickleflow.platform.api.Resolver} every lifetime nodes run in holds, through which
 * generated code resolves placeholders and expressions; and the {@link io.pickleflow.platform.api.Engine} contract
 * that runs the tree and publishes its {@link io.pickleflow.platform.api.Event}s (per attempt, and once per node with
 * its final result).
 */
@NullMarked
package io.pickleflow.platform.api;

import org.jspecify.annotations.NullMarked;
