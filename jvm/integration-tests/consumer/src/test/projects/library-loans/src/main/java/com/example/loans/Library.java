package com.example.loans;

import java.time.LocalDate;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/** A lending library: members borrow books for three weeks, and may hold three at a time. */
public class Library {

    public static final int LOAN_DAYS = 21;
    public static final int MAX_LOANS = 3;

    private final Set<String> shelf = new LinkedHashSet<>();
    private final Map<String, Loan> loans = new HashMap<>();

    public void acquire(String title) {
        shelf.add(title);
    }

    public Loan lend(String title, String member, LocalDate today) {
        if (!shelf.contains(title)) {
            throw new IllegalStateException(title + " is not on the shelf");
        }
        long held = loans.values().stream().filter(loan -> loan.member().equals(member)).count();
        if (held >= MAX_LOANS) {
            throw new IllegalStateException(member + " already has " + MAX_LOANS + " books");
        }
        shelf.remove(title);
        Loan loan = new Loan(title, member, today.plusDays(LOAN_DAYS));
        loans.put(title, loan);
        return loan;
    }

    public void giveBack(String title) {
        if (loans.remove(title) == null) {
            throw new IllegalStateException(title + " is not on loan");
        }
        shelf.add(title);
    }

    public Optional<Loan> loanOf(String title) {
        return Optional.ofNullable(loans.get(title));
    }

    public boolean isOnTheShelf(String title) {
        return shelf.contains(title);
    }
}
