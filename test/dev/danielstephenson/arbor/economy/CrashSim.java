package dev.danielstephenson.arbor.economy;

import dev.danielstephenson.arbor.api.ArborMod;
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
import dev.danielstephenson.arbor.api.ModLogger;
import dev.danielstephenson.arbor.api.Player;
import dev.danielstephenson.arbor.api.PlayerSave;
import dev.danielstephenson.arbor.api.VirtualBlock;
import dev.danielstephenson.arbor.api.VirtualBlockUse;
import dev.danielstephenson.arbor.api.Hand;
import dev.danielstephenson.arbor.fakes.Fakes;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.function.Supplier;

/**
 * A server with two stores that fail apart: arbor's side files (written at once) and the player's own file (written
 * only when the game saves the player: {@link #save}). {@link #crash} drops everything that was only in memory.
 * One player, one coin stack in the main hand. Built to run the same script against the released economy and the new one.
 */
final class CrashSim {
    final UUID id = UUID.randomUUID();
    final Supplier<ArborMod> mod;
    final boolean gameHasPlayerSave;
    boolean flushWorks = true;
    /** An Arbor before 0.9.0: ModContext has no playerSave, calling it throws NoSuchMethodError. */
    boolean arborWithoutPlayerSave;

    // disk
    Fakes.Mem purseFile = new Fakes.Mem();
    int fileInv;
    TreeSet<String> fileTags = new TreeSet<>();
    // memory
    boolean online;
    int liveInv;
    TreeSet<String> liveTags = new TreeSet<>();
    final Map<String, CommandHandler> commands = new HashMap<>();
    Consumer<Player> onJoin;
    int starterItems;
    final java.util.List<String> log = new java.util.ArrayList<>();
    /** When set, runs inside give() (after the coins are handed over), e.g. to make the game throw. */
    Runnable duringGive;
    boolean giveThrows;
    /** The Coin Vault's click handler, captured when the mod registers its virtual block. */
    Consumer<VirtualBlockUse> vaultHandler;
    /** A second player who is never online (payments to an offline player): their purse file. */
    final UUID payeeId = UUID.randomUUID();
    Fakes.Mem payeeFile = new Fakes.Mem();

    CrashSim(Supplier<ArborMod> mod, boolean gameHasPlayerSave) {
        this.mod = mod;
        this.gameHasPlayerSave = gameHasPlayerSave;
    }

    // ---- the game's side
    void save() {
        if (online) {
            fileInv = liveInv;
            fileTags = new TreeSet<>(liveTags);
        }
    }

    /** Process killed: memory gone, disk as it is. */
    void crash() {
        online = false;
        commands.clear();
        onJoin = null;
    }

    /** A normal quit or stop: the game saves the player, then the server forgets them. */
    void leave() {
        save();
        online = false;
    }

    void start() {
        commands.clear();
        ModConfig cfg = Fakes.proxy(ModConfig.class, Map.of("get", a -> a[1], "getInt", a -> a[1], "getBoolean", a -> a[1]));
        ItemHandle coin = Fakes.proxy(ItemHandle.class, Map.of("give", a -> {
            if (!online) {
                throw new IllegalStateException("player is not online");
            }
            if (giveThrows) {
                throw new IllegalStateException("game error while giving");    // before any item moved
            }
            liveInv += (Integer) a[1];
            if (duringGive != null) {
                duringGive.run();
            }
            return true;
        }));
        VirtualBlock vb = Fakes.proxy(VirtualBlock.class, Map.of("onUse", a -> { vaultHandler = cast(a[0]); return null; }));
        Content content = Fakes.proxy(Content.class, Map.of("item", a -> coin, "virtualBlock", a -> vb));
        Commands cmds = Fakes.proxy(Commands.class, Map.of(
                "command", a -> builder((String) a[0]),
                "register", a -> { commands.put((String) a[0], (CommandHandler) a[1]); return null; }));
        Events events = Fakes.proxy(Events.class, Map.of("onPlayerJoin", a -> { onJoin = cast(a[0]); return null; }));
        ModLogger logger = Fakes.proxy(ModLogger.class, Map.of("info", a -> { log.add((String) a[0]); return null; }));
        Map<String, Fakes.Handler> h = new HashMap<>();
        h.put("config", a -> cfg);
        h.put("content", a -> content);
        h.put("commands", a -> cmds);
        h.put("events", a -> events);
        h.put("logger", a -> logger);
        h.put("playerData", a -> payeeId.equals(a[0]) ? payeeFile : purseFile);
        if (arborWithoutPlayerSave) {
            h.put("playerSave", a -> { throw new NoSuchMethodError("ModContext.playerSave"); });
        } else if (gameHasPlayerSave) {
            h.put("playerSave", a -> new SimSave());
        }
        mod.get().onLoad(Fakes.proxy(ModContext.class, h));
    }

    @SuppressWarnings("unchecked")
    private static <T> Consumer<T> cast(Object o) {
        return (Consumer<T>) o;
    }

