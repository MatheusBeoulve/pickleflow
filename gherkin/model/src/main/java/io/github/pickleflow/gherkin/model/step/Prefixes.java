package io.github.pickleflow.gherkin.model.step;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * A trie of the definitions' literal prefixes, each node holding, by their place in declaration order, the
 * definitions whose prefix ends there: walking a text down it passes every definition whose prefix the text starts
 * with, and no other. Built once with the matcher and only read after, so it is safe to share across threads.
 */
final class Prefixes {

    private final Map<Character, Prefixes> next = new HashMap<>();
    private int[] ending = new int[0];

    static Prefixes of(List<CompiledStep> compiled) {
        Prefixes root = new Prefixes();
        Map<Prefixes, List<Integer>> endings = new HashMap<>();
        for (int index = 0; index < compiled.size(); index++) {
            String prefix = compiled.get(index).prefix();
            Prefixes node = root;
            for (int i = 0; i < prefix.length(); i++) {
                node = node.next.computeIfAbsent(prefix.charAt(i), c -> new Prefixes());
            }
            endings.computeIfAbsent(node, n -> new ArrayList<>()).add(index);
        }
        endings.forEach((node, indices) -> {
            int[] array = new int[indices.size()];
            for (int i = 0; i < array.length; i++) {
                array[i] = indices.get(i);
            }
            node.ending = array;
        });
        return root;
    }

    /** The places, in declaration order, of the definitions whose prefix {@code text} starts with. */
    int[] candidates(String text) {
        int[] found = ending;
        int count = found.length;
        boolean own = false; // whether found is this call's array, not the root's
        Prefixes node = this;
        for (int i = 0; i < text.length() && node != null; i++) {
            node = node.next.get(text.charAt(i));
            if (node != null && node.ending.length > 0) {
                if (!own || count + node.ending.length > found.length) {
                    found = Arrays.copyOf(found, Math.max(count + node.ending.length, found.length * 2));
                    own = true;
                }
                System.arraycopy(node.ending, 0, found, count, node.ending.length);
                count += node.ending.length;
            }
        }
        if (!own) {
            return found; // the root's: only definitions with no prefix, in order already
        }
        int[] sorted = Arrays.copyOf(found, count);
        Arrays.sort(sorted);
        return sorted;
    }
}
