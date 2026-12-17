#!/usr/bin/env bash
# Real-server proof of the crash safety: kill -9 the server after a purse change that the game has not saved yet,
# restart on the same world, and compare purse and coins. Needs an arbor agent with PlayerSave (0.9.0) and the new economy jar.
#
#   JAVA_HOME=<jdk 25> MC_SERVER_JAR=<official server.jar> ARBOR_REPO=<arbor checkout with PlayerSave, built: ./gradlew jars> \
#     ARBOR_SERVER_DIR=<empty folder with the accepted eula.txt> /root/scratch/heavy-run.sh scripts/run-economy-crash-test.sh
#
# Coins are counted with `clear EconBot minecraft:gold_nugget 0` (the kit and every coin are gold nuggets; nothing else is).
# A. flush-player-save=false: deposit 20 (bot's own command), save-all flush, withdraw 5, kill -9  -> restart: log says the
#    purse was ahead of the saved player and went back; purse 20, coins 30 (total 50, as before the withdraw).
# B. same for a deposit (purse behind in the inventory direction): deposit 10, kill -9 -> back to purse 20, coins 30.
# C. flush-player-save=true: withdraw 5, kill -9 at once -> restart: the change survived whole (purse 15, coins 35).
# D. an older player file restored over the world (arbor-data kept): the purse goes back with it.
# F. the Coin Vault (virtual block, placed and clicked by the bot's event cues): a deposit at the vault, kill -9 before the game saves -> the purse goes back, the coins stay in hand.
# E. the mod removed (the plain game): the world loads, the receipt is an ordinary tag, no warnings but the missing recipe pack.
# Run after 18:30 only (real-server slots are busy with release tests before). Loopback, offline mode, our own PIDs only.
set -euo pipefail
HERE="$(cd "$(dirname "$0")/.." && pwd)"
: "${JAVA_HOME:?set JAVA_HOME to a JDK 25}"
: "${MC_SERVER_JAR:?set MC_SERVER_JAR to the official server jar}"
: "${ARBOR_SERVER_DIR:?set ARBOR_SERVER_DIR to the test server folder}"
if [ -z "${ARBOR_REPO:-}" ]; then ARBOR_REPO="$HERE/../arbor"; [ -d "$ARBOR_REPO" ] || ARBOR_REPO="$HERE/../mc-arbor"; fi
ARBOR_REPO="$(cd "$ARBOR_REPO" && pwd)"
DIR="$ARBOR_SERVER_DIR"
PORT="${ARBOR_PORT:-25621}"
export DO_NOT_TRACK=1
source "$ARBOR_REPO/scripts/test-server-lib.sh"

