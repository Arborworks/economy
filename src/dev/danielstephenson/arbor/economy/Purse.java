package dev.danielstephenson.arbor.economy;

import dev.danielstephenson.arbor.api.DataStore;
import java.util.Map;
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
    /** Written only by the ledger (see {@link Ledger}); the released versions ignore these keys and keep working. */
    static final String SEQ = "seq";
    static final String STAMP = "stamp";
    static final String ADOPT = "adopt";

    /**
     * What a purse file says. {@code external} is true when the record was not last written by the ledger: no
     * sequence number (a file from a released version, or a new purse), or {@code coins} differs from what the ledger
     * wrote last ({@code stamp}), which means an older version or a person changed it since.
     */
    record State(long coins, long seq, long adopt, boolean external, long stamp) { }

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

    /** The ledger's view of the record. Throws {@link IllegalStateException} if {@code coins} is unreadable. */
    State state() {
        long coins = balance();
        Long seq = number(SEQ);
        Long stamp = number(STAMP);
        Long adopt = number(ADOPT);
        boolean external = seq == null || stamp == null || stamp != coins;
        return new State(coins, seq == null ? 0 : seq, adopt == null ? 0 : adopt, external, stamp == null ? -1 : stamp);
    }

    private Long number(String key) {
        Optional<String> raw = data.get(key);
        if (raw.isEmpty()) {
            return null;
        }
        try {
            long v = Long.parseLong(raw.get().trim());
            return v < 0 ? null : v;
        } catch (NumberFormatException e) {
            return null;
        }
    }

    /** Writes the balance and its ledger numbers in one atomic save ({@code coins} stays a plain number). */
    void write(long coins, long seq, long adopt) {
        if (coins < 0 || seq < 0 || adopt < 0) {
            throw new IllegalArgumentException("negative purse value");
        }
        data.setAll(Map.of(KEY, Long.toString(coins), SEQ, Long.toString(seq), STAMP, Long.toString(coins), ADOPT, Long.toString(adopt)));
    }
}
