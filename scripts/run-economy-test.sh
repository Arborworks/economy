#!/usr/bin/env bash
# Proves medieval-economy on a real 26.3 server with the arbor agent, a fresh flat world and arbor's
# scripted client (scripts/join_bot.py there), using arbor's own test-server helpers.
#
#   JAVA_HOME=<jdk 25> MC_SERVER_JAR=<official server.jar> ARBOR_REPO=<arbor checkout> \
#     ARBOR_SERVER_DIR=<empty folder with the accepted eula.txt> scripts/run-economy-test.sh
#
# 1. The bot joins: new player, purse created, starter kit (50 coins). The bot itself runs /deposit 20.
#    The console then runs commands as the bot (execute as): /withdraw 5, /balance, an overdraw, an
#    over-the-cap withdraw (all refused with a reason).
# 2. Same world again (data survived the restart): no second starter kit; the console's /balance as the bot
#    returns the saved balance. The bot (not an operator) runs /econ createcurrency and is refused. /deposit takes the whole held coin stack; a held PLAIN gold nugget (the stand-in
#    without the arbor_id) is refused; /econ createcurrency 7 works as the console's level.
# 3. The mod removed (the plain game, no agent) on the same world: the coins are still in the bot's
#    inventory as named gold nuggets carrying arbor_id; the world loads without a warning.
# Loopback only (127.0.0.1), offline mode; the server is stopped by its own PID every time.
set -euo pipefail
HERE="$(cd "$(dirname "$0")/.." && pwd)"
: "${JAVA_HOME:?set JAVA_HOME to a JDK 25}"
: "${MC_SERVER_JAR:?set MC_SERVER_JAR to the official server jar}"
: "${ARBOR_SERVER_DIR:?set ARBOR_SERVER_DIR to the test server folder}"
if [ -z "${ARBOR_REPO:-}" ]; then ARBOR_REPO="$HERE/../arbor"; [ -d "$ARBOR_REPO" ] || ARBOR_REPO="$HERE/../mc-arbor"; fi
ARBOR_REPO="$(cd "$ARBOR_REPO" && pwd)"
DIR="$ARBOR_SERVER_DIR"
PORT="${ARBOR_PORT:-25620}"
source "$ARBOR_REPO/scripts/test-server-lib.sh"

