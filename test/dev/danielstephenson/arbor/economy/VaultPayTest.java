package dev.danielstephenson.arbor.economy;

import dev.danielstephenson.arbor.api.ArborMod;
import java.util.function.Supplier;

/**
 * The Coin Vault and /pay under a kill (in-JVM simulation: the player's own file is written only by {@code save()}, the purse
 * files at once; {@code crash()} drops memory). Total coins (purse + hand [+ the payee's purse]) must be the same before and
 * after the restart and the next join. Not a real kill: see scripts/run-economy-crash-test.sh.
 */
final class VaultPayTest {
    static void check(boolean ok, String what) { CrashTest.check(ok, what); }

    static final int PAYEE = 50;

    static long total(CrashSim s) {
        return s.purse() + s.liveInv + Long.parseLong(s.payeeFile.values.get("coins"));
    }

    static CrashSim fresh(boolean flush) {
        CrashSim s = Scenarios.fresh(Economy::new, true);   // purse 100, hand 20 (saved), receipt in place
        s.flushWorks = flush;
        s.payeeFile.values.put("coins", Integer.toString(PAYEE));
        return s;
    }

    public static void main(String[] args) {
        long all = CrashTest.TOTAL + PAYEE;
        for (boolean flush : new boolean[] {true, false}) {
            String f = flush ? "flush" : "no flush";
            // ---- Coin Vault: the same deposit as /deposit, from a right-click
            CrashSim s = fresh(flush);
            s.useVault();
            check(s.purse() == 120 && s.liveInv == 0, "vault deposit: purse 120, hand 0 (" + f + "): " + s.state() + " " + s.log);
            s.crash(); s.start(); s.join();
            check(total(s) == all, "vault deposit, crash before the player save (" + f + "): " + s.state());

            s = fresh(flush);
            s.useVault(); s.save(); s.crash(); s.start(); s.join();
            check(total(s) == all && s.purse() == 120, "vault deposit, saved, crash (" + f + "): " + s.state());

            s = fresh(flush);
            s.useVault(); s.save(); s.run("withdraw", 30); s.crash(); s.start(); s.join();
            check(total(s) == all, "vault deposit, save, withdraw, crash (" + f + "): " + s.state());

            s = fresh(flush);
            s.giveThrows = false;
            s.useVault(); s.leave(); s.start(); s.join();
            check(total(s) == all && s.purse() == 120 && s.liveInv == 0, "vault deposit, clean leave (" + f + "): " + s.state());

            // ---- /pay to an offline player (no player file of theirs to lose)
            s = fresh(flush);
            String r = s.pay(30);
            check(s.purse() == 70 && s.payeeFile.values.get("coins").equals("80"), "pay 30: payer 70, payee 80 (" + f + "): " + s.state() + " " + r);
            s.crash(); s.start(); s.join();
            check(total(s) == all && s.purse() == 70, "pay, crash before the payer's player save (" + f + "): " + s.state() + " payee " + s.payeeFile.values);

            s = fresh(flush);
            s.pay(30); s.save(); s.crash(); s.start(); s.join();
            check(total(s) == all && s.purse() == 70, "pay, saved, crash (" + f + "): " + s.state());

            // a deposit and then a payment, nothing saved in between
            s = fresh(flush);
            s.run("deposit", 20); s.pay(30); s.crash(); s.start(); s.join();
            if (flush) {
                check(total(s) == all, "deposit, pay, crash (" + f + "): " + s.state() + " payee " + s.payeeFile.values);
            } else {
                System.out.println("     KNOWN LIMIT deposit then pay, nothing saved, no flush: total " + total(s) + " vs " + all + " (" + s.state() + ")");
            }

            // payee unreadable: nothing changes
            s = fresh(flush);
            s.payeeFile.values.put("coins", "garbage");
            s.pay(30);
            check(s.purse() == 100, "pay to an unreadable purse changes nothing (" + f + "): " + s.state());

            // full disk on the payer's purse write: nothing changed, no receipt moved
            s = fresh(flush);
            s.purseFile.failWriteIn = 1;
            r = s.pay(30);
            check(s.purse() == 100 && s.payeeFile.values.get("coins").equals("50"), "pay with a full disk changes nothing (" + f + "): " + s.state() + " " + r);
            s = fresh(flush);
            s.purseFile.failWriteIn = 1;
            s.useVault();
            check(s.purse() == 100 && s.liveInv == 20, "vault deposit with a full disk changes nothing (" + f + "): " + s.state());

            // payee's credit fails: the payer's debit is undone (and the receipt)
            s = fresh(flush);
            s.payeeFile.failWriteIn = 1;
            r = s.pay(30);
            check(s.purse() == 100 && total(s) == all, "pay whose credit fails is undone (" + f + "): " + s.state() + " " + r);
            s.crash(); s.start(); s.join();
            check(total(s) == all, "... and stays right after a crash (" + f + "): " + s.state());
        }
        // a payment is not sent back by a lost payer save even when the payer had NO receipt yet (lost tag after respawn)
        CrashSim s = fresh(false);
        s.liveTags.clear(); s.fileTags.clear();          // the game dropped the tag (respawn / End exit): never "revert"
        s.pay(30); s.crash(); s.start(); s.join();
        check(total(s) == CrashTest.TOTAL + PAYEE && s.purse() == 70, "pay after a dropped tag, crash: " + s.state());
        System.out.println(CrashTest.failures == 0 ? "VaultPayTest: PASS" : "VaultPayTest: " + CrashTest.failures + " FAIL");
        if (CrashTest.failures > 0) {
            System.exit(1);
        }
    }
}
