package dev.danielstephenson.arbor.economy;

import dev.danielstephenson.arbor.api.ArborMod;
import java.util.function.Supplier;

/** Restores, upgrade, downgrade, a player who leaves mid-command, failures, lost receipts (see {@link CrashTest}). */
final class Scenarios {
    private Scenarios() { }

    static void check(boolean ok, String what) {
        CrashTest.check(ok, what);
    }

    static void run(Supplier<ArborMod> released, Supplier<ArborMod> current) {
        System.out.println("== restores, upgrade, downgrade, leaving, failures");
        restoreOlderWorld(released, current);
        upgrade(current);
        downgrade(released, current);
        leaving(current);
        failures(current);
        lostReceipt(current);
        externalEdit(current);
        unreadable(current);
        doubleCrashDuringRecovery(current);
        olderArbor(current);
    }

    static CrashSim fresh(Supplier<ArborMod> mod, boolean supported) {
        CrashSim s = new CrashSim(mod, supported);
        CrashTest.stamped(s);
        return s;
    }

    static void restoreOlderWorld(Supplier<ArborMod> released, Supplier<ArborMod> current) {
        for (boolean isNew : new boolean[] {false, true}) {
            Supplier<ArborMod> mod = isNew ? current : released;
            String who = isNew ? "new" : "released";
            // A: the world (player file) is restored to before the deposit, arbor-data is not
            CrashSim s = fresh(mod, isNew);
            CrashSim.Backup before = s.backupPlayerFile();
            s.run("deposit", 20); s.save(); s.leave(); s.restorePlayerFile(before); s.start();
            String v = CrashTest.verdict(s);
            System.out.println("     restore player file only, " + who + ": " + v);
            if (isNew) {
                check(v.equals("ok") && s.purse() == 100 && s.liveInv == 20, "restore an older world, side files kept: purse follows the player file: " + s.state());
            } else {
                check(v.startsWith("DUP"), "released: restored world duplicates coins: " + v);
            }
            // B: both restored together
            s = fresh(mod, isNew);
            before = s.backupPlayerFile();
            s.run("deposit", 20); s.save(); s.leave(); s.restorePlayerFile(before); s.restoreSideFiles(before); s.start();
            v = CrashTest.verdict(s);
            check(v.equals("ok"), who + ": world and side files restored together stay consistent: " + v);
            // C: only the side files are older than the player file
            s = fresh(mod, isNew);
            before = s.backupPlayerFile();
            s.run("deposit", 20); s.save(); s.leave(); s.restoreSideFiles(before); s.start();
            v = CrashTest.verdict(s);
            System.out.println("     restore side files only, " + who + ": " + v);
            check(isNew ? v.equals("ok") : v.startsWith("LOSS"), who + ": older purse file with newer player file: " + v);
        }
    }

    static void upgrade(Supplier<ArborMod> current) {
        // legacy purse (no ledger keys), file without receipt; first join with flush: protected from the first change
        CrashSim s = new CrashSim(current, true);
        CrashTest.legacy(s);
        s.join();
        s.run("deposit", 20); s.crash(); s.start();
        check(CrashTest.verdict(s).equals("ok"), "upgrade from a released purse file, then deposit + crash: " + s.state());
        check(s.purseFile.values.keySet().containsAll(java.util.List.of("coins", "seq", "stamp", "adopt")) && s.purseFile.values.get("coins").matches("\\d+"),
                "the purse keeps 'coins' as a plain number beside the ledger keys: " + s.purseFile.values);
        // the same without a flush: the window is open until the first player save (documented limit)
        s = new CrashSim(current, true);
        s.flushWorks = false;
        CrashTest.legacy(s);
        s.join();
        s.run("deposit", 20); s.crash(); s.start();
        String v = CrashTest.verdict(s);
        System.out.println("     KNOWN LIMIT upgrade without flush, change before the first save: " + v);
        check(v.equals("DUP +20"), "KNOWN LIMIT: with no flush, the first change after the upgrade is unprotected until the first save: " + v);
        // ... and closed once the game has saved once
        s = new CrashSim(current, true);
        s.flushWorks = false;
        CrashTest.legacy(s);
        s.join(); s.save();
        s.run("deposit", 20); s.crash(); s.start();
        check(CrashTest.verdict(s).equals("ok"), "no flush, but one save after the first join: protected");
        // the very first join of a new player
        s = new CrashSim(current, true);
        s.start();
        s.join();
        check(s.purse() == 0 && s.starterItems == 2 && s.liveInv == 50, "new player: purse 0, kit given once: " + s.state());
        s.join();
        check(s.starterItems == 2, "second join: no second kit");
    }

