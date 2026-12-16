package dev.danielstephenson.arbor.economy;

import dev.danielstephenson.arbor.api.CommandArgs;
import dev.danielstephenson.arbor.api.CommandBuilder;
import dev.danielstephenson.arbor.api.CommandHandler;
import dev.danielstephenson.arbor.api.CommandSender;
import dev.danielstephenson.arbor.api.Commands;
import dev.danielstephenson.arbor.api.Content;
import dev.danielstephenson.arbor.api.Events;
import dev.danielstephenson.arbor.api.ItemHandle;
import dev.danielstephenson.arbor.api.ItemView;
import dev.danielstephenson.arbor.api.ModConfig;
import dev.danielstephenson.arbor.api.ModContext;
import dev.danielstephenson.arbor.api.Player;
import dev.danielstephenson.arbor.fakes.Fakes;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Consumer;

/** Plain checks (no game): the purse and the coins stay in step when a write fails or the game refuses. */
public final class EconomyTest {
    static int failures;
    static final Map<String, CommandHandler> commands = new HashMap<>();
    static Consumer<Player> onJoin;
    static final List<String> replies = new ArrayList<>();
    static final Fakes.Stores stores = new Fakes.Stores();
    static int coinsGiven;          // coin items the game was asked to hand out (success only)
    static boolean giveWorks = true;
    static int heldCoins;           // coins in the main hand
    static int shrinkTakes = -1;    // how many shrinkHeld really takes (-1: all asked)
    static int starterItems;

    static void check(boolean ok, String what) {
        System.out.println((ok ? "ok   " : "FAIL ") + what);
        if (!ok) {
            failures++;
        }
    }

    static CommandBuilder builder(String name) {
        Map<String, Fakes.Handler> h = new HashMap<>();
        CommandBuilder[] self = new CommandBuilder[1];
        h.put("argument", a -> self[0]);
        h.put("optionalArgument", a -> self[0]);
        h.put("literal", a -> self[0]);
        h.put("permission", a -> self[0]);
        h.put("executes", a -> { commands.put(name, (CommandHandler) a[0]); return self[0]; });
        self[0] = Fakes.proxy(CommandBuilder.class, h);
        return self[0];
    }

    static void load() {
        commands.clear();
        Commands cmds = Fakes.proxy(Commands.class, Map.of(
                "command", a -> builder((String) a[0]),
                "register", a -> { commands.put((String) a[0], (CommandHandler) a[1]); return null; }));
        ModConfig cfg = Fakes.proxy(ModConfig.class, Map.of("get", a -> a[1], "getInt", a -> a[1], "getBoolean", a -> a[1]));
        ItemHandle coin = Fakes.proxy(ItemHandle.class, Map.of("give", a -> {
            if (giveWorks) {
                coinsGiven += (Integer) a[1];
            }
            return giveWorks;
        }));
        Content content = Fakes.proxy(Content.class, Map.of("item", a -> coin));
        Events events = Fakes.proxy(Events.class, Map.of("onPlayerJoin", a -> { onJoin = cast(a[0]); return null; }));
        ModContext ctx = Fakes.proxy(ModContext.class, Map.of("config", a -> cfg, "content", a -> content, "commands", a -> cmds,
                "events", a -> events, "playerData", a -> stores.of((UUID) a[0])));
        new Economy().onLoad(ctx);
    }

    @SuppressWarnings("unchecked")
    static <T> Consumer<T> cast(Object o) {
        return (Consumer<T>) o;
    }

    static Player player(UUID id) {
        Map<String, Fakes.Handler> h = new HashMap<>();
        h.put("uuid", a -> id);
        h.put("name", a -> "Bob");
        h.put("heldItem", a -> new ItemView("minecraft:gold_nugget", heldCoins, Optional.of("economy:coin")));
        h.put("shrinkHeld", a -> {
            int want = (Integer) a[0];
            int took = shrinkTakes < 0 ? want : Math.min(shrinkTakes, want);
            heldCoins -= took;
            return took;
        });
        h.put("give", a -> { starterItems++; return true; });
        return Fakes.proxy(Player.class, h);
    }

