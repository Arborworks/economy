package dev.danielstephenson.arbor.economy;

import dev.danielstephenson.arbor.api.ArborMod;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.function.Consumer;
import java.util.function.Supplier;

/**
 * The crash window between the purse file (written at once) and the player's file (written at the game's next save):
 * every ordering of purse write, inventory change, player save and crash, run against the RELEASED economy
 * (loaded from -Dold.classes, a build of the last release) and the new one. Total coins = purse + hand must stay 120.
 */
public final class CrashTest {
    static int failures;
    static final int TOTAL = 120;

    static void check(boolean ok, String what) {
        System.out.println((ok ? "ok   " : "FAIL ") + what);
        if (!ok) {
            failures++;
        }
    }

    /** Child-first loader for the economy package, so the released classes live beside the new ones. */
    static final class OldLoader extends URLClassLoader {
        OldLoader(Path dir) throws Exception {
            super(new URL[] {dir.toUri().toURL()}, CrashTest.class.getClassLoader());
        }
        @Override protected Class<?> loadClass(String name, boolean resolve) throws ClassNotFoundException {
            if (name.startsWith("dev.danielstephenson.arbor.economy.") && !name.contains("Test") && !name.contains("Sim")) {
                synchronized (getClassLoadingLock(name)) {
                    Class<?> c = findLoadedClass(name);
                    if (c == null) {
                        c = findClass(name);
                    }
                    return c;
                }
            }
            return super.loadClass(name, resolve);
        }
    }

    static Supplier<ArborMod> oldMod() throws Exception {
        String dir = System.getProperty("old.classes");
        if (dir == null) {
            throw new IllegalStateException("run through scripts/unit-test.sh (needs -Dold.classes)");
        }
        OldLoader l = new OldLoader(Path.of(dir));
        Class<?> c = l.loadClass("dev.danielstephenson.arbor.economy.Economy");
        check(c.getClassLoader() == l, "the released Economy is loaded from its own classes");
        return () -> {
            try {
                return (ArborMod) c.getDeclaredConstructor().newInstance();
            } catch (ReflectiveOperationException e) {
                throw new IllegalStateException(e);
            }
        };
    }

    /** purse 100 as the released version wrote it ("coins" only), 20 coins in the hand, saved. */
    static void legacy(CrashSim s) {
        s.purseFile.values.put("coins", "100");
        s.fileInv = 20;
        s.start();
    }

    /** legacy + the player joined this version once and the game saved them. */
    static void stamped(CrashSim s) {
        legacy(s);
        s.join();
        s.save();
    }

    static String verdict(CrashSim s) {
        s.join();
        long total = s.purse() + s.liveInv;
        return total == TOTAL ? "ok" : total > TOTAL ? "DUP +" + (total - TOTAL) : "LOSS -" + (TOTAL - total);
    }

    record Case(String name, Consumer<CrashSim> script) { }

    static Map<String, Case> cases() {
        Map<String, Case> m = new LinkedHashMap<>();
        add(m, "deposit 20, crash before the player save", s -> { s.run("deposit", 20); s.crash(); s.start(); });
        add(m, "deposit 20, player save, crash", s -> { s.run("deposit", 20); s.save(); s.crash(); s.start(); });
        add(m, "withdraw 30, crash before the player save", s -> { s.run("withdraw", 30); s.crash(); s.start(); });
        add(m, "withdraw 30, player save, crash", s -> { s.run("withdraw", 30); s.save(); s.crash(); s.start(); });
        add(m, "deposit 20, save, withdraw 30, crash", s -> { s.run("deposit", 20); s.save(); s.run("withdraw", 30); s.crash(); s.start(); });
        add(m, "withdraw 30, save, deposit 10, crash", s -> { s.run("withdraw", 30); s.save(); s.run("deposit", 10); s.crash(); s.start(); });
        add(m, "withdraw 30, deposit 10, crash (two unsaved)", s -> { s.run("withdraw", 30); s.run("deposit", 10); s.crash(); s.start(); });
        add(m, "deposit, crash, join, withdraw, crash (double crash)", s -> {
            s.run("deposit", 20); s.crash(); s.start(); s.join(); s.run("withdraw", 30); s.crash(); s.start(); });
        add(m, "deposit, crash, join, crash, join (crash after recovery)", s -> {
            s.run("deposit", 20); s.crash(); s.start(); s.join(); s.crash(); s.start(); });
        add(m, "deposit, clean leave", s -> { s.run("deposit", 20); s.leave(); s.start(); });
        add(m, "withdraw, clean leave, join, deposit, clean leave", s -> {
            s.run("withdraw", 30); s.leave(); s.start(); s.join(); s.run("deposit", 10); s.leave(); s.start(); });
        return m;
    }

