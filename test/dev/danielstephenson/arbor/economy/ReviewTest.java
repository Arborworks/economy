package dev.danielstephenson.arbor.economy;

import dev.danielstephenson.arbor.api.ArborMod;
import java.util.function.Supplier;

/** Independent review scenarios (econreview). Expected-to-fail rows are the findings. */
final class ReviewTest {
    static void check(boolean ok, String what) { CrashTest.check(ok, what); }

    public static void main(String[] a) {
        Supplier<ArborMod> cur = Economy::new;

        // F1: unsaved deposit (flush failed), crash, admin/payer credits the OFFLINE purse, join.
        CrashSim s = Scenarios.fresh(cur, true);
        s.flushWorks = false;
        s.run("deposit", 20); s.crash();                 // purse 120 hand 0 on disk; file still hand 20 (receipt 1.100)
        s.purseFile.values.put("coins", "170");          // someone pays +50 while offline (plain write of coins)
        s.start(); s.join();
        long total = s.purse() + s.liveInv;
        check(total == CrashTest.TOTAL + 50, "F1 offline payment after an unsaved deposit+crash: total must be 170, is " + total + " (" + s.state() + ")");

        // F2: same but flush works: fine
        s = Scenarios.fresh(cur, true);
        s.run("deposit", 20); s.crash();
        s.purseFile.values.put("coins", "170");
        s.start(); s.join();
        total = s.purse() + s.liveInv;
        check(total == CrashTest.TOTAL + 50, "F2 offline payment, flush worked: " + s.state());

        // F3: online receiver paid (plain write), receiver crashes without a save, file lags (no flush)
        s = Scenarios.fresh(cur, true);
        s.purseFile.values.put("coins", "150");
        s.crash(); s.start(); s.join();
        check(s.purse() == 150 && s.liveInv == 20, "F3 online payment then crash: payment kept: " + s.state());

        // F4: forged receipt via /tag (op only): higher seq, big balance
        s = Scenarios.fresh(cur, true);
        s.leave(); s.fileTags.clear(); s.fileTags.add("arbor:economy:purse:99.999999"); s.start(); s.join();
        System.out.println("     F4 forged tag (needs /tag = op): purse " + s.purse() + " hand " + s.liveInv);

        // F5: forged LOWER receipt (a data pack writes 'purse:0.0'): purse behind? seq 0 < adopt?
        s = Scenarios.fresh(cur, true);
        s.run("deposit", 20); s.leave(); s.fileTags.clear(); s.fileTags.add("arbor:economy:purse:0.0"); s.start(); s.join();
        System.out.println("     F5 forged low receipt: purse " + s.purse() + " hand " + s.liveInv);

        // F6: duplicate receipt tags (two values for one key) - get picks which?
        s = Scenarios.fresh(cur, true);
        s.run("deposit", 20); s.run("withdraw", 5);      // seq 3
        s.liveTags.add("arbor:economy:purse:1.100");     // stale second tag (e.g. other tool re-added)
        String r = s.run("balance", null);
        System.out.println("     F6 two receipt tags: " + r + " " + s.state());

        // F7: flush count
        s = Scenarios.fresh(cur, true);
        int[] n = {0};
        // count via log of saves: compare fileTags changes is hard; use flushWorks false and count commands' effect instead
        System.out.println("     F7 (cost) see report");

        // F8: external edit of the purse + older player file restore: dupe the adopted coins?
        s = Scenarios.fresh(cur, true);
        CrashSim.Backup old = s.backupPlayerFile();
        s.run("deposit", 20); s.leave();
        s.purseFile.values.put("coins", "200"); s.start(); s.join();   // adopt
        s.leave(); s.restorePlayerFile(old); s.start(); s.join();
        System.out.println("     F8 restore of an old player file after an adoption: purse " + s.purse() + " hand " + s.liveInv + " (was 120 total + 80 paid = 200)");

        System.out.println(CrashTest.failures == 0 ? "ReviewTest: PASS" : "ReviewTest: " + CrashTest.failures + " FAIL (findings)");
    }
}
