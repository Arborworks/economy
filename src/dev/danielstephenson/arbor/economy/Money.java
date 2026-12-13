package dev.danielstephenson.arbor.economy;

import java.util.Locale;

/** Money formatting shared by every message, screen and the sidebar: "1 coin", "1,234 coins". */
final class Money {
    private Money() {
    }

    /** The bare number with thousands separators: {@code 1,234}. */
    static String number(long coins) {
        return String.format(Locale.ROOT, "%,d", coins);
    }

    /** The number and the unit: {@code 1 coin}, {@code 0 coins}, {@code 1,234 coins}. */
    static String format(long coins) {
        return number(coins) + (coins == 1 ? " coin" : " coins");
    }
}