    static void add(Map<String, Case> m, String name, Consumer<CrashSim> script) {
        m.put(name, new Case(name, script));
    }

    static String run(Supplier<ArborMod> mod, boolean gamePlayerSave, boolean flush, boolean stampedBaseline, Case c) {
        CrashSim s = new CrashSim(mod, gamePlayerSave);
        s.flushWorks = flush;
        if (stampedBaseline) {
            stamped(s);
        } else {
            legacy(s);
            s.join();       // first join (the file is saved only if flush works)
        }
        c.script().accept(s);
        return verdict(s);
    }

    public static void main(String[] args) throws Exception {
        Supplier<ArborMod> released = oldMod();
        Supplier<ArborMod> current = Economy::new;
        Map<String, Case> cases = cases();
        System.out.println("== matrix: total coins must stay " + TOTAL + " (purse + hand), after the restart and a join");
        System.out.printf("%-62s | %-14s | %-14s | %-14s | %-14s%n", "case (stamped baseline)", "released", "new", "new, no flush", "new, game w/o");
        for (Case c : cases.values()) {
            String a = run(released, false, true, true, c);
            String b = run(current, true, true, true, c);
            String d = run(current, true, false, true, c);
            String e = run(current, false, true, true, c);
            System.out.printf("%-62s | %-14s | %-14s | %-14s | %-14s%n", c.name(), a, b, d, e);
            // 1. today's bug is reproduced (these ordering must break the released version)
            if (c.name().equals("deposit 20, crash before the player save")) {
                check(a.equals("DUP +20"), "released: deposit then crash duplicates the coins: " + a);
            }
            if (c.name().equals("withdraw 30, crash before the player save")) {
                check(a.equals("LOSS -30"), "released: withdraw then crash loses the coins: " + a);
            }
            if (c.name().startsWith("deposit 20, player") || c.name().startsWith("withdraw 30, player")) {
                check(a.equals("ok"), "released: a saved change is fine: " + c.name());
            }
            // 2. the new one conserves the coins in every ordering, with and without the forced flush
            check(b.equals("ok"), "new: " + c.name() + ": " + b);
            check(d.equals("ok"), "new without flush (stamped baseline): " + c.name() + ": " + d);
            // 3. a game that cannot keep the receipt behaves exactly like the released version
            check(e.equals(a), "game without PlayerSave behaves as the released version: " + c.name() + ": " + e + " vs " + a);
        }
        System.out.println("== same cases from a legacy baseline (purse file from the released version, first join then ops)");
        for (Case c : cases.values()) {
            String b = run(current, true, true, false, c);
            String d = run(current, true, false, false, c);
            check(b.equals("ok"), "new (legacy baseline, flush): " + c.name() + ": " + b);
            System.out.println("     legacy baseline, no flush: " + c.name() + ": " + d);
        }
        Scenarios.run(released, current);
        if (failures > 0) {
            System.out.println(failures + " failure(s)");
            System.exit(1);
        }
        System.out.println("CrashTest: PASS");
    }
}
