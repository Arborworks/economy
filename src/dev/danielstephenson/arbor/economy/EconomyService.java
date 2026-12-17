package dev.danielstephenson.arbor.economy;

import dev.danielstephenson.arbor.api.DataStore;
import dev.danielstephenson.arbor.api.ModLogger;
import dev.danielstephenson.arbor.api.Player;
import dev.danielstephenson.arbor.economy.api.EconomyApi;
import java.util.HashSet;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.Function;

/**
 * {@link EconomyApi} on the {@link Ledger}, the same way the commands use it: the purse and the player's own save are brought in step
 * first ({@link Ledger#balance()}), then one {@link Ledger#commit} holds the coins and the callback's item moves together. A trade is
 * coupled to the player's items (a lost player save sends both back); a transfer is not, like {@code /pay}: the other purse has changed.
 * {@code changed} runs after each successful change (the mod refreshes the sidebar of players who are online).
 */
final class EconomyService implements EconomyApi {
    private final Function<Player, Ledger> ledgers;
    private final Function<UUID, DataStore> data;
    private final Function<UUID, Optional<Player>> online;
    private final Consumer<UUID> changed;
    private final ModLogger log;
    /** Players with a trade under way: a second change from inside a callback would be lost when the first is undone. */
    private final Set<UUID> busy = new HashSet<>();

    EconomyService(Function<Player, Ledger> ledgers, Function<UUID, DataStore> data, Function<UUID, Optional<Player>> online,
            Consumer<UUID> changed, ModLogger log) {
        this.ledgers = ledgers;
        this.data = data;
        this.online = online;
        this.changed = changed;
        this.log = log;
    }

    /** The purse's coins as the file says, or -1 when it cannot be read. */
    private static long onFile(Purse purse) {
        try {
            return purse.balance();
        } catch (RuntimeException e) {
            return -1;
        }
    }

    /** OK with the balance after purse and player save were brought in step, else the refusal. Creates nothing. */
    private Outcome read(Player player) {
        UUID id = player.uuid();
        Purse purse = new Purse(data.apply(id));
        try {
            if (!purse.exists()) {
                return new Outcome(Result.NO_PURSE, 0);
            }
            return new Outcome(Result.OK, ledgers.apply(player).balance());
        } catch (RuntimeException e) {
            long coins = onFile(purse);
            log.info("purse of " + id + (coins < 0 ? " is unreadable, left as it is: " : " could not be brought in step: ") + e.getMessage());
            return new Outcome(coins < 0 ? Result.UNREADABLE : Result.WRITE_FAILED, coins);
        }
    }

    private void tell(UUID id) {
        try {
            changed.accept(id);
        } catch (RuntimeException e) {
            log.info("after-change hook failed for " + id + ": " + e.getMessage());
        }
    }

    /**
     * One ledger commit. {@code change} is the callback; what it throws counts as false. The answer is read from the purse file
     * afterwards, because the ledger only logs an undo that failed.
     */
    private Outcome commit(Player player, long before, long after, boolean coupled, BooleanSupplier change) {
        UUID id = player.uuid();
        boolean[] ran = {false};
        boolean[] done = {false};
        String trouble = "the purse or the player's save could not be written";
        try {
            ledgers.apply(player).commit(after, coupled, () -> {
                ran[0] = true;
                try {
                    done[0] = change.getAsBoolean();
                } catch (Throwable e) {      // an Error too: a mod built against another API version throws NoSuchMethodError
                    log.info("callback for " + id + " threw, the purse is put back: " + e);
                }
                return done[0];
            });
        } catch (RuntimeException e) {
            trouble = e.toString();
        }
        long now = onFile(new Purse(data.apply(id)));
        if (done[0] && now == after) {
            return new Outcome(Result.OK, after);
        }
        if (now != before) {
            log.info("PURSE RESTORE FAILED for " + id + ": wanted " + before + ", the file says " + now);
            return new Outcome(Result.WRITE_FAILED, -1);
        }
        if (!ran[0]) {
            log.info("purse of " + id + " not changed: " + trouble);
            return new Outcome(Result.WRITE_FAILED, before);
        }
        return new Outcome(Result.REFUSED, before);
    }

