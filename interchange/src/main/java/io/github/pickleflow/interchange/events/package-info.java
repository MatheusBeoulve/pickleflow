/**
 * A run as it happens, in the language-neutral events format: its plan, then each node's attempts and arounds as they
 * start and finish, and each node's final outcome. Every PickleFlow report is written from these events, whatever
 * language ran the run.
 */
@NullMarked
package io.github.pickleflow.interchange.events;

import org.jspecify.annotations.NullMarked;
