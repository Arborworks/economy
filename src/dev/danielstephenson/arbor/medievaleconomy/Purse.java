package dev.danielstephenson.arbor.medievaleconomy;

import dev.danielstephenson.arbor.api.DataStore;
import java.util.Optional;

/**
 * One player's coin purse: a whole number of coins in the player's arbor data file. Each change is
 * one {@link DataStore#set}, which arbor writes to a temporary file and renames into place, so a
 * crash leaves either the old balance or the new one, never half of one.
 *
 * <p>A record that does not parse is never overwritten: {@link #balance} throws, the command says
 * so, and the file stays for a person to repair.
 */
final class Purse {
    static final String KEY = "coins";

    private final DataStore data;

    Purse(DataStore data) {
        this.data = data;
    }

    /** Whether the player has a purse record at all (false before the first join with this mod). */
    boolean exists() {
        return data.get(KEY).isPresent();
    }

    void create() {
        data.set(KEY, "0");
    }

    /** The balance; 0 if there is no record. Throws {@link IllegalStateException} if the record is unreadable. */
    long balance() {
        Optional<String> raw = data.get(KEY);
        if (raw.isEmpty()) {
            return 0;
        }
        try {
            long v = Long.parseLong(raw.get().trim());
            if (v < 0) {
                throw new NumberFormatException("negative");
            }
            return v;
        } catch (NumberFormatException e) {
            throw new IllegalStateException("unreadable purse record '" + raw.get() + "'", e);
        }
    }

    /** Sets the balance (must not be negative). */
    void set(long coins) {
        if (coins < 0) {
            throw new IllegalArgumentException("negative balance " + coins);
        }
        data.set(KEY, Long.toString(coins));
    }
}
