package com.example.catalog;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

@Service
public class CatalogSearch {

    private final List<String> titles = new ArrayList<>();
    private final int pageSize;

    public CatalogSearch(@Value("${catalog.page-size}") int pageSize) {
        this.pageSize = pageSize;
    }

    /** Loads the catalog, replacing what was loaded before. */
    public void load(List<String> catalog) {
        titles.clear();
        titles.addAll(catalog);
    }

    public List<String> search(String words) {
        String wanted = words.toLowerCase(Locale.ROOT);
        return titles.stream()
                .filter(title -> title.toLowerCase(Locale.ROOT).contains(wanted))
                .sorted()
                .limit(pageSize)
                .toList();
    }
}
