package dev.danielstephenson.arbor.economy;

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
import dev.danielstephenson.arbor.api.RecipeSpec;
import dev.danielstephenson.arbor.api.ScreenEvents;
import dev.danielstephenson.arbor.api.ScreenSession;
import dev.danielstephenson.arbor.api.Text;
import dev.danielstephenson.arbor.api.Ui;
import dev.danielstephenson.arbor.api.VirtualBlockSpec;
import dev.danielstephenson.arbor.api.VirtualBlockUse;
import dev.danielstephenson.arbor.economy.api.EconomyApi;
import dev.danielstephenson.arbor.api.UiScreen;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Consumer;

/**
 * A port of the Spigot plugin Medieval Economy (Dans-Plugins): a coin purse (a number kept in arbor
 * per-player data) and a physical coin (a virtual item: a vanilla gold nugget with a name, lore and
 * {@code arbor_id} data, so without this mod it is an ordinary named nugget and the world still loads).
 *
 * <p>{@code /balance}, {@code /deposit [amount]} (coins you hold in your main hand into the purse),
 * {@code /withdraw <amount>} (purse into coin items), {@code /pay <player> <amount>}, {@code /bank} (one
 * screen for all of it, with a chat fallback), {@code /econ help|createcurrency}. New players get a starter
 * kit and an empty purse once. The balance shows in a sidebar line (config {@code balance-sidebar}).
 *
 * <p>The <b>coin vault</b> is a virtual block (Arbor 0.8.0): a gold block in the world plus an Arbor identity record.
 * Right-click it with coins in your main hand to deposit them, with anything else to open the bank screen. Breaking it
 * drops the vault item. Without the mod it is an ordinary gold block.
 */
public final class Economy implements ArborMod {
    static final String COIN_ID = "economy:coin";
    static final String VAULT_ID = "economy:vault";

    private ModLogger log;
    private ModContext ctx;
    private ItemHandle coin;
    private ItemHandle vaultItem;
    private int maxWithdraw;
    private boolean sidebar;
    private boolean flushPlayerSave;

    @Override
    public String id() {
        return "economy";
    }

