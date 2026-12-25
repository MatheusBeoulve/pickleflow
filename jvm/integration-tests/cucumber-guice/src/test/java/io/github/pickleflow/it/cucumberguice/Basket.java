package io.github.pickleflow.it.cucumberguice;

public class Basket {
    private String owner = "";
    private int items;

    public void put(String who, int count) {
        owner = who;
        items += count;
    }

    public String owner() {
        return owner;
    }

    public int items() {
        return items;
    }
}