arbor_port_free "$PORT" || { echo "port $PORT is in use; set ARBOR_PORT" >&2; exit 1; }
arbor_prepare_dir "$DIR" "$PORT" 1
rm -f "$DIR"/mods/*.jar
cp "$HERE/build/libs/medieval-economy.jar" "$DIR/mods/"
# Until Arbor 0.4.0 is released, a checkout still reports an older version and would refuse the mod. For such a
# run only, ARBOR_TEST_REQUIRES=<that version> rewrites requires-arbor in the COPY under test (never the build).
if [ -n "${ARBOR_TEST_REQUIRES:-}" ]; then
  python3 -I - "$DIR/mods/medieval-economy.jar" "$ARBOR_TEST_REQUIRES" <<'PY'
import sys, zipfile, shutil, re
jar, ver = sys.argv[1], sys.argv[2]
tmp = jar + ".tmp"
with zipfile.ZipFile(jar) as zin, zipfile.ZipFile(tmp, "w", zipfile.ZIP_DEFLATED) as zout:
    for i in zin.infolist():
        data = zin.read(i.filename)
        if i.filename == "arbor-mod.properties":
            data = re.sub(rb"(?m)^requires-arbor=.*$", b"requires-arbor=" + ver.encode(), data)
        zout.writestr(i, data)
shutil.move(tmp, jar)
PY
  echo "NOTE: tested with requires-arbor=$ARBOR_TEST_REQUIRES (the jar built keeps 0.4.0)"
fi
export ARBOR_AGENT="$ARBOR_REPO/build/jars/arbor-agent.jar"
BOT=(python3 -I "$ARBOR_REPO/scripts/join_bot.py" "$PORT" EconBot)
as_bot() { echo "execute as EconBot run $*" >&3; }
cd "$DIR"
trap arbor_cleanup EXIT

# ---- 1. first run ----
start_server console.log
wait_for '1 mod(s) loaded' 60
wait_for 'loaded: /balance, /deposit, /withdraw, /econ (game 26.3)' 60
wait_for 'Done (' 240
"${BOT[@]}" 40 --run="deposit 20" > bot.log 2>&1 &
BOT_PID=$!
wait_for 'new player EconBot: purse created, starter kit given (50 coins)' 40
wait_for 'EconBot deposited 20 (purse 0 -> 20)' 30
as_bot withdraw 5
wait_for 'EconBot withdrew 5 (purse 20 -> 15)' 20
as_bot balance
wait_for 'You have 15 coins in your coinpurse' 20
as_bot withdraw 1000
wait_for "You don't have that many coins in your coinpurse (15)" 20
as_bot withdraw 0
wait_for 'Number must be positive' 20
as_bot withdraw 99999
wait_for 'You can withdraw at most 2304 coins at a time' 20
wait_for 'EconBot left the game' 60
wait "$BOT_PID" || true
cat bot.log
expect 'got reply: .*Deposited 20 coins\. You now have 20' bot.log "the bot's own /deposit reply"
UUIDFILE="$(ls arbor-data/medieval-economy/players/*.properties | head -1)"
grep -q '^coins=15$' "$UUIDFILE" || { echo "purse file is not coins=15: $(cat "$UUIDFILE")" >&2; exit 1; }
echo "proof: saved purse file $UUIDFILE: $(grep coins "$UUIDFILE")"
stop_server
grep -E 'arbor|medieval' console.log | grep -v hooked

# ---- 2. second run, same world ----
start_server console2.log
wait_for 'Done (' 240
"${BOT[@]}" 40 --run="econ createcurrency 5" > bot2.log 2>&1 &
BOT_PID=$!
wait_for 'EconBot joined the game' 30
wait_for 'You need to be an operator' 20
as_bot balance
wait_for 'You have 15 coins in your coinpurse' 20
if grep -q 'new player EconBot' console2.log; then echo "starter kit given twice" >&2; exit 1; fi
as_bot deposit
wait_for 'EconBot deposited 35 (purse 15 -> 50)' 20
echo "item replace entity EconBot hotbar.0 with minecraft:gold_nugget 3" >&3
sleep 1
as_bot deposit
wait_for 'Hold the coins you want to deposit' 20
as_bot withdraw 2
wait_for 'EconBot withdrew 2 (purse 50 -> 48)' 20
as_bot econ createcurrency 7
wait_for 'EconBot created 7 coins with /econ createcurrency' 20
as_bot econ nonsense
wait_for "Unknown /econ subcommand: 'nonsense'" 20
sleep 2
wait_for 'EconBot left the game' 60
wait "$BOT_PID" || true
cat bot2.log
expect 'got reply: .*You need to be an operator' bot2.log "a non-operator refused /econ createcurrency"
grep -q '^coins=48$' "$(ls arbor-data/medieval-economy/players/*.properties | head -1)" || { echo "purse file is not coins=48" >&2; exit 1; }
stop_server
grep -E 'arbor|medieval' console2.log | grep -v hooked

# ---- 3. the mod removed: the plain game, same world ----
rm -f "$DIR"/mods/*.jar
start_server_vanilla console3.log
wait_for 'Done (' 240
"${BOT[@]}" 25 > bot3.log 2>&1 &
BOT_PID=$!
wait_for 'EconBot joined the game' 30
sleep 2
echo "data get entity EconBot Inventory" >&3
wait_for 'EconBot has the following entity data' 20
wait "$BOT_PID" || true
grep 'entity data' console3.log
expect 'arbor_id.*medieval-economy:coin' console3.log "the coin kept as a plain nugget with its arbor_id"
expect 'Gold Coin' console3.log "the coin kept its name"
expect 'id: "minecraft:gold_nugget"' console3.log "the stand-in is a vanilla item"
if grep -E '^\[[0-9:]+\] \[[^]]*/(WARN|ERROR)\]' console3.log | grep -iE 'item|coin|economy|arbor|data component|unknown'; then
  echo "the plain game warned about the world" >&2; exit 1
fi
stop_server
echo "proof: mod removed, the plain game loaded the world and the bot's inventory: the coins are named gold nuggets"
trap - EXIT