    static void downgrade(Supplier<ArborMod> released, Supplier<ArborMod> current) {
        CrashSim s = fresh(current, true);
        s.run("deposit", 20); s.save();                       // new version: purse 120, hand 0, receipt saved
        s.leave();
        CrashSim old = new CrashSim(released, false);         // the released version on the same disk
        old.purseFile = s.purseFile; old.fileInv = s.fileInv; old.fileTags = s.fileTags;
        old.start(); old.join();
        check(old.purse() == 120, "released version reads the purse the new one wrote: " + old.purse());
        old.run("withdraw", 30); old.leave();                 // purse 90, hand 30, receipt now stale
        check(old.purseFile.values.containsKey("seq") && old.purse() == 90, "released version leaves the ledger keys alone and writes coins: " + old.purseFile.values);
        s.purseFile = old.purseFile; s.fileInv = old.fileInv; s.fileTags = old.fileTags;
        s.start();                                            // upgrade again
        String v = CrashTest.verdict(s);
        check(v.equals("ok") && s.purse() == 90, "re-upgrade after a downgrade keeps the released version's changes: " + s.state());
        s.run("deposit", 30); s.crash(); s.start();
        check(CrashTest.verdict(s).equals("ok"), "re-upgraded, change, crash: " + s.state());
        // downgrade right after a change: with the flush the player file already has it, so the released version sees 70 + 50
        CrashSim d = fresh(current, true);
        d.run("withdraw", 30); d.crash();
        CrashSim old2 = new CrashSim(released, false);
        old2.purseFile = d.purseFile; old2.fileInv = d.fileInv; old2.fileTags = d.fileTags;
        old2.start(); old2.join();
        check(old2.purse() + old2.liveInv == CrashTest.TOTAL, "downgrade right after a flushed change: the released version sees a consistent pair: " + old2.state());
        // without a flush the change is unsaved at that point, and the released version shows what it always would (its own window)
        d = new CrashSim(current, true);
        d.flushWorks = false;
        CrashTest.stamped(d);
        d.run("withdraw", 30); d.crash();
        old2 = new CrashSim(released, false);
        old2.purseFile = d.purseFile; old2.fileInv = d.fileInv; old2.fileTags = d.fileTags;
        old2.start(); old2.join();
        check(old2.purse() == 70 && old2.liveInv == 20, "KNOWN LIMIT: downgrade with no flush after an unsaved change shows the released version's loss (70 + 20): " + old2.state());
    }

    static void leaving(Supplier<ArborMod> current) {
        // the player is already gone when the command runs: nothing changes
        CrashSim s = fresh(current, true);
        s.online = false;
        String r = s.run("withdraw", 30);
        check(s.purse() == 100 && s.fileTags.equals(s.liveTags) || s.purse() == 100, "withdraw for a player who is gone changes nothing: " + s.state() + " / " + r);
        s = fresh(current, true);
        s.online = false;
        s.run("deposit", 20);
        check(s.purse() == 100, "deposit for a player who is gone changes nothing: " + s.state());
        // the player disconnects right after the coins were handed over (game saves at the leave)
        s = fresh(current, true);
        s.duringGive = s::leave;
        s.run("withdraw", 30);
        s.duringGive = null; s.start();
        check(CrashTest.verdict(s).equals("ok") && s.purse() == 70, "player leaves in the same tick as a withdraw: " + s.state());
        // the player drops before the change reaches the inventory (give throws): purse restored
        s = fresh(current, true);
        s.liveTags.clear(); s.liveTags.addAll(s.fileTags);
        s.giveThrows = true;
        String out = s.run("withdraw", 30);
        s.giveThrows = false;
        check(s.purse() == 100 && s.liveInv == 20 && s.liveTags.equals(s.fileTags), "game error while giving (before any item moved): purse and receipt restored (" + out.trim() + ") " + s.state());
    }

