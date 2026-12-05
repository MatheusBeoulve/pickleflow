package io.pickleflow.editor.intellij;

import com.intellij.psi.tree.IElementType;
import com.intellij.psi.tree.IFileElementType;

/**
 * Minimal PSI token and element types used solely for isolating DocString injection hosts in {@code .feature} files.
 */
public final class PickleFlowTokenTypes {

    public static final IFileElementType FILE =
            new IFileElementType("PICKLEFLOW_FILE", PickleFlowGherkinLanguage.INSTANCE);
    public static final IElementType PLAIN_TEXT =
            new IElementType("PLAIN_TEXT", PickleFlowGherkinLanguage.INSTANCE);
    public static final IElementType DOC_STRING =
            new IElementType("DOC_STRING", PickleFlowGherkinLanguage.INSTANCE);
    public static final IElementType DOC_STRING_NODE =
            new IElementType("DOC_STRING_NODE", PickleFlowGherkinLanguage.INSTANCE);

    private PickleFlowTokenTypes() {}
}
