/**
 * The execution tree of Extended Gherkin specifications: {@link Node}s mirroring the feature files, each saying how its
 * children run ({@link Container#parallelism() parallelism}, {@link OnChildFailure}), what wraps it
 * ({@link Middleware}), what it must hold ({@link Constraint}) and which lifetime it opens; the
 * {@link ExecutableSpecification} service the indexer generates per compilation: where its features are and the glue
 * they bind to (step definitions, arounds, observers, tags), which the runtime builds the tree from when a run starts;
 * the {@link Engine} contract that runs the tree and publishes its {@link Event}s (per attempt, and once per node
 * with its final result); and what a {@code @Meta} tag annotation does to the nodes carrying it: {@link PolicyBy},
 * {@link ConfiguredBy}, {@link Group} and {@link SharedResource}.
 */
@NullMarked
package io.github.pickleflow.platform.api;

import org.jspecify.annotations.NullMarked;
