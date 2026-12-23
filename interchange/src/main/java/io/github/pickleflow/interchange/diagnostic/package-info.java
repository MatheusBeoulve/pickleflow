/**
 * Diagnostics as interchange data: what any producer or tool found wrong, where, and with which arguments, in the
 * shape {@code diagnostics.schema.json} publishes.
 *
 * <p>A diagnostic's {@linkplain io.github.pickleflow.interchange.diagnostic.DiagnosticReport.Diagnostic#code() code} is
 * namespaced by its owner ({@code gherkin/STEP_AMBIGUOUS}, {@code jvm/GLUE_WHERE_INVALID}), so codes of different
 * producers never collide and a tool acts on them without knowing the producer's language.</p>
 */
@NullMarked
package io.github.pickleflow.interchange.diagnostic;

import org.jspecify.annotations.NullMarked;