    @Override
    public synchronized Outcome balance(Player player) {
        if (busy.contains(player.uuid())) {     // inside a callback: look, but do not bring anything in step
            long coins = onFile(new Purse(data.apply(player.uuid())));
            return new Outcome(coins < 0 ? Result.UNREADABLE : Result.OK, coins);
        }
        return read(player);
    }

    @Override
    public synchronized Outcome buy(Player player, long price, BooleanSupplier giveItems) {
        return trade(player, price, giveItems, true);
    }

    @Override
    public synchronized Outcome sell(Player player, long price, BooleanSupplier takeItems) {
        return trade(player, price, takeItems, false);
    }

    private Outcome trade(Player player, long price, BooleanSupplier items, boolean buying) {
        if (price < 1) {
            return new Outcome(Result.INVALID_AMOUNT, -1);
        }
        UUID id = player.uuid();
        if (busy.contains(id)) {
            log.info("refused a trade for " + id + " from inside another trade's callback");
            return new Outcome(Result.REFUSED, -1);
        }
        Outcome now = read(player);
        if (!now.ok()) {
            return now;
        }
        long before = now.coins();
        if (buying && before < price) {
            return new Outcome(Result.INSUFFICIENT, before);
        }
        if (!buying && price > Long.MAX_VALUE - before) {
            return new Outcome(Result.OVER_CAP, before);
        }
        long after = buying ? before - price : before + price;
        Outcome out;
        busy.add(id);
        try {
            out = commit(player, before, after, true, items);
        } finally {
            busy.remove(id);
        }
        if (out.ok()) {
            log.info("api: " + (buying ? "buy " : "sell ") + price + " (purse " + before + " -> " + after + ") for " + id);
            tell(id);
        }
        return out;
    }

    @Override
    public synchronized Outcome transfer(Player from, UUID to, long amount) {
        if (amount < 1) {
            return new Outcome(Result.INVALID_AMOUNT, -1);
        }
        UUID fromId = from.uuid();
        if (fromId.equals(to)) {
            return new Outcome(Result.SELF, -1);
        }
        if (busy.contains(fromId) || busy.contains(to)) {
            log.info("refused a transfer from " + fromId + " to " + to + " from inside a trade's callback");
            return new Outcome(Result.REFUSED, -1);
        }
        Outcome a = read(from);
        if (!a.ok()) {
            return a;
        }
        Purse payee = new Purse(data.apply(to));
        long theirs;
        try {
            if (!payee.exists()) {
                return new Outcome(Result.PAYEE_UNAVAILABLE, a.coins());
            }
            // an online payee is brought in step first: their purse may be ahead of or behind their saved player
            theirs = online.apply(to).map(p -> ledgers.apply(p).balance()).orElseGet(payee::balance);
        } catch (RuntimeException e) {
            log.info("purse of payee " + to + " is not usable, left as it is: " + e.getMessage());
            return new Outcome(Result.PAYEE_UNAVAILABLE, a.coins());
        }
        if (a.coins() < amount) {
            return new Outcome(Result.INSUFFICIENT, a.coins());
        }
        if (amount > Long.MAX_VALUE - theirs) {
            return new Outcome(Result.OVER_CAP, a.coins());
        }
        // Debit first, not coupled to the payer's items; the credit is a plain write the payee's ledger takes over (as in /pay).
        Outcome out = commit(from, a.coins(), a.coins() - amount, false, () -> {
            payee.set(theirs + amount);
            return true;
        });
        if (out.result() == Result.REFUSED) {       // here the "callback" is the payee's save, so a refusal is a disk error
            return new Outcome(Result.WRITE_FAILED, out.coins());
        }
        if (out.ok()) {
            log.info("api: transfer " + amount + " from " + fromId + " (purse " + a.coins() + " -> " + out.coins() + ") to " + to
                    + " (" + theirs + " -> " + (theirs + amount) + ")");
            tell(fromId);
            tell(to);
        }
        return out;
    }
}
