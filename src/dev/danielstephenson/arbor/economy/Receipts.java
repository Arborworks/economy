package dev.danielstephenson.arbor.economy;

import dev.danielstephenson.arbor.api.PlayerSave;
import java.util.Optional;

/**
 * The few things the ledger needs from the player's own save. A separate type so that the economy still loads on an Arbor
 * without {@code PlayerSave} (before 0.9.0): only {@link InSave} names the Arbor class, and it is created inside a
 * {@code LinkageError} guard.
 */
interface Receipts {
    boolean supported();

    Optional<String> get(String key);

    void set(String key, String value);

    void remove(String key);

    boolean flush();

    /** No receipts: the plain behaviour (purse written first, nothing else). */
    Receipts NONE = new Receipts() {
        @Override public boolean supported() { return false; }
        @Override public Optional<String> get(String key) { return Optional.empty(); }
        @Override public void set(String key, String value) { throw new UnsupportedOperationException(); }
        @Override public void remove(String key) { throw new UnsupportedOperationException(); }
        @Override public boolean flush() { return false; }
    };

    /** Receipts in the player's save, by Arbor's {@link PlayerSave}. */
    final class InSave implements Receipts {
        private final PlayerSave save;

        InSave(PlayerSave save) {
            this.save = save;
        }

        @Override public boolean supported() { return save.supported(); }
        @Override public Optional<String> get(String key) { return save.get(key); }
        @Override public void set(String key, String value) { save.set(key, value); }
        @Override public void remove(String key) { save.remove(key); }
        @Override public boolean flush() { return save.flush(); }
    }
}
