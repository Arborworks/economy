package dev.danielstephenson.arbor.medievaleconomy;

import dev.danielstephenson.arbor.api.ArborMod;
import dev.danielstephenson.arbor.api.ArgType;
import dev.danielstephenson.arbor.api.CommandSender;
import dev.danielstephenson.arbor.api.ItemHandle;
import dev.danielstephenson.arbor.api.ItemSpec;
import dev.danielstephenson.arbor.api.ItemView;
import dev.danielstephenson.arbor.api.ModConfig;
import dev.danielstephenson.arbor.api.ModContext;
import dev.danielstephenson.arbor.api.ModLogger;
import dev.danielstephenson.arbor.api.Player;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * A port of the Spigot plugin Medieval Economy (Dans-Plugins): a coin purse (a number kept in arbor
 * per-player data) and a physical coin (a virtual item: a vanilla gold nugget with a name, lore and
 * {@code arbor_id} data, so without this mod it is an ordinary named nugget and the world still loads).
 *
 * <p>{@code /balance}, {@code /deposit [amount]} (coins you hold in your main hand into the purse),
 * {@code /withdraw <amount>} (purse into coin items), {@code /econ help|createcurrency}. New players get a
 * starter kit and an empty purse once.
 */
public final class MedievalEconomy implements ArborMod {
    static final String COIN_ID = "medieval-economy:coin";

    private ModLogger log;
    private ItemHandle coin;
    private int maxWithdraw;

    @Override
    public String id() {
        return "medieval-economy";
    }

    @Override
    public void onLoad(ModContext context) {
        log = context.logger();
        ModConfig cfg = context.config();
        String standIn = cfg.get("coin-stand-in", "minecraft:gold_nugget");
        ItemSpec spec = ItemSpec.stand(standIn)
                .name(cfg.get("coin-name", "Gold Coin"))
                // a vanilla model by default: renders without any resource pack
                .model(cfg.get("coin-model", "minecraft:gold_nugget"))
                .lore(cfg.get("coin-lore-1", "The currency of the Continent."),
                        cfg.get("coin-lore-2", "Best kept in a coinpurse."),
                        cfg.get("coin-lore-3", "useful commands: /balance /deposit /withdraw"));
        coin = context.content().item(COIN_ID, spec);
        maxWithdraw = Math.max(1, cfg.getInt("max-withdraw", 2304));
        int starterCoins = Math.max(0, cfg.getInt("starter-coins", 50));
        int starterBread = Math.max(0, cfg.getInt("starter-bread", 10));
        boolean starterBook = cfg.getBoolean("starter-book", true);

        context.events().onPlayerJoin(p -> {
            Purse purse = new Purse(context.playerData(p.uuid()));
            if (purse.exists()) {
                return;
            }
            purse.create();   // first, so a crash after this never gives the kit twice
            p.sendMessage("You wake up and find that you have some gold coins, some food and an empty book on your person.");
            if (starterCoins > 0) {
                coin.give(p, starterCoins);
            }
            if (starterBread > 0) {
                p.give("minecraft:bread", starterBread);
            }
            if (starterBook) {
                p.give("minecraft:writable_book", 1);
            }
            p.sendMessage("You lay a hand at your side to reassure yourself your coinpurse is still there. (commands: /balance, /deposit, /withdraw)");
            log.info("new player " + p.name() + ": purse created, starter kit given (" + starterCoins + " coins)");
        });

        context.commands().register("balance", s -> withPlayer(s, p -> balance(context, s, p)));
        context.commands().command("deposit").optionalArgument("amount", ArgType.INTEGER)
                .executes(s -> withPlayer(s, p -> deposit(context, s, p)));
        context.commands().command("withdraw").argument("amount", ArgType.INTEGER)
                .executes(s -> withPlayer(s, p -> withdraw(context, s, p)));
        context.commands().command("econ").optionalArgument("subcommand", ArgType.WORD)
                .optionalArgument("amount", ArgType.INTEGER).executes(s -> econ(s));
        log.info("loaded: /balance, /deposit, /withdraw, /econ (game " + context.gameVersion() + ")");
    }

    /** Replies and writes the same line to the server log (the real-server check reads the log). */
    private void say(CommandSender sender, String message) {
        sender.reply(message);
        log.info("reply to " + sender.name() + ": " + message);
    }

    private interface PlayerAction {
        void run(Player player);
    }

    private void withPlayer(CommandSender sender, PlayerAction action) {
        Optional<Player> who = sender.player();
        if (who.isEmpty()) {
            say(sender, "Only players have a coinpurse.");
            return;
        }
        action.run(who.get());
    }

    private void balance(ModContext context, CommandSender sender, Player p) {
        try {
            long coins = new Purse(context.playerData(p.uuid())).balance();
            say(sender, "You have " + coins + " coins in your coinpurse.");
        } catch (IllegalStateException e) {
            unreadable(sender, p, e);
        }
    }