    @Override
    public void onLoad(ModContext context) {
        ctx = context;
        log = context.logger();
        ModConfig cfg = context.config();
        String standIn = cfg.get("coin-stand-in", "minecraft:gold_nugget");
        ItemSpec spec = ItemSpec.stand(standIn)
                .name(cfg.get("coin-name", "Gold Coin"))
                // a vanilla model by default: renders without any resource pack
                .model(cfg.get("coin-model", "minecraft:gold_nugget"))
                .lore(cfg.get("coin-lore-1", "The currency of the Continent."),
                        cfg.get("coin-lore-2", "Best kept in a coinpurse."),
                        cfg.get("coin-lore-3", "useful commands: /balance /deposit /withdraw /pay /bank"));
        coin = context.content().item(COIN_ID, spec);
        defineVault(context, cfg);
        maxWithdraw = Math.max(1, cfg.getInt("max-withdraw", 2304));
        sidebar = cfg.getBoolean("balance-sidebar", true);
        // write the player's own file right after a purse change (one small file write); the receipts keep the purse right without it
        flushPlayerSave = cfg.getBoolean("flush-player-save", true);
        int starterCoins = Math.max(0, cfg.getInt("starter-coins", 50));
        int starterBread = Math.max(0, cfg.getInt("starter-bread", 10));
        boolean starterBook = cfg.getBoolean("starter-book", true);

        context.events().onPlayerJoin(p -> {
            Purse purse = new Purse(context.playerData(p.uuid()));
            if (purse.exists()) {
                reconcile(p);   // a crash since the last save: the player's file decides
                refreshSidebar(p);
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
            p.sendMessage("You lay a hand at your side to reassure yourself your coinpurse is still there. (commands: /balance, /deposit, /withdraw, /pay, /bank)");
            reconcile(p);
            refreshSidebar(p);
            log.info("new player " + p.name() + ": purse created, starter kit given (" + starterCoins + " coins)");
        });

        context.services().provide(EconomyApi.class, new EconomyService(this::ledger, context::playerData, context.server()::player,
                id -> context.server().player(id).ifPresent(this::refreshSidebar), log));
        context.commands().register("balance", s -> withPlayer(s, p -> balance(s, p)));
        context.commands().command("deposit").optionalArgument("amount", ArgType.INTEGER)
                .executes(s -> withPlayer(s, p -> deposit(p, optionalAmount(s), out(s))));
        context.commands().command("withdraw").optionalArgument("amount", ArgType.INTEGER)
                .executes(s -> withPlayer(s, p -> {
                    if (!s.args().has("amount")) {
                        say(s, "Usage: /withdraw <amount> - turn coins from your coinpurse into coin items.");
                        return;
                    }
                    withdraw(p, s.args().integer("amount"), out(s));
                }));
        context.commands().command("pay").optionalArgument("player", ArgType.PLAYER)
                .optionalArgument("amount", ArgType.INTEGER)
                .executes(s -> withPlayer(s, p -> {
                    if (!s.args().has("player") || !s.args().has("amount")) {
                        say(s, "Usage: /pay <player> <amount> - give coins from your coinpurse to another player.");
                        return;
                    }
                    Player to = s.args().player("player");
                    pay(p, to.uuid(), to.name(), s.args().integer("amount"), out(s));
                }));
        context.commands().register("bank", s -> withPlayer(s, this::openBank));
        context.commands().command("econ").optionalArgument("subcommand", ArgType.WORD)
                .optionalArgument("amount", ArgType.INTEGER).executes(s -> econ(s));
        log.info("loaded: /balance, /deposit, /withdraw, /econ (game " + context.gameVersion() + ")");
        log.info("loaded: /pay, /bank");
    }

    // ---- the coin vault (a virtual block) ----

    private void defineVault(ModContext context, ModConfig cfg) {
        vaultItem = context.content().item(VAULT_ID, ItemSpec.stand("minecraft:gold_block").name("Coin Vault")
                .lore("Right-click with coins in your hand to deposit them.", "Right-click with an empty hand to open the bank."));
        // costs at least the stand-in (a gold block is 9 ingots): breaking a vault never yields more gold than it cost
        context.content().recipe(VAULT_ID, RecipeSpec.shapeless(VAULT_ID, 1, "minecraft:gold_block", "minecraft:chest"));
        context.content().virtualBlock(VAULT_ID, VirtualBlockSpec.stand("minecraft:gold_block").name("Coin Vault").item(VAULT_ID)
                        .dropInCreative(cfg.getBoolean("vault-drop-in-creative", false)))
                .onUse(this::useVault);
        log.info("loaded: coin vault (virtual block " + VAULT_ID + ", recipe " + VAULT_ID + ")");
    }

    /** A click on a vault: coins in the main hand are deposited, anything else opens the bank. Sneak-click builds against it. */
    private void useVault(VirtualBlockUse ev) {
        Player p = ev.player();
        if (p.sneaking()) {
            return;
        }
        ev.cancel();   // no vanilla use, and no placing a block against it
        if (ev.handType() != dev.danielstephenson.arbor.api.Hand.MAIN_HAND) {
            return;
        }
        ItemView held = p.heldItem();
        if (!held.isEmpty() && held.arborId().filter(COIN_ID::equals).isPresent()) {
            log.info(p.name() + " used the coin vault with coins in hand");
            deposit(p, null, m -> {
                p.sendActionBar(m);
                log.info("vault reply to " + p.name() + ": " + m);
            });
        } else {
            log.info(p.name() + " used the coin vault");
            openBank(p);
        }
    }

    // ---- the ledger: every purse change and read goes through it (see Ledger) ----

    private Ledger ledger(Player p) {
        Receipts receipts;
        try {
            receipts = new Receipts.InSave(ctx.playerSave(p));
        } catch (LinkageError | UnsupportedOperationException e) {
            receipts = Receipts.NONE;      // an Arbor before 0.9.0: the plain behaviour
        }
        return new Ledger(new Purse(ctx.playerData(p.uuid())), receipts, log, p.name(), flushPlayerSave);
    }

    /** The balance of an online player, after bringing purse and receipt in step. Throws if the record is unreadable. */
    private long balanceOf(Player p) {
        return ledger(p).balance();
    }

    private void reconcile(Player p) {
        try {
            ledger(p).balance();
        } catch (RuntimeException e) {
            log.info("purse of " + p.name() + " left as it is at join: " + e.getMessage());
        }
    }

    // ---- replies ----

    /** Replies and writes the same line to the server log (the real-server check reads the log). */
    private void say(CommandSender sender, String message) {
        sender.reply(message);
        log.info("reply to " + sender.name() + ": " + message);
    }

    private Consumer<String> out(CommandSender sender) {
        return m -> say(sender, m);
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

    private Integer optionalAmount(CommandSender s) {
        return s.args().has("amount") ? s.args().integer("amount") : null;
    }

    // ---- balance in view ----

    /** The player's balance line in a sidebar only they see; "?" if the record is unreadable. */
    private void refreshSidebar(Player p) {
        if (!sidebar) {
            return;
        }
        String line;
        try {
            line = Money.format(balanceOf(p));
        } catch (IllegalStateException e) {
            line = "?";
        }
        try {
            p.sidebar().title("Coinpurse").lines(line);
        } catch (RuntimeException e) {
            log.info("sidebar for " + p.name() + " not shown: " + e.getMessage());
            return;
        }
        log.info("sidebar for " + p.name() + ": " + line);
    }

    private void balance(CommandSender sender, Player p) {
        try {
            long coins = balanceOf(p);
            say(sender, "You have " + Money.format(coins) + " in your coinpurse.");
            p.sendMessage(Text.literal("[Open the bank]").color("gold").runCommand("/bank")
                    .hover("Deposit, withdraw and pay with buttons"));
        } catch (IllegalStateException e) {
            unreadable(out(sender), p, e);
        }
    }

    // ---- the money operations (shared by the commands and the bank screen) ----

    private void deposit(Player p, Integer requested, Consumer<String> reply) {
        Ledger purse = ledger(p);
        ItemView held = p.heldItem();
        if (held.isEmpty() || held.arborId().filter(COIN_ID::equals).isEmpty()) {
            reply.accept("Hold the coins you want to deposit in your main hand. (Only real coins count.)");
            return;
        }
        int amount = requested != null ? requested : held.count();
        if (amount < 1) {
            reply.accept("The amount must be a positive number.");
            return;
        }
        if (amount > held.count()) {
            reply.accept("You are holding only " + Money.format(held.count()) + " in your main hand.");
            return;
        }
        long before;
        try {
            before = purse.balance();
        } catch (IllegalStateException e) {
            unreadable(reply, p, e);
            return;
        }
        long after;
        try {
            after = Math.addExact(before, amount);
        } catch (ArithmeticException e) {
            reply.accept("Your coinpurse cannot hold that many coins.");
            return;
        }
        boolean done;
        try {
            // purse + receipt + hand change in this one call (one tick); undone together if the hand cannot give the coins up
            done = purse.commit(after, true, () -> {
                int taken = p.shrinkHeld(amount);   // only the main-hand stack, which was checked to be real coins
                if (taken != amount) {
                    if (taken > 0) {
                        coin.give(p, taken);        // hand back what was taken
                    }
                    return false;
                }
                return true;
            });
        } catch (RuntimeException e) {
            reply.accept("Could not take the coins from you; nothing was changed.");
            log.info("deposit of " + amount + " by " + p.name() + " failed, purse restored: " + e);
            return;
        }
        if (!done) {
            reply.accept("Could not take the coins from your hand; nothing was changed.");
            log.info("deposit of " + amount + " by " + p.name() + " refused: could not take coins from the held stack");
            return;
        }
        reply.accept("Deposited " + Money.format(amount) + ". You now have " + Money.format(after) + " in your coinpurse.");
        log.info(p.name() + " deposited " + amount + " (purse " + before + " -> " + after + ")");
        refreshSidebar(p);
    }

    private void withdraw(Player p, int amount, Consumer<String> reply) {
        if (amount < 1) {
            reply.accept("The amount must be a positive number.");
            return;
        }
        if (amount > maxWithdraw) {
            reply.accept("You can withdraw at most " + Money.format(maxWithdraw) + " at a time.");
            return;
        }
        Ledger purse = ledger(p);
        long before;
        try {
            before = purse.balance();
        } catch (IllegalStateException e) {
            unreadable(reply, p, e);
            return;
        }
        if (before < amount) {
            reply.accept("You cannot withdraw " + Money.format(amount) + ": your coinpurse holds only " + Money.format(before)
                    + ". Coins you carry can be added with /deposit.");
            return;
        }
        boolean done;
        try {
            done = purse.commit(before - amount, true, () -> coin.give(p, amount));   // debit + receipt + coins in one call (one tick)
        } catch (RuntimeException e) {
            reply.accept("Could not make the coins; nothing was changed.");
            log.info("withdraw of " + amount + " by " + p.name() + " failed, purse restored: " + e);
            return;
        }
        if (!done) {
            reply.accept("Could not make the coins; nothing was changed.");
            log.info("withdraw of " + amount + " by " + p.name() + " refused: the coin item could not be given");
            return;
        }
        reply.accept("Withdrew " + Money.format(amount) + ". " + Money.format(before - amount) + " left in your coinpurse."
                + " (What does not fit in your inventory drops at your feet.)");
        log.info(p.name() + " withdrew " + amount + " (purse " + before + " -> " + (before - amount) + ")");
        refreshSidebar(p);
    }

    /** Resolves a typed name to a player who has joined this server: online first, then the user cache. */
    private Optional<UUID> resolve(String name) {
        Optional<Player> online = ctx.server().player(name);
        return online.isPresent() ? Optional.of(online.get().uuid()) : ctx.server().playerId(name);
    }

    private void pay(Player from, UUID toId, String toName, int amount, Consumer<String> reply) {
        if (amount < 1) {
            reply.accept("The amount must be a positive number.");
            return;
        }
        if (toId.equals(from.uuid())) {
            reply.accept("You cannot pay yourself.");
            return;
        }
        Ledger payer = ledger(from);
        Purse payee = new Purse(ctx.playerData(toId));
        if (!payee.exists()) {
            reply.accept(toName + " has no coinpurse yet (they have not joined since this server got the economy mod).");
            return;
        }
        long payerBefore;
        long payeeBefore;
        try {
            payerBefore = payer.balance();
        } catch (IllegalStateException e) {
            unreadable(reply, from, e);
            return;
        }
        try {
            // an online payee is reconciled first (their purse may be ahead of or behind their saved player)
            payeeBefore = ctx.server().player(toId).map(this::balanceOf).orElseGet(payee::balance);
        } catch (IllegalStateException e) {
            reply.accept(toName + "'s coinpurse record could not be read, so nothing was changed. Ask an admin.");
            log.info("purse of " + toName + " is unreadable, left as it is: " + e.getMessage());
            return;
        }
        if (payerBefore < amount) {
            reply.accept("You cannot pay " + Money.format(amount) + ": your coinpurse holds only "
                    + Money.format(payerBefore) + ". Coins you carry can be added with /deposit.");
            return;
        }
        long payeeAfter;
        try {
            payeeAfter = Math.addExact(payeeBefore, amount);
        } catch (ArithmeticException e) {
            reply.accept(toName + "'s coinpurse cannot hold that many coins.");
            return;
        }
        // Debit first: a kill between the two writes loses the payment (small, never a duplicate). The debit is not
        // coupled to the payer's items, so a lost player save does not send it back; if the credit fails it is undone.
        // The credit is a plain write of the payee's coins: the ledger adopts it at their next read, on top of
        // whatever their saved player says (the delta rule), so it survives their lost save too.
        try {
            payer.commit(payerBefore - amount, false, () -> {
                payee.set(payeeAfter);
                return true;
            });
        } catch (RuntimeException e) {
            reply.accept("Could not pay " + toName + "; nothing was changed.");
            log.info("payment from " + from.name() + " to " + toName + " failed and was undone: " + e.getMessage());
            return;
        }
        reply.accept("You paid " + Money.format(amount) + " to " + toName + ". You have "
                + Money.format(payerBefore - amount) + " left.");
        log.info(from.name() + " paid " + amount + " to " + toName + " (purse " + payerBefore + " -> "
                + (payerBefore - amount) + ", theirs " + payeeBefore + " -> " + payeeAfter + ")");
        refreshSidebar(from);
        ctx.server().player(toId).ifPresent(target -> {
            target.sendMessage(from.name() + " paid you " + Money.format(amount) + ". You now have "
                    + Money.format(payeeAfter) + " in your coinpurse.");
            target.sendActionBar("+" + Money.format(amount) + " from " + from.name());
            refreshSidebar(target);
        });
    }

    private void unreadable(Consumer<String> reply, Player p, IllegalStateException e) {
        reply.accept("Your coinpurse record could not be read, so nothing was changed. Ask an admin.");
        log.info("purse of " + p.name() + " is unreadable, left as it is: " + e.getMessage());
    }

    // ---- /bank ----

    private UiScreen bankScreen(Player p, String status, String who, String amount) {
        String balance;
        try {
            balance = Money.format(balanceOf(p));
        } catch (IllegalStateException e) {
            balance = "unreadable (ask an admin)";
        }
        return UiScreen.builder("Coinpurse")
                .root(Ui.column(
                        Ui.label("Balance: " + balance),
                        Ui.label(status.isEmpty() ? "Hold coins in your main hand to deposit them." : status),
                        Ui.row(Ui.button("deposit", "Deposit held"),
                                Ui.button("w1", "Withdraw 1"),
                                Ui.button("w10", "Withdraw 10"),
                                Ui.button("w64", "Withdraw 64")),
                        Ui.label("Pay a player:"),
                        Ui.row(Ui.textField("who", "Player name", who).width(110),
                                Ui.textField("amount", "Coins", amount).width(60),
                                Ui.button("pay", "Pay")),
                        Ui.button("close", "Close")))
                .build();
    }

    /** Opens the bank screen; a player without Arbor gets the same information in chat. */
    private void openBank(Player p) {
        ScreenEvents events = new ScreenEvents() {
            @Override
            public void onSubmit(ScreenSession screen, String buttonId, Map<String, String> fields) {
                String who = fields.getOrDefault("who", "").trim();
                String amount = fields.getOrDefault("amount", "").trim();
                String[] status = {""};
                Consumer<String> reply = m -> {
                    status[0] = m;
                    log.info("screen reply to " + p.name() + ": " + m);
                };
                switch (buttonId) {
                    case "deposit" -> deposit(p, null, reply);
                    case "w1" -> withdraw(p, 1, reply);
                    case "w10" -> withdraw(p, 10, reply);
                    case "w64" -> withdraw(p, 64, reply);
                    case "pay" -> payFromScreen(p, who, amount, reply);
                    case "close" -> {
                        screen.close();
                        return;
                    }
                    default -> {
                        return;
                    }
                }
                boolean paid = buttonId.equals("pay") && status[0].startsWith("You paid");
                screen.replace(bankScreen(p, status[0], paid ? "" : who, paid ? "" : amount));
            }
        };
        ScreenSession session;
        try {
            session = p.openScreen(bankScreen(p, "", "", ""), events);
        } catch (UnsupportedOperationException | IllegalArgumentException e) {
            log.info(p.name() + " has no bank screen (" + e.getMessage() + "), chat fallback");
            bankChat(p);
            return;
        }
        if (session.isOpen()) {
            log.info(p.name() + " opened the bank screen");
        } else {
            log.info(p.name() + " has no bank screen (" + session.status() + "), chat fallback");
            bankChat(p);
        }
    }

    private void payFromScreen(Player p, String who, String amountText, Consumer<String> reply) {
        if (who.isEmpty()) {
            reply.accept("Type the name of the player to pay.");
            return;
        }
        if (amountText.isEmpty()) {
            reply.accept("Type how many coins to pay in the Coins box.");
            return;
        }
        int amount;
        try {
            amount = Integer.parseInt(amountText);
        } catch (NumberFormatException e) {
            reply.accept("'" + amountText + "' is not a whole number of coins. Use digits only, like 25.");
            return;
        }
        Optional<UUID> id = resolve(who);
        if (id.isEmpty()) {
            reply.accept("No player named '" + who + "' has joined this server.");
            return;
        }
        pay(p, id.get(), ctx.server().player(id.get()).map(Player::name).orElse(who), amount, reply);
    }

    /** What the bank offers, as clickable chat, for clients without the server screens. */
    private void bankChat(Player p) {
        String balance;
        try {
            balance = Money.format(balanceOf(p));
        } catch (IllegalStateException e) {
            balance = "an unreadable amount (ask an admin)";
        }
        p.sendMessage("Your coinpurse holds " + balance + ".");
        p.sendMessage(Text.literal("[Deposit held coins] ").color("green").runCommand("/deposit")
                .append(Text.literal("[Withdraw 10] ").color("gold").runCommand("/withdraw 10"))
                .append(Text.literal("[Pay...]").color("aqua").suggestCommand("/pay "))
                .hover("Click to run or fill in the command"));
    }

    // ---- /econ ----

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
                say(sender, "The amount must be a positive number.");
                return;
            }
            if (amount > maxWithdraw) {
                say(sender, "You can create at most " + Money.format(maxWithdraw) + " at a time.");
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
        } else if (sub.equalsIgnoreCase("vault")) {
            if (!sender.hasPermission(2)) {
                say(sender, "You need to be an operator (level 2) to use /econ vault.");
                return;
            }
            withPlayer(sender, p -> {
                vaultItem.give(p, 1);
                say(sender, "Coin Vault given. Place it, then right-click it.");
            });
        } else {
            say(sender, "Unknown /econ subcommand: '" + sub + "'. Try /econ help.");
            for (String line : helpLines(sender.hasPermission(2))) {
                say(sender, line);
            }
        }
    }

    static List<String> helpLines(boolean admin) {
        List<String> lines = new ArrayList<>();
        lines.add("/econ help - Show a helpful list of commands.");
        lines.add("/balance - Display how many coins are in your coinpurse.");
        lines.add("/bank - Open the coinpurse screen: deposit, withdraw and pay with buttons.");
        lines.add("/deposit [amount] - Move coins you hold in your main hand into your coinpurse.");
        lines.add("/withdraw <amount> - Move coins from your coinpurse into your inventory.");
        lines.add("/pay <player> <amount> - Give coins from your coinpurse to another player.");
        if (admin) {
            lines.add("/econ createcurrency [amount] - Create coin items (operators).");
            lines.add("/econ vault - Get a Coin Vault block (operators; also craftable).");
        }
        return lines;
    }
}
