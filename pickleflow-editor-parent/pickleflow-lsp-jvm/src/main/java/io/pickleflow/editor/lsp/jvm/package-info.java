/**
 * JVM glue provider for the PickleFlow language server: scans compiled classes for {@code @Meta} tags and
 * {@code pickleflow-glue-annotation-api} annotations without loading classes, and resolves their Java source sites.
 */
@NullMarked
package io.pickleflow.editor.lsp.jvm;

import org.jspecify.annotations.NullMarked;