    private void deposit(ModContext context, CommandSender sender, Player p) {
        Purse purse = new Purse(context.playerData(p.uuid()));
        ItemView held = p.heldItem();
        if (held.isEmpty() || held.arborId().filter(COIN_ID::equals).isEmpty()) {
            say(sender, "Hold the coins you want to deposit in your main hand. (Only real coins count.)");
            return;
        }
        int amount = sender.args().has("amount") ? sender.args().integer("amount") : held.count();
        if (amount < 1) {
            say(sender, "Number must be positive!");
            return;
        }
        if (amount > held.count()) {
            say(sender, "You are holding only " + held.count() + " coins in your main hand.");
            return;
        }
        long before;
        try {
            before = purse.balance();
        } catch (IllegalStateException e) {
            unreadable(sender, p, e);
            return;
        }
        long after;
        try {
            after = Math.addExact(before, amount);
        } catch (ArithmeticException e) {
            say(sender, "Your coinpurse cannot hold that many coins.");
            return;
        }
        purse.set(after);                       // credit first: a crash never loses held coins...
        int taken = p.shrinkHeld(amount);       // only the main-hand stack, which was checked to be real coins
        if (taken != amount) {                  // ...and if the coins cannot all be taken, undo the credit
            purse.set(before);
            if (taken > 0) {
                coin.give(p, taken);            // hand back what was taken
            }
            say(sender, "Could not take the coins from your hand; nothing was changed.");
            log.info("deposit of " + amount + " by " + p.name() + " refused: could not take coins from the held stack");
            return;
        }
        say(sender, "Deposited " + amount + " coins. You now have " + after + " in your coinpurse.");
        log.info(p.name() + " deposited " + amount + " (purse " + before + " -> " + after + ")");
    }

    private void withdraw(ModContext context, CommandSender sender, Player p) {
        int amount = sender.args().integer("amount");
        if (amount < 1) {
            say(sender, "Number must be positive!");
            return;
        }
        if (amount > maxWithdraw) {
            say(sender, "You can withdraw at most " + maxWithdraw + " coins at a time.");
            return;
        }
        Purse purse = new Purse(context.playerData(p.uuid()));
        long before;
        try {
            before = purse.balance();
        } catch (IllegalStateException e) {
            unreadable(sender, p, e);
            return;
        }
        if (before < amount) {
            say(sender, "You don't have that many coins in your coinpurse (" + before + ").");
            return;
        }
        purse.set(before - amount);             // debit first: coins are never made twice
        if (!coin.give(p, amount)) {
            purse.set(before);
            say(sender, "Could not make the coins; nothing was changed.");
            log.info("withdraw of " + amount + " by " + p.name() + " refused: the coin item could not be given");
            return;
        }
        say(sender, "Withdrew " + amount + " coins. " + (before - amount) + " left in your coinpurse."
                + " (What does not fit in your inventory drops at your feet.)");
        log.info(p.name() + " withdrew " + amount + " (purse " + before + " -> " + (before - amount) + ")");
    }

    private void econ(CommandSender sender) {
        String sub = sender.args().has("subcommand") ? sender.args().string("subcommand") : "help";
        if (sub.equalsIgnoreCase("help")) {
            for (String line : helpLines(sender.hasPermission(2))) {
                say(sender, line);
            }
        } else if (sub.equalsIgnoreCase("createcurrency")) {
            if (!sender.hasPermission(2)) {
                say(sender, "You need to be an operator (level 2) to use /econ createcurrency.");
                return;
            }
            int amount = sender.args().has("amount") ? sender.args().integer("amount") : 1;
            if (amount < 1) {
                say(sender, "Number must be positive!");
                return;
            }
            if (amount > maxWithdraw) {
                say(sender, "You can create at most " + maxWithdraw + " coins at a time.");
                return;
            }
            withPlayer(sender, p -> {
                if (coin.give(p, amount)) {
                    say(sender, amount + " currency created.");
                    log.info(p.name() + " created " + amount + " coins with /econ createcurrency");
                } else {
                    say(sender, "Could not make the coins.");
                }
            });
        } else {
            say(sender, "Unknown /econ subcommand: '" + sub + "'.");
            for (String line : helpLines(sender.hasPermission(2))) {
                say(sender, line);
            }
        }
    }

    static List<String> helpLines(boolean admin) {
        List<String> lines = new ArrayList<>();
        lines.add("/econ help - Show a helpful list of commands.");
        lines.add("/balance - Display how many coins are in your coinpurse.");
        lines.add("/deposit [amount] - Move coins you hold in your main hand into your coinpurse.");
        lines.add("/withdraw <amount> - Move coins from your coinpurse into your inventory.");
        if (admin) {
            lines.add("/econ createcurrency [amount] - Create coin items (operators).");
        }
        return lines;
    }

    private void unreadable(CommandSender sender, Player p, IllegalStateException e) {
        say(sender, "Your coinpurse record could not be read, so nothing was changed. Ask an admin.");
        log.info("purse of " + p.name() + " is unreadable, left as it is: " + e.getMessage());
    }
}