    private CommandBuilder builder(String name) {
        Map<String, Fakes.Handler> h = new HashMap<>();
        CommandBuilder[] self = new CommandBuilder[1];
        h.put("argument", a -> self[0]);
        h.put("optionalArgument", a -> self[0]);
        h.put("executes", a -> { commands.put(name, (CommandHandler) a[0]); return self[0]; });
        self[0] = Fakes.proxy(CommandBuilder.class, h);
        return self[0];
    }

    /** The player's own saved data in memory: scoreboard tags in the real game. */
    final class SimSave implements PlayerSave {
        @Override public boolean supported() { return true; }
        @Override public Optional<String> get(String key) {
            return liveTags.stream().filter(t -> t.startsWith("arbor:economy:" + key + ":")).map(t -> t.substring(("arbor:economy:" + key + ":").length())).findFirst();
        }
        @Override public void set(String key, String value) {
            if (!online) {
                throw new IllegalStateException("player is not online");
            }
            liveTags.removeIf(t -> t.startsWith("arbor:economy:" + key + ":"));
            liveTags.add("arbor:economy:" + key + ":" + value);
        }
        @Override public void remove(String key) { liveTags.removeIf(t -> t.startsWith("arbor:economy:" + key + ":")); }
        @Override public Set<String> keys() { return Set.of(); }
        @Override public boolean flush() {
            if (!flushWorks) {
                return false;
            }
            save();
            return true;
        }
    }

    Player player() {
        Map<String, Fakes.Handler> h = new HashMap<>();
        h.put("uuid", a -> id);
        h.put("name", a -> "Bob");
        h.put("heldItem", a -> {
            gone();
            return new ItemView("minecraft:gold_nugget", liveInv, Optional.of("economy:coin"));
        });
        h.put("shrinkHeld", a -> {
            gone();
            int took = Math.min((Integer) a[0], liveInv);
            liveInv -= took;
            return took;
        });
        h.put("give", a -> { gone(); starterItems++; return null; });
        return Fakes.proxy(Player.class, h);
    }

    private void gone() {
        if (!online) {
            throw new IllegalStateException("player is not online");
        }
    }

    // ---- scripts
    void join() {
        online = true;
        liveInv = fileInv;
        liveTags = new TreeSet<>(fileTags);
        onJoin.accept(player());
    }

    /** Runs a command; the exception, if the command lets one out, is swallowed like the dispatcher does. */
    String run(String cmd, Integer amount) {
        StringBuilder replies = new StringBuilder();
        CommandArgs ca = Fakes.proxy(CommandArgs.class, Map.of("has", a -> amount != null, "integer", a -> amount, "string", a -> ""));
        CommandSender s = Fakes.proxy(CommandSender.class, Map.of("player", a -> Optional.of(player()), "args", a -> ca, "name", a -> "Bob",
                "reply", a -> { replies.append((String) a[0]).append(' '); return null; }));
        try {
            commands.get(cmd).run(s);
        } catch (RuntimeException e) {
            replies.append("[exception ").append(e.getMessage()).append("]");
        }
        return replies.toString();
    }

    /** A right-click on a Coin Vault with the held coins (main hand, not sneaking). */
    void useVault() {
        VirtualBlockUse ev = Fakes.proxy(VirtualBlockUse.class, Map.of("player", a -> player(), "handType", a -> Hand.MAIN_HAND));
        try {
            vaultHandler.accept(ev);
        } catch (RuntimeException e) {
            log.add("[vault exception " + e.getMessage() + "]");
        }
    }

    /** /pay the offline payee {@code amount} coins. */
    String pay(int amount) {
        StringBuilder replies = new StringBuilder();
        Player to = Fakes.proxy(Player.class, Map.of("uuid", a -> payeeId, "name", a -> "Alice"));
        CommandArgs ca = Fakes.proxy(CommandArgs.class, Map.of("has", a -> true, "integer", a -> amount, "player", a -> to));
        CommandSender s = Fakes.proxy(CommandSender.class, Map.of("player", a -> Optional.of(player()), "args", a -> ca, "name", a -> "Bob",
                "reply", a -> { replies.append((String) a[0]).append(' '); return null; }));
        try {
            commands.get("pay").run(s);
        } catch (RuntimeException e) {
            replies.append("[exception ").append(e.getMessage()).append("]");
        }
        return replies.toString();
    }

    long purse() {
        return Long.parseLong(purseFile.values.get("coins"));
    }

    /** The disk-and-memory state as a table row. */
    String state() {
        return "purse " + purseFile.values.get("coins") + ", hand " + liveInv + " (file hand " + fileInv + ", tags " + fileTags + ")";
    }

    /** A copy of every store that survives a crash, for "restore an older world backup". */
    record Backup(int inv, TreeSet<String> tags, TreeMap<String, String> purse) { }

    Backup backupPlayerFile() {
        return new Backup(fileInv, new TreeSet<>(fileTags), new TreeMap<>(purseFile.values));
    }

    void restorePlayerFile(Backup b) {
        fileInv = b.inv();
        fileTags = new TreeSet<>(b.tags());
    }

    void restoreSideFiles(Backup b) {
        purseFile.values.clear();
        purseFile.values.putAll(b.purse());
    }
}
