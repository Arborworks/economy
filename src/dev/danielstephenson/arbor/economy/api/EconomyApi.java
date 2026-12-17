package dev.danielstephenson.arbor.economy.api;

import dev.danielstephenson.arbor.api.Player;
import java.util.UUID;
import java.util.function.BooleanSupplier;

/**
 * The service the Economy mod offers other mods: trade goods for the coins of a player's coinpurse, and move coins between players. A
 * dependent mod lists {@code depends=economy} in its descriptor, compiles against economy.jar and looks it up:
 * <pre>
 *   context.services().lookup(EconomyApi.class).ifPresent(api -> api.buy(player, 25, () -> giveTheGoods(player)));
 * </pre>
 *
 * <p>There is deliberately no bare "withdraw" or "deposit": a trade changes coins and the player's items together, and only the economy
 * can make the two reach disk together. So the caller hands the item move to the economy as a callback ({@link #buy}, {@link #sell}).
 *
 * <p>Rules for every call:
 * <ul>
 *   <li>Server thread only. Players must be online (the {@link Player} is the proof); a payee of {@link #transfer} may be offline.</li>
 *   <li>The callback must do <b>all</b> the item moves itself and must undo its own partial work before it returns false. It must not
 *       call this service for the same player (no nested trade). A callback that throws counts as false.</li>
 *   <li>Any result other than {@link Result#OK} means the purse is as it was before the call (and the callback's work is undone by the
 *       callback); the one exception is {@link Result#WRITE_FAILED} after a refused callback, where the restore itself failed, which is
 *       logged loudly with the purse left as it is (never a half-written record).</li>
 *   <li>Never creates a purse, never overwrites an unreadable record, never lets a balance go below 0 or past the largest long.</li>
 * </ul>
 */
public interface EconomyApi {
    /** What happened. */
    enum Result {
        /** Done. */
        OK,
        /** The purse holds fewer coins than the price. */
        INSUFFICIENT,
        /** The purse could not hold that many more coins. */
        OVER_CAP,
        /** The purse record exists but cannot be read; it is kept as it is for a person to repair. */
        UNREADABLE,
        /** The price or amount was zero or negative. */
        INVALID_AMOUNT,
        /** The player has no purse (has not joined since the mod was installed); none is created. */
        NO_PURSE,
        /** A save failed (disk error). */
        WRITE_FAILED,
        /** The callback returned false or threw: nothing changed. */
        REFUSED,
        /** {@link #transfer}: the payee has no readable purse. */
        PAYEE_UNAVAILABLE,
        /** {@link #transfer}: payer and payee are the same player. */
        SELF
    }

    /** An answer: {@code coins} is the payer's balance after the call when OK, else the balance it was left at (-1 if it could not be read). */
    record Outcome(Result result, long coins) {
        public boolean ok() {
            return result == Result.OK;
        }
    }

    /**
     * The player's balance. {@code result} is OK, NO_PURSE, UNREADABLE or WRITE_FAILED: an implementation may bring the purse in step with the
     * player's own save first (a repair that writes), and that write can fail.
     */
    Outcome balance(Player player);

    /**
     * The player buys goods for {@code price} coins: the coins are taken, then {@code giveItems} runs (all item moves; true when every item
     * was given). False or a throw puts the purse back and gives {@link Result#REFUSED}.
     */
    Outcome buy(Player player, long price, BooleanSupplier giveItems);

    /**
     * The player sells goods for {@code price} coins: {@code takeItems} runs (all item moves; true when every item was taken) and the coins
     * are added. False or a throw changes nothing and gives {@link Result#REFUSED}. OVER_CAP is answered before the callback runs.
     */
    Outcome sell(Player player, long price, BooleanSupplier takeItems);

    /** Moves {@code amount} coins from an online player to any player who has a purse. Both purses change or neither does. */
    Outcome transfer(Player from, UUID to, long amount);
}
