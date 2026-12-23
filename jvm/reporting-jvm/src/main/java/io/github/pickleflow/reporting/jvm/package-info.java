/**
 * A JVM run's {@link io.github.pickleflow.platform.api.Event events} as language-neutral
 * {@link io.github.pickleflow.interchange.events.RunEvent interchange events}, and its configuration as
 * {@link io.github.pickleflow.reporting.api.ReportSettings report settings}, so the reporters, which know no JVM,
 * write a JVM run's reports.
 */
@NullMarked
package io.github.pickleflow.reporting.jvm;

import org.jspecify.annotations.NullMarked;
