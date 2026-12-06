package com.crmnew.shared;

import java.util.Locale;

/** Patterns for parameterized JPQL LIKE clauses using '!' as the escape character. */
public final class LiteralSearch {
    private LiteralSearch() {}

    public static String normalized(String value) {
        return value.strip().toLowerCase(Locale.ROOT);
    }

    public static String contains(String value) {
        String phrase = normalized(value);
        if (phrase.isEmpty()) return "";
        return "%" + phrase.replace("!", "!!").replace("%", "!%").replace("_", "!_") + "%";
    }
}
