package dev.danielstephenson.arbor.economy;

import dev.danielstephenson.arbor.api.ModLogger;
import dev.danielstephenson.arbor.api.Player;
import dev.danielstephenson.arbor.economy.api.EconomyApi;
import dev.danielstephenson.arbor.economy.api.EconomyApi.Outcome;
import dev.danielstephenson.arbor.economy.api.EconomyApi.Result;
import dev.danielstephenson.arbor.fakes.Fakes;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;

/** Plain checks (no game) for the service other mods use: coins and callback together, refusals change nothing. */
public final class EconomyApiTest {
    static int failures;

    static void check(boolean ok, String what) {
        System.out.println((ok ? "ok   " : "FAIL ") + what);
        if (!ok) {
            failures++;
        }
    }

    static Player player(UUID id) {
        return Fakes.proxy(Player.class, Map.of("uuid", a -> id, "name", a -> "P"));
    }

    static EconomyService service(Fakes.Stores stores, Receipts receipts, Consumer<UUID> changed, ModLogger log) {
        return new EconomyService(p -> new Ledger(new Purse(stores.of(p.uuid())), receipts, log, "P", true), stores::of,
                u -> Optional.empty(), changed, log);
    }

    /** The player's own save: {@code live} is in memory, {@code file} is what a crash leaves. */
    static final class Save implements Receipts {
        Map<String, String> live = new HashMap<>();
        Map<String, String> file = new HashMap<>();
        boolean flushWorks;
        boolean setFails;
        boolean flushThrows;

        @Override public boolean supported() { return true; }
        @Override public Optional<String> get(String key) { return Optional.ofNullable(live.get(key)); }
        @Override public void set(String key, String value) {
            if (setFails) {
                throw new IllegalStateException("no save");
            }
            live.put(key, value);
        }
        @Override public void remove(String key) { live.remove(key); }
        @Override public boolean flush() {
            if (flushThrows) {
                throw new IllegalStateException("flush");
            }
            if (flushWorks) {
                file = new HashMap<>(live);
            }
            return flushWorks;
        }
        void crash() { live = new HashMap<>(file); }
        void save() { file = new HashMap<>(live); }
    }

    /** On an Arbor with PlayerSave: coins and items survive or go back together; a transfer is never sent back. */
    static void withReceipts(ModLogger log) {
        Fakes.Stores stores = new Fakes.Stores();
        Save save = new Save();
        EconomyApi api = service(stores, save, u -> { }, log);
        UUID id = UUID.randomUUID();
        UUID other = UUID.randomUUID();
        Player me = player(id);
        stores.of(id).values.put("coins", "100");
        stores.of(other).values.put("coins", "0");
        check(api.balance(me).coins() == 100, "receipts: the purse is taken over at 100");
        save.save();

        check(api.buy(me, 30, () -> true).ok() && api.balance(me).coins() == 70, "receipts: buy 30 -> 70");
        save.crash();
        check(api.balance(me).coins() == 100 && "100".equals(coins(stores, id)), "receipts: a lost player save (goods gone) gives the price back");
        check(api.sell(me, 30, () -> true).ok(), "receipts: sell for 30");
        save.crash();
        check(api.balance(me).coins() == 100, "receipts: a lost player save (goods back) takes the money back");
        check(api.buy(me, 30, () -> true).ok(), "receipts: buy again");
        save.save();
        save.crash();
        check(api.balance(me).coins() == 70, "receipts: a trade the player save holds stays");

        Map<String, String> was = new HashMap<>(save.live);
        check(api.buy(me, 10, () -> false).result() == Result.REFUSED && save.live.equals(was) && api.balance(me).coins() == 70,
                "receipts: a refused callback puts purse and receipt back");
        check(api.sell(me, 10, () -> { throw new IllegalStateException("boom"); }).result() == Result.REFUSED && save.live.equals(was)
                && api.balance(me).coins() == 70, "receipts: so does a throwing callback");

        check(api.buy(me, 10, () -> { throw new NoSuchMethodError("old api"); }).result() == Result.REFUSED && save.live.equals(was)
                && "70".equals(coins(stores, id)) && api.balance(me).coins() == 70, "receipts: buy: an Error (another API version) puts purse and receipt back");
        check(api.sell(me, 10, () -> { throw new NoSuchMethodError("old api"); }).result() == Result.REFUSED && save.live.equals(was)
                && "70".equals(coins(stores, id)) && api.balance(me).coins() == 70, "receipts: sell: so does an Error");

        int[] ran = {0};
        save.setFails = true;
        Outcome o = api.buy(me, 10, () -> { ran[0]++; return true; });
        check(o.result() == Result.WRITE_FAILED && o.coins() == 70 && ran[0] == 0 && "70".equals(coins(stores, id)),
                "receipts: a receipt that cannot be stored: WRITE_FAILED, callback not run");
        save.setFails = false;

        Result[] inner = new Result[2];
        long[] seen = {0};
        o = api.buy(me, 10, () -> {
            inner[0] = api.sell(me, 500, () -> true).result();
            inner[1] = api.transfer(me, other, 5).result();
            seen[0] = api.balance(me).coins();
            return false;
        });
        check(o.result() == Result.REFUSED && inner[0] == Result.REFUSED && inner[1] == Result.REFUSED && seen[0] == 60
                && api.balance(me).coins() == 70 && "0".equals(coins(stores, other)), "a trade inside a callback is refused, nothing leaks");
        check(api.buy(me, 1, () -> true).ok() && api.sell(me, 1, () -> true).ok(), "the player can trade again afterwards");

        save.save();
        check(api.transfer(me, other, 20).ok() && api.balance(me).coins() == 50 && "20".equals(coins(stores, other)), "receipts: transfer 20");
        save.crash();
        check(api.balance(me).coins() == 50 && "20".equals(coins(stores, other)), "receipts: a lost save does not send a transfer back (no copy)");

        save.flushThrows = false;
        save.flushWorks = true;
        check(api.buy(me, 5, () -> { save.flushThrows = true; return true; }).ok() && "45".equals(coins(stores, id)),
                "receipts: a trade that went through is OK even when writing the player's file fails");
        save.flushThrows = false;
    }

