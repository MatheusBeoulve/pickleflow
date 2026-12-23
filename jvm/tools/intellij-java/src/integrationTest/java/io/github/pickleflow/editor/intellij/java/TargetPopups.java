package io.github.pickleflow.editor.intellij.java;

import com.intellij.codeInsight.daemon.GutterIconNavigationHandler;
import com.intellij.codeInsight.daemon.GutterMark;
import com.intellij.codeInsight.daemon.LineMarkerInfo;
import com.intellij.openapi.editor.Editor;
import com.intellij.openapi.ui.popup.JBPopup;
import com.intellij.openapi.util.Disposer;
import com.intellij.psi.PsiElement;
import com.intellij.testFramework.PlatformTestUtil;
import com.intellij.ui.CaptionPanel;
import com.intellij.ui.SimpleColoredComponent;
import com.intellij.ui.UiInterceptors;
import com.intellij.ui.popup.AbstractPopup;
import com.intellij.util.ui.UIUtil;

import javax.swing.JLabel;
import javax.swing.JList;
import java.awt.Component;
import java.awt.Container;
import java.awt.event.MouseEvent;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;

/** Clicks what opens a target popup as the IDE does, and reads the popup as a person sees it. */
final class TargetPopups {

    private TargetPopups() {}

    /**
     * A target popup as a person sees it.
     *
     * @param title its title
     * @param rows  its rows, in the order shown, each as {@link #rows} reads it
     */
    record Shown(String title, List<String> rows) {}

    /**
     * Clicks {@code gutter} as the IDE does.
     *
     * @return the popup it opens
     */
    static Shown ofGutter(GutterMark gutter, Editor editor) {
        LineMarkerInfo<?> info = ((LineMarkerInfo.LineMarkerGutterIconRenderer<?>) gutter).getLineMarkerInfo();
        @SuppressWarnings("unchecked")
        GutterIconNavigationHandler<PsiElement> handler =
                (GutterIconNavigationHandler<PsiElement>) info.getNavigationHandler();
        assertNotNull("the gutter icon has no navigation handler", handler);
        PsiElement element = info.getElement();
        assertNotNull("the gutter icon marks no element", element);
        return open(click -> handler.navigate(click, element), editor);
    }

    /** Clicks {@code gutter} as the IDE does, for a click that opens no popup, as one leading to a single target. */
    static void click(GutterMark gutter, Editor editor) {
        LineMarkerInfo<?> info = ((LineMarkerInfo.LineMarkerGutterIconRenderer<?>) gutter).getLineMarkerInfo();
        @SuppressWarnings("unchecked")
        GutterIconNavigationHandler<PsiElement> handler =
                (GutterIconNavigationHandler<PsiElement>) info.getNavigationHandler();
        assertNotNull("the gutter icon has no navigation handler", handler);
        PsiElement element = info.getElement();
        assertNotNull("the gutter icon marks no element", element);
        handler.navigate(clickOn(editor), element);
    }

    /** @return a left click on {@code editor}, as a person makes */
    static MouseEvent clickOn(Editor editor) {
        return new MouseEvent(editor.getContentComponent(), MouseEvent.MOUSE_CLICKED, System.currentTimeMillis(), 0, 0,
                0, 1, false, MouseEvent.BUTTON1);
    }

    /**
     * Runs {@code click} with a mouse click on {@code editor}, intercepts the one target popup it opens, waiting for it
     * while its targets are looked up in the background, and reads its title and each row as the popup's own cell
     * renderer draws it: every text fragment of the row, joined by {@code " | "}.
     */
    static Shown open(Consumer<MouseEvent> click, Editor editor) {
        List<JBPopup> shown = new ArrayList<>();
        UiInterceptors.register(new UiInterceptors.UiInterceptor<>(JBPopup.class) {
            @Override
            protected void doIntercept(JBPopup popup) {
                shown.add(popup);
            }
        });
        click.accept(clickOn(editor));
        PlatformTestUtil.waitWithEventsDispatching("the click opens no target popup", () -> !shown.isEmpty(), 10);
        assertEquals("the click opens one target popup", 1, shown.size());

        JBPopup popup = shown.get(0);
        try {
            @SuppressWarnings("unchecked") // UIUtil.findComponentOfType takes raw Class<JList>
            JList<Object> list = UIUtil.findComponentOfType(popup.getContent(), JList.class);
            assertNotNull("the target popup has no list", list);
            List<String> rows = new ArrayList<>();
            for (int i = 0; i < list.getModel().getSize(); i++) {
                Component row = list.getCellRenderer().getListCellRendererComponent(
                        list, list.getModel().getElementAt(i), i, false, false);
                rows.add(String.join(" | ", visibleTexts(row)));
            }
            CaptionPanel caption = popup instanceof AbstractPopup abstractPopup ? abstractPopup.getTitle() : null;
            return new Shown(caption != null ? String.join(" | ", visibleTexts(caption)) : "", rows);
        } finally {
            Disposer.dispose(popup);
        }
    }

    private static List<String> visibleTexts(Component component) {
        List<String> texts = new ArrayList<>();
        collectTexts(component, texts);
        return texts;
    }

    private static void collectTexts(Component component, List<String> texts) {
        String text = null;
        if (component instanceof SimpleColoredComponent colored) {
            text = colored.getCharSequence(false).toString();
        } else if (component instanceof JLabel label) {
            text = label.getText();
        }
        if (text != null && !text.isBlank()) {
            texts.add(text.strip());
        }
        if (component instanceof Container container) {
            for (Component child : container.getComponents()) {
                collectTexts(child, texts);
            }
        }
    }
}