    static void failures(Supplier<ArborMod> current) {
        CrashSim s = fresh(current, true);
        s.purseFile.failWriteIn = 1;
        s.run("deposit", 20);
        check(s.purse() == 100 && s.liveInv == 20 && s.liveTags.equals(s.fileTags), "purse write fails: nothing changed anywhere: " + s.state());
        s.purseFile.failWriteIn = 0;
        // undo itself fails (second write): the failure is logged, the exception does not escape the command
        s = fresh(current, true);
        s.giveThrows = true;
        s.purseFile.failWriteIn = 2;
        String out = s.run("withdraw", 30);
        check(!out.contains("[exception"), "a failing undo does not escape the command: " + out);
        check(s.log.stream().anyMatch(l -> l.contains("could not undo")), "a failing undo is logged");
        // after that the next join repairs the mismatch from the receipt
        s.giveThrows = false;
        s.liveInv = 20;
        s.leave(); s.start();
        String v = CrashTest.verdict(s);
        check(v.equals("ok"), "purse ahead of the receipt after a failed undo is repaired at the next join: " + v + " " + s.state());
    }

    static void lostReceipt(Supplier<ArborMod> current) {
        // the game does not copy tags to a respawned player: the file loses the receipt; the purse must not move
        CrashSim s = fresh(current, true);
        s.run("deposit", 20); s.save();
        s.liveTags.clear(); s.save();
        s.crash(); s.start();
        String v = CrashTest.verdict(s);
        check(v.equals("ok") && s.purse() == 120, "receipt lost (respawn) then restart: purse is not reverted: " + s.state());
        // a command after the loss writes the receipt again before it changes anything
        s = fresh(current, true);
        s.run("deposit", 20); s.save();
        s.liveTags.clear(); s.save();
        s.run("withdraw", 30); s.crash(); s.start();
        v = CrashTest.verdict(s);
        check(v.equals("ok"), "receipt lost, then withdraw and crash: protected again (re-stamped first): " + v + " " + s.state());
        // a garbled receipt counts as none
        s = fresh(current, true);
        s.liveTags.removeIf(t -> t.startsWith("arbor:economy:purse:"));
        s.liveTags.add("arbor:economy:purse:garbage");
        s.save(); s.crash(); s.start();
        v = CrashTest.verdict(s);
        check(v.equals("ok") && s.purse() == 100, "garbled receipt is ignored: " + s.state());
    }

    static void externalEdit(Supplier<ArborMod> current) {
        CrashSim s = fresh(current, true);
        s.purseFile.values.put("coins", "500");               // an admin (or an older version) changed the purse
        s.leave(); s.start();
        s.join();
        check(s.purse() == 500, "an edited purse is adopted, not reverted: " + s.state());
        s.run("deposit", 10); s.crash(); s.start(); s.join();
        check(s.purse() == 510 && s.liveInv == 10, "after the adoption changes are protected: " + s.state());
    }

    static void unreadable(Supplier<ArborMod> current) {
        CrashSim s = fresh(current, true);
        s.purseFile.values.put("coins", "abc");
        String tagsBefore = s.liveTags.toString();
        s.run("deposit", 20); s.run("withdraw", 5); s.run("balance", null);
        check("abc".equals(s.purseFile.values.get("coins")) && s.liveInv == 20 && s.liveTags.toString().equals(tagsBefore),
                "an unreadable purse is left as it is, receipt untouched: " + s.state());
        s.crash(); s.start(); s.join();
        check("abc".equals(s.purseFile.values.get("coins")), "an unreadable purse survives a join as it is");
    }

    static void doubleCrashDuringRecovery(Supplier<ArborMod> current) {
        // the recovery write itself fails once, then the server crashes again
        CrashSim s = fresh(current, true);
        s.run("deposit", 20); s.crash(); s.start();
        s.purseFile.failWriteIn = 1;
        s.join();                                             // recovery tries to write the purse, fails (logged)
        s.crash(); s.start();
        check(CrashTest.verdict(s).equals("ok"), "recovery write fails, crash again, join: " + s.state());
    }

    static void olderArbor(Supplier<ArborMod> current) {
        // the new economy on an Arbor that has no PlayerSave: loads, works like the released one, nothing thrown
        CrashSim s = new CrashSim(current, true);
        s.arborWithoutPlayerSave = true;
        CrashTest.legacy(s);
        s.join();
        String r = s.run("deposit", 20);
        check(!r.contains("[exception") && s.purse() == 120 && s.liveInv == 0 && s.purseFile.values.keySet().equals(java.util.Set.of("coins")),
                "on an Arbor without PlayerSave: plain deposit, only 'coins' written: " + r + s.state() + s.purseFile.values);
        s.crash(); s.start();
        check(CrashTest.verdict(s).startsWith("DUP"), "on an Arbor without PlayerSave the old window is the same as the released version's");
    }
}
