package com.example.bookstore.testkit;

import com.example.bookstore.Book;
import com.example.bookstore.Money;
import io.github.pickleflow.gherkin.model.DataTable;
import io.github.pickleflow.glue.annotation.api.DataTableType;
import io.github.pickleflow.glue.annotation.api.Glue;
import io.github.pickleflow.glue.annotation.api.ParameterType;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;

/** How the testkit's steps read money and tables of books. */
@Glue(visibility = Glue.Visibility.LIBRARY)
public class BookstoreTypes {

    /** A stocked book: what the catalog table of a scenario lists. */
    public record StockedBook(Book book, int copies) {}

    @ParameterType(value = "{price}", regexps = "\\d+\\.\\d{2} [A-Z]{3}", example = "12.99 EUR",
            description = "An amount and its ISO 4217 currency code")
    public Money price(String text) {
        int space = text.indexOf(' ');
        return Money.of(text.substring(0, space), text.substring(space + 1));
    }

    @DataTableType
    public List<StockedBook> stockedBooks(DataTable table) {
        return table.asMaps().stream().map(BookstoreTypes::stockedBook).toList();
    }

    private static StockedBook stockedBook(Map<String, String> row) {
        Book book = new Book(column(row, "isbn"), column(row, "title"), new BigDecimal(column(row, "price")));
        return new StockedBook(book, Integer.parseInt(row.getOrDefault("stock", "1")));
    }

    private static String column(Map<String, String> row, String name) {
        String value = row.get(name);
        if (value == null) {
            throw new IllegalArgumentException("the table of books needs a column \"" + name + "\"");
        }
        return value;
    }
}