    static void run(String cmd, Player p, Map<String, Object> args) {
        CommandArgs ca = Fakes.proxy(CommandArgs.class, Map.of("has", a -> args.containsKey((String) a[0]),
                "integer", a -> args.get((String) a[0]), "string", a -> args.get((String) a[0])));
        CommandSender s = Fakes.proxy(CommandSender.class, Map.of("player", a -> Optional.of(p), "args", a -> ca, "name", a -> "Bob",
                "reply", a -> { replies.add((String) a[0]); return null; }));
        commands.get(cmd).run(s);
    }

    static String purse(UUID id) {
        return stores.of(id).values.get("coins");
    }

    public static void main(String[] args) {
        UUID id = UUID.randomUUID();
        Player bob = player(id);
        load();
        onJoin.accept(bob);
        check("0".equals(purse(id)) && starterItems == 2 && coinsGiven == 50, "a new player gets an empty purse and the kit once: " + purse(id) + "/" + starterItems);
        onJoin.accept(bob);
        check(starterItems == 2 && coinsGiven == 50, "the kit is not given twice");
        stores.of(id).values.put("coins", "100");
        coinsGiven = 0;

        // withdraw: debit first, refund when the game refuses
        giveWorks = false;
        run("withdraw", bob, Map.of("amount", 30));
        check("100".equals(purse(id)) && coinsGiven == 0, "a refused give changes nothing: purse " + purse(id));
        giveWorks = true;
        run("withdraw", bob, Map.of("amount", 30));
        check("70".equals(purse(id)) && coinsGiven == 30, "withdraw 30: purse " + purse(id) + ", coins " + coinsGiven);
        // a failing purse write: no coins are made
        stores.of(id).failWriteIn = 1;
        try {
            run("withdraw", bob, Map.of("amount", 10));
        } catch (RuntimeException e) {
            // the command fails
        }
        check("70".equals(purse(id)) && coinsGiven == 30, "a failed purse write makes no coins: purse " + purse(id) + ", coins " + coinsGiven);
        for (int bad : new int[] {0, -5, Integer.MIN_VALUE, 5000, 71}) {
            run("withdraw", bob, Map.of("amount", bad));
        }
        check("70".equals(purse(id)) && coinsGiven == 30, "zero, negative, huge and too many change nothing");

        // deposit: credit first, undo when the hand cannot give the coins up
        heldCoins = 20;
        shrinkTakes = 5;
        run("deposit", bob, Map.of("amount", 20));
        check("70".equals(purse(id)) && heldCoins == 15 && coinsGiven == 35, "a partial take is undone and handed back: purse " + purse(id) + " held " + heldCoins + " given " + coinsGiven);
        shrinkTakes = -1;
        heldCoins = 20;
        run("deposit", bob, Map.of("amount", 20));
        check("90".equals(purse(id)) && heldCoins == 0, "deposit 20: purse " + purse(id));
        heldCoins = 10;
        run("deposit", bob, Map.of("amount", 11));
        run("deposit", bob, Map.of("amount", -3));
        check("90".equals(purse(id)) && heldCoins == 10, "more than held, or negative, changes nothing");
        stores.of(id).values.put("coins", Long.toString(Long.MAX_VALUE - 1));
        run("deposit", bob, Map.of("amount", 10));
        check(Long.toString(Long.MAX_VALUE - 1).equals(purse(id)) && heldCoins == 10, "a deposit that would overflow the purse is refused");
        // unreadable records are never overwritten
        for (String junk : new String[] {"abc", "-4", "1e3", "", "9999999999999999999999"}) {
            stores.of(id).values.put("coins", junk);
            heldCoins = 5;
            run("deposit", bob, Map.of("amount", 5));
            run("withdraw", bob, Map.of("amount", 1));
            check(junk.equals(purse(id)) && heldCoins == 5, "an unreadable purse '" + junk + "' is left as it is");
        }
        // a damaged store (cannot be read at all): no kit again, nothing changes
        stores.of(id).values.put("coins", "55");
        stores.of(id).unreadable = true;
        int kit = starterItems;
        try {
            onJoin.accept(bob);
        } catch (RuntimeException e) {
            // the join handler fails; nothing is created
        }
        stores.of(id).unreadable = false;
        check("55".equals(purse(id)) && starterItems == kit, "a purse file that cannot be read is not replaced and the kit is not given again");

        if (failures > 0) {
            System.out.println(failures + " failure(s)");
            System.exit(1);
        }
        System.out.println("EconomyTest: PASS");
    }
}