    static String coins(Fakes.Stores s, UUID id) {
        return s.of(id).values.get("coins");
    }

    public static void main(String[] args) {
        withReceipts(Fakes.proxy(ModLogger.class));
        Fakes.Stores stores = new Fakes.Stores();
        List<UUID> changes = new ArrayList<>();
        ModLogger log = Fakes.proxy(ModLogger.class);
        EconomyApi api = service(stores, Receipts.NONE, changes::add, log);
        UUID id = UUID.randomUUID();
        Player me = player(id);
        int[] ran = {0};

        check(api.balance(me).result() == Result.NO_PURSE && stores.of(id).values.isEmpty(), "no purse: reported, none created");
        check(api.buy(me, 5, () -> { ran[0]++; return true; }).result() == Result.NO_PURSE && api.sell(me, 5, () -> { ran[0]++; return true; }).result() == Result.NO_PURSE
                && ran[0] == 0 && stores.of(id).values.isEmpty(), "buy and sell never create a purse and never run the callback");

        stores.of(id).values.put("coins", "100");
        check(api.balance(me).ok() && api.balance(me).coins() == 100, "balance reads 100");
        long[] seenInCallback = new long[1];
        Outcome b = api.buy(me, 30, () -> { seenInCallback[0] = Long.parseLong(coins(stores, id)); return true; });
        check(b.ok() && b.coins() == 70 && "70".equals(coins(stores, id)) && seenInCallback[0] == 70, "buy 30: the coins are taken before the goods are given");
        Outcome s = api.sell(me, 5, () -> true);
        check(s.ok() && s.coins() == 75 && "75".equals(coins(stores, id)), "sell for 5 -> 75");
        check(changes.size() == 2, "the after-change hook ran once per change");

        // refusals by the callback: the purse is put back
        Outcome r = api.buy(me, 10, () -> false);
        check(r.result() == Result.REFUSED && r.coins() == 75 && "75".equals(coins(stores, id)), "buy: callback false puts the purse back");
        r = api.sell(me, 10, () -> false);
        check(r.result() == Result.REFUSED && "75".equals(coins(stores, id)), "sell: callback false changes nothing");
        r = api.buy(me, 10, () -> { throw new IllegalStateException("boom"); });
        check(r.result() == Result.REFUSED && "75".equals(coins(stores, id)), "buy: a throwing callback is a refusal, purse put back");
        r = api.sell(me, 10, () -> { throw new IllegalStateException("boom"); });
        check(r.result() == Result.REFUSED && "75".equals(coins(stores, id)), "sell: a throwing callback is a refusal");
        check(changes.size() == 2, "refusals do not tell the hook");

        // refusals before the callback
        ran[0] = 0;
        Outcome few = api.buy(me, 76, () -> { ran[0]++; return true; });
        check(few.result() == Result.INSUFFICIENT && few.coins() == 75 && ran[0] == 0, "more than held: INSUFFICIENT, callback not run");
        for (long bad : new long[] {0, -1, Long.MIN_VALUE}) {
            check(api.buy(me, bad, () -> { ran[0]++; return true; }).result() == Result.INVALID_AMOUNT
                    && api.sell(me, bad, () -> { ran[0]++; return true; }).result() == Result.INVALID_AMOUNT && ran[0] == 0, "price " + bad + " is INVALID_AMOUNT");
        }
        stores.of(id).values.put("coins", Long.toString(Long.MAX_VALUE - 3));
        check(api.sell(me, 4, () -> { ran[0]++; return true; }).result() == Result.OVER_CAP && ran[0] == 0
                && Long.toString(Long.MAX_VALUE - 3).equals(coins(stores, id)), "a sale that would overflow: OVER_CAP before the callback");
        check(api.sell(me, 3, () -> true).ok() && Long.toString(Long.MAX_VALUE).equals(coins(stores, id)), "exactly to the cap is fine");

        for (String junk : new String[] {"abc", "-4", "1e3", "", "9999999999999999999999"}) {
            stores.of(id).values.put("coins", junk);
            int writes = stores.of(id).writes;
            check(api.balance(me).result() == Result.UNREADABLE && api.buy(me, 1, () -> { ran[0]++; return true; }).result() == Result.UNREADABLE
                    && api.sell(me, 1, () -> { ran[0]++; return true; }).result() == Result.UNREADABLE && ran[0] == 0
                    && junk.equals(coins(stores, id)) && stores.of(id).writes == writes, "unreadable record '" + junk + "' is kept and never written");
        }

        // disk failures
        stores.of(id).values.put("coins", "50");
        stores.of(id).failWriteIn = 1;
        check(api.buy(me, 10, () -> { ran[0]++; return true; }).result() == Result.WRITE_FAILED && ran[0] == 0 && "50".equals(coins(stores, id)),
                "a failed save: WRITE_FAILED, callback not run, purse unchanged");
        stores.of(id).failWriteIn = 2;     // the first write goes through, the restore after a refusal fails
        Outcome stuck = api.buy(me, 10, () -> false);
        check(stuck.result() == Result.WRITE_FAILED && stuck.coins() == -1, "a failed restore is reported as WRITE_FAILED, not hidden");
        stores.of(id).values.put("coins", "50");
        stores.of(id).unreadable = true;
        check(api.balance(me).result() == Result.UNREADABLE, "a store that cannot be read at all: UNREADABLE");
        stores.of(id).unreadable = false;

        // a failing hook does not lose a saved change
        EconomyApi loud = service(stores, Receipts.NONE, u -> { throw new IllegalStateException("boom"); }, log);
        check(loud.sell(me, 1, () -> true).ok() && "51".equals(coins(stores, id)), "a failing hook does not lose the saved change");

        // transfer
        UUID other = UUID.randomUUID();
        check(api.transfer(me, other, 5).result() == Result.PAYEE_UNAVAILABLE && stores.of(other).values.isEmpty(), "transfer to a player with no purse: refused, none created");
        stores.of(other).values.put("coins", "9");
        Outcome t = api.transfer(me, other, 20);
        check(t.ok() && t.coins() == 31 && "31".equals(coins(stores, id)) && "29".equals(coins(stores, other)), "transfer 20: 51 -> 31, 9 -> 29");
        check(api.transfer(me, id, 1).result() == Result.SELF && api.transfer(me, other, 0).result() == Result.INVALID_AMOUNT
                && api.transfer(me, other, 32).result() == Result.INSUFFICIENT && "31".equals(coins(stores, id)), "self, zero and too much refused");
        stores.of(other).values.put("coins", Long.toString(Long.MAX_VALUE - 1));
        check(api.transfer(me, other, 2).result() == Result.OVER_CAP && "31".equals(coins(stores, id)), "a payee who cannot hold it: OVER_CAP");
        stores.of(other).values.put("coins", "junk");
        check(api.transfer(me, other, 2).result() == Result.PAYEE_UNAVAILABLE && "junk".equals(coins(stores, other)), "an unreadable payee is kept");
        stores.of(other).values.put("coins", "9");
        stores.of(other).failWriteIn = 1;
        check(api.transfer(me, other, 2).result() == Result.WRITE_FAILED && "31".equals(coins(stores, id)) && "9".equals(coins(stores, other)),
                "a failed credit puts the payer back");
        UUID third = UUID.randomUUID();
        stores.of(third).values.put("coins", "7");
        api.buy(me, 1, () -> true);
        check("7".equals(coins(stores, third)), "other players are untouched");

        if (failures > 0) {
            System.out.println(failures + " failure(s)");
            System.exit(1);
        }
        System.out.println("EconomyApiTest: PASS");
    }
}
