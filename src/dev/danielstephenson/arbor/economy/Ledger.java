package dev.danielstephenson.arbor.economy;

import dev.danielstephenson.arbor.api.ModLogger;
import java.util.Optional;
import java.util.function.BooleanSupplier;

/**
 * Keeps one player's purse and inventory in step across a crash.
 *
 * <p>The purse file is written at once; the player's inventory is written by the game at its next player save. Between
 * the two, a crash duplicates coins after a deposit and loses them after a withdraw. So every purse change also
 * stores a receipt {@code <seq>.<balance>} in the player's own save ({@code PlayerSave}) in the same tick as the
 * inventory change: any player save has both the new inventory and the new receipt, or neither. On join (and before every
 * command) the purse is compared with the receipt and <b>the player's file decides</b>: a purse that is ahead of the
 * file (the save did not land) goes back to the receipt, a purse that is behind (an older purse file) goes forward, and
 * an older world backup brings the purse back with its inventory.
 *
 * <p>The file's receipt is trusted only when it is there and is not older than the last "adoption" (the moment the
 * ledger took over a purse that a released version or a person had written). A receipt that is missing (the game
 * does not copy tags to a respawned player, and a file from before the upgrade has none) is never a reason to change
 * the purse: it is written again from the purse. Residual window: operations made after an adoption or a lost receipt and
 * before the player's next save are not protected.
 *
 * <p>{@link Receipts#flush()} writes the player's file right after a change (and after a takeover), best effort, so
 * the windows above are as short as the game allows; the receipts make the result right even when it is not available.
 *
 * <p>Without {@link Receipts#supported()} the behaviour is the plain one: the purse is written first, nothing else.
 */
final class Ledger {
    static final String RECEIPT = "purse";

    private final Purse purse;
    private final Receipts save;
    private final ModLogger log;
    private final String who;
    private final boolean flush;

    Ledger(Purse purse, Receipts save, ModLogger log, String who, boolean flush) {
        this.flush = flush;
        this.purse = purse;
        this.save = save;
        this.log = log;
        this.who = who;
    }

    private void flush() {
        if (flush) {
            save.flush();
        }
    }

    private record Receipt(long seq, long balance) { }

    private Receipt receipt() {
        Optional<String> raw = save.get(RECEIPT);
        if (raw.isEmpty()) {
            return null;
        }
        int dot = raw.get().indexOf('.');
        try {
            long seq = Long.parseLong(raw.get().substring(0, dot));
            long bal = Long.parseLong(raw.get().substring(dot + 1));
            return seq < 0 || bal < 0 ? null : new Receipt(seq, bal);
        } catch (RuntimeException e) {       // no dot, or not numbers: as if there were none
            return null;
        }
    }

    private void stamp(long seq, long coins) {
        save.set(RECEIPT, seq + "." + coins);
    }

    /**
     * Brings the purse and the player's receipt in step and returns the balance. Throws {@link IllegalStateException}
     * if the purse record is unreadable (nothing is changed then).
     */
    long balance() {
        if (!save.supported()) {
            return purse.balance();
        }
        Purse.State p = purse.state();
        Receipt f = receipt();
        if (p.external() && p.stamp() >= 0 && p.seq() > 0 && f != null && f.seq() >= p.adopt() && f.seq() < p.seq()
                && f.balance() + (p.coins() - p.stamp()) >= 0) {
            // someone changed a purse that is ahead of the saved player (a save was lost): keep their change (+/- delta)
            // on top of the balance the player's file agrees with, so neither the lost save nor the payment is wrong
            long target = f.balance() + (p.coins() - p.stamp());
            long seq = Math.max(p.seq(), f.seq()) + 1;
            purse.write(target, seq, seq);
            stamp(seq, target);
            flush();
            log.info("purse of " + who + " changed by someone else (" + p.stamp() + " -> " + p.coins() + ") while ahead of the saved player; applied to the saved balance " + f.balance() + ": " + target);
            return target;
        }
        if (p.external()) {
            long seq = Math.max(p.seq(), f == null ? 0 : f.seq()) + 1;
            purse.write(p.coins(), seq, seq);
            stamp(seq, p.coins());
            flush();                       // the receipt is on disk before the first change it guards
            log.info("purse of " + who + " taken over by the ledger at " + seq + " (balance " + p.coins() + ")");
            return p.coins();
        }
        if (f == null || f.seq() < p.adopt()) {
            stamp(p.seq(), p.coins());          // lost or older than the takeover: trust the purse, write the receipt again
            flush();
            return p.coins();
        }
        if (f.seq() == p.seq()) {
            if (f.balance() != p.coins()) {
                log.info("purse of " + who + ": receipt " + f.balance() + " and purse " + p.coins() + " disagree at " + f.seq() + "; the purse is kept");
                stamp(p.seq(), p.coins());
            }
            return p.coins();
        }
        // the player's file decides
        purse.write(f.balance(), f.seq(), p.adopt());
        log.info("purse of " + who + " " + (f.seq() < p.seq() ? "was ahead of the saved player (" + p.seq() + " > " + f.seq() + "): back" : "was behind the saved player: forward")
                + " from " + p.coins() + " to " + f.balance());
        return f.balance();
    }

    /**
     * Sets the balance to {@code after} and runs {@code inventory} (which changes the player's items and returns false
     * when it could not). Both happen in this call, i.e. in one tick. If the inventory change fails or throws, the purse and
     * the receipt go back to what they were. Call {@link #balance()} first. Returns whether it all went through.
     */
    boolean commit(long after, BooleanSupplier inventory) {
        return commit(after, true, inventory);
    }

    /**
     * As {@link #commit(long, BooleanSupplier)}. {@code coupled} is true when {@code inventory} changes the player's
     * items (deposit, withdraw): a lost player save then sends the purse back with the items. It is false for a change
     * that is not in the player's items (a payment: the other purse has already been changed): the change is written as an
     * adoption, so a lost player save never sends the payer's purse back (that would duplicate the payment).
     */
    boolean commit(long after, boolean coupled, BooleanSupplier inventory) {
        if (!save.supported()) {
            long before = purse.balance();
            purse.set(after);
            return run(inventory, () -> purse.set(before));
        }
        if (!coupled) {
            flush();       // an adoption must not outrun an earlier change that is still only in memory (best effort)
        }
        Purse.State p = purse.state();
        Optional<String> old = save.get(RECEIPT);
        long seq = p.seq() + 1;
        purse.write(after, seq, coupled ? p.adopt() : seq);      // may throw: nothing has changed
        Runnable undo = () -> {
            try {
                if (old.isPresent()) {
                    save.set(RECEIPT, old.get());
                } else {
                    save.remove(RECEIPT);
                }
            } finally {
                purse.write(p.coins(), p.seq(), p.adopt());
            }
        };
        try {
            stamp(seq, after);
        } catch (RuntimeException e) {
            undo.run();
            throw e;
        }
        boolean ok = run(inventory, undo);
        if (ok) {
            flush();                        // purse, receipt and items reach the player file now, not at the next autosave
        }
        return ok;
    }

    private boolean run(BooleanSupplier inventory, Runnable undo) {
        boolean ok;
        try {
            ok = inventory.getAsBoolean();
        } catch (RuntimeException e) {
            safely(undo);
            throw e;
        }
        if (!ok) {
            safely(undo);
        }
        return ok;
    }

    private void safely(Runnable undo) {
        try {
            undo.run();
        } catch (RuntimeException e) {
            log.info("could not undo a purse change for " + who + ": " + e);
        }
    }
}