arbor_port_free "$PORT" || { echo "port $PORT is in use; set ARBOR_PORT" >&2; exit 1; }
arbor_prepare_dir "$DIR" "$PORT" 1
rm -f "$DIR"/mods/*.jar
cp "$HERE/build/libs/economy.jar" "$DIR/mods/"
if [ -n "${ARBOR_TEST_REQUIRES:-}" ]; then echo "set ARBOR_TEST_REQUIRES as in run-economy-test.sh if the checkout reports an older version" >&2; fi
export ARBOR_AGENT="$ARBOR_REPO/build/jars/arbor-agent.jar"
BOT=(python3 -I "$ARBOR_REPO/scripts/join_bot.py" "$PORT" EconBot)
as_bot() { echo "execute as EconBot run $*" >&3; }
count_coins() { echo "clear EconBot minecraft:gold_nugget 0" >&3; }
cd "$DIR"
trap arbor_cleanup EXIT
mkdir -p config

kill_hard() { # kill -9 our own server PID: no save, no shutdown hook
  kill -9 "$PID"; wait "$PID" 2>/dev/null || true; exec 3>&-; rm -f console.in; PID=""
}
purse_file() { ls arbor-data/economy/players/*.properties | head -1; }
purse_now() { sed -n 's/^coins=//p' "$(purse_file)"; }
expect_count() { # n: the "Found N matching item(s)" line our own count prints (waits for a NEW line, never reads an old one)
  local before; before=$(grep -c 'Found [0-9]* matching item' "$LOG" || true)
  count_coins
  for _ in $(seq 1 $(( 20 * ${ARBOR_WAIT_SCALE:-3} ))); do
    [ "$(grep -c 'Found [0-9]* matching item' "$LOG" || true)" -gt "$before" ] && break
    sleep 1
  done
  local got; got=$(grep -o 'Found [0-9]* matching item' "$LOG" | tail -1 | grep -o '[0-9]*' || true)
  [ "$got" = "$1" ] || { echo "coins: expected $1, got ${got:-none}" >&2; exit 1; }
}
join_bot() { # log stay [--run=...]
  "${BOT[@]}" "$(bot_stay "$2")" "${@:3}" > "$1" 2>&1 &
  BOT_PID=$!
  wait_for 'EconBot joined the game' 40
  sleep 3
}

echo "== A. no flush: deposit 20, save-all, withdraw 5, kill -9"
printf 'flush-player-save=false\n' > config/economy.properties
start_server a1.log
wait_for 'Done (' 240
join_bot bot_a1.log 120 --run="deposit 20"
wait_for 'EconBot deposited 20 (purse 0 -> 20)' 40
echo "save-all flush" >&3; wait_for 'Saved the game' 40
as_bot withdraw 5
wait_for 'EconBot withdrew 5 (purse 20 -> 15)' 20
[ "$(purse_now)" = "15" ] || { echo "purse file should say 15 before the kill" >&2; exit 1; }
kill_hard
start_server a2.log
wait_for 'Done (' 240
join_bot bot_a2.log 60
wait_for 'was ahead of the saved player' 20
expect 'was ahead of the saved player \(3 > 2\): back from 15 to 20' a2.log "the purse went back to the saved player"
[ "$(purse_now)" = "20" ] || { echo "purse is $(purse_now), expected 20" >&2; exit 1; }
expect_count 30
as_bot balance; wait_for 'You have 20 coins in your coinpurse' 20

echo "== B. no flush: deposit 10 (unsaved), kill -9"
echo "save-all flush" >&3; wait_for 'Saved the game' 40
as_bot deposit 10
wait_for 'EconBot deposited 10 (purse 20 -> 30)' 20
kill_hard
start_server b2.log
wait_for 'Done (' 240
join_bot bot_b2.log 60
wait_for 'was ahead of the saved player' 20
[ "$(purse_now)" = "20" ] || { echo "purse is $(purse_now), expected 20" >&2; exit 1; }
expect_count 30

echo "== D. an older player file restored (arbor-data kept)"
PF="$(find world -path '*playerdata*' -name '*.dat' -o -path '*players/data*' -name '*.dat' | head -1)"
[ -n "$PF" ] || { echo "no player file found under world/" >&2; exit 1; }
echo "save-all flush" >&3; wait_for 'Saved the game' 40
cp "$PF" "$PF.older"
as_bot withdraw 4
wait_for 'EconBot withdrew 4 (purse 20 -> 16)' 20
stop_server
cp "$PF.older" "$PF"
start_server d2.log
wait_for 'Done (' 240
join_bot bot_d2.log 60
wait_for 'was ahead of the saved player' 20
[ "$(purse_now)" = "20" ] || { echo "purse is $(purse_now) after restoring the older world, expected 20" >&2; exit 1; }
expect_count 30

echo "== C. flush on (the default): withdraw 5, kill -9 at once"
stop_server
rm -f config/economy.properties
start_server c1.log
wait_for 'Done (' 240
join_bot bot_c1.log 60
as_bot withdraw 5
wait_for 'EconBot withdrew 5 (purse 20 -> 15)' 20
kill_hard
start_server c2.log
wait_for 'Done (' 240
join_bot bot_c2.log 60
if grep -q 'was ahead of the saved player' c2.log; then echo "with the flush the change should have been saved already" >&2; exit 1; fi
[ "$(purse_now)" = "15" ] || { echo "purse is $(purse_now), expected 15" >&2; exit 1; }
expect_count 35
echo "data get entity EconBot Tags" >&3
wait_for 'arbor:economy:purse:' 20
stop_server

echo "== F. the Coin Vault, no flush: deposit 10 at the vault, kill -9"
printf 'flush-player-save=false\nvault-drop-in-creative=true\n' > config/economy.properties
start_server f1.log
wait_for 'Done (' 240
"${BOT[@]}" "$(bot_stay 400)" --events > bot_f1.log 2>&1 &
BOT_PID=$!
wait_for 'EconBot joined the game' 40
sleep 3
cue() { echo "tellraw EconBot \"arbor-cue $*\"" >&3; }
echo "difficulty peaceful" >&3
echo "tp EconBot 0.5 -60 0.5 0 0" >&3; sleep 2
echo "clear EconBot" >&3
echo "item replace entity EconBot hotbar.0 with minecraft:gold_block[custom_data={arbor_id:\"economy:vault\"}] 1" >&3
cue useon 2 -1 0
wait_for 'EconBot placed economy:vault at minecraft:overworld 2, -60, 0' 20
echo "item replace entity EconBot hotbar.0 with minecraft:gold_nugget[custom_data={arbor_id:\"economy:coin\"}] 10" >&3
sleep 1
echo "save-all flush" >&3; wait_for 'Saved the game' 40
cue useon 2 0 0
wait_for 'EconBot deposited 10 (purse 15 -> 25)' 20
kill_hard
start_server f2.log
wait_for 'Done (' 240
join_bot bot_f2.log 60
wait_for 'was ahead of the saved player' 20
[ "$(purse_now)" = "15" ] || { echo "purse is $(purse_now) after the vault kill, expected 15" >&2; exit 1; }
expect_count 10
grep -q '"id": "economy:vault"' arbor-data/economy/blocks/minecraft_overworld/r.0.0.json || { echo "no vault record on disk" >&2; exit 1; }
stop_server

echo "== E. the mod removed: the plain game on the same world"
rm -f "$DIR"/mods/*.jar
start_server_vanilla e.log
wait_for 'Done (' 240
join_bot bot_e.log 40
echo "data get entity EconBot Tags" >&3
wait_for 'EconBot has the following entity data' 20
expect 'arbor:economy:purse:' e.log "the receipt stays as an ordinary tag"
expect_count 10
# The game logs one "Missing data pack arbor/economy" line for the mod's recipes after a removal (as in run-economy-test.sh).
if grep -E '^\[[0-9:]+\] \[[^]]*/(WARN|ERROR)\]' e.log | grep -vE ': Missing data pack arbor/economy$' | grep -iE 'tag|player|economy|arbor|unknown'; then
  echo "the plain game warned about the world" >&2; exit 1
fi
stop_server
trap - EXIT
echo "economy crash test: PASS"
