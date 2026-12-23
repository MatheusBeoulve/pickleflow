package com.example.loans;

import java.time.LocalDate;

public record Loan(String title, String member, LocalDate due) {
}
