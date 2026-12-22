package com.example.bookstore;

import java.util.ArrayList;
import java.util.Currency;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;

/**
 * An in-memory bookstore with one reader's cart: the system the testkit's steps drive.
 */
public class Bookstore {

    private final Map<String, Book> catalog = new LinkedHashMap<>();
    private final Map<String, Integer> stock = new HashMap<>();
    private final Map<String, Integer> cart = new LinkedHashMap<>();
    private final List<Order> orders = new ArrayList<>();
    private Currency currency = Currency.getInstance("USD");

    public void sellIn(Currency currency) {
        this.currency = currency;
    }

    public Currency currency() {
        return currency;
    }

    public void stock(Book book, int copies) {
        catalog.put(book.title(), book);
        stock.put(book.title(), copies);
    }

    public Book book(String title) {
        Book book = catalog.get(title);
        if (book == null) {
            throw new NoSuchElementException("the catalog has no book titled \"" + title + "\"");
        }
        return book;
    }

    public void addToCart(String title, int copies) {
        book(title);
        int wanted = cart.getOrDefault(title, 0) + copies;
        int left = stock.getOrDefault(title, 0);
        if (wanted > left) {
            throw new OutOfStockException(title, wanted, left);
        }
        cart.put(title, wanted);
    }

    public Money cartTotal() {
        Money total = Money.zero(currency);
        for (Map.Entry<String, Integer> line : cart.entrySet()) {
            total = total.plus(new Money(book(line.getKey()).price(), currency).times(line.getValue()));
        }
        return total;
    }

    public Order checkOut() {
        if (cart.isEmpty()) {
            throw new IllegalStateException("the cart is empty");
        }
        Order order = new Order(orders.size() + 1, Map.copyOf(cart), cartTotal());
        cart.forEach((title, copies) -> stock.merge(title, -copies, Integer::sum));
        cart.clear();
        orders.add(order);
        return order;
    }

    public List<Order> orders() {
        return List.copyOf(orders);
    }

    public int stockOf(String title) {
        return stock.getOrDefault(title, 0);
    }

    /** Empties the cart, as when a reader leaves: what was in it goes back on the shelves. */
    public void abandonCart() {
        cart.clear();
    }
}
