package io.github.pickleflow.gherkin.model.step;

import java.io.Serial;

/** The step text, read through a budget of character reads, so a runaway regular expression gives up. */
final class BudgetedText implements CharSequence {

    private final String text;
    private int left;

    BudgetedText(String text) {
        this.text = text;
        this.left = StepMatcher.MATCH_BUDGET;
    }

    @Override
    public char charAt(int index) {
        if (--left < 0) {
            throw new OverBudget();
        }
        return text.charAt(index);
    }

    @Override
    public int length() {
        return text.length();
    }

    @Override
    public CharSequence subSequence(int start, int end) {
        return text.subSequence(start, end);
    }

    @Override
    public String toString() {
        return text;
    }

    /** Thrown, without a stack trace, when a match runs out of its budget. */
    static final class OverBudget extends RuntimeException {

        @Serial
        private static final long serialVersionUID = 1L;

        OverBudget() {
            super("over budget", null, false, false);
        }
    }
}
