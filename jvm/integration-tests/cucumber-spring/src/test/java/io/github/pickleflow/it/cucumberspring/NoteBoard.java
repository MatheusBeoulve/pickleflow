package io.github.pickleflow.it.cucumberspring;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

/** The notes authors pinned. */
public class NoteBoard {
    private final List<Note> notes = new CopyOnWriteArrayList<>();

    public void pin(Note note) {
        notes.add(note);
    }

    public List<Note> containing(long author, String text) {
        return notes.stream().filter(note -> note.author() == author && note.text().contains(text)).toList();
    }

    public void unpinAllBy(long author) {
        notes.removeIf(note -> note.author() == author);
    }

    public int count() {
        return notes.size();
    }

    public record Note(long author, String text) {}
}
