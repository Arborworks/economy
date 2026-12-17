#!/usr/bin/env bash
# Proves economy on a real 26.3 server with the arbor agent, a fresh flat world and arbor's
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
#    A second bot (EconPal) joins: /pay (refusals: too much, self, no arguments; success moves coins in both
#    purse files), /bank on a client without Arbor (chat fallback), the balance sidebar line.
# 2c. The coin vault (a virtual block): placed from its item, deposits held coins, opens the bank with an empty hand, breaking
#    drops the vault item; a plain gold block is never a vault; the identity record is on disk.
# 3. The mod removed (the plain game, no agent) on the same world: the vault is a plain gold block, the coins are still in the bot's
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
cp "$HERE/build/libs/economy.jar" "$DIR/mods/"
# An Arbor checkout between releases may report an older version than requires-arbor and refuse the mod. For such a
# run only, ARBOR_TEST_REQUIRES=<that version> rewrites requires-arbor in the COPY under test (never the build).
if [ -n "${ARBOR_TEST_REQUIRES:-}" ]; then
  python3 -I - "$DIR/mods/economy.jar" "$ARBOR_TEST_REQUIRES" <<'PY'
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
wait_for "You cannot withdraw 1,000 coins: your coinpurse holds only 15 coins" 20
as_bot withdraw 0
wait_for 'The amount must be a positive number' 20
as_bot withdraw 99999
wait_for 'You can withdraw at most 2,304 coins at a time' 20
as_bot withdraw
wait_for 'Usage: /withdraw <amount>' 20
as_bot pay
wait_for 'Usage: /pay <player> <amount>' 20
as_bot pay EconBot 1
wait_for 'You cannot pay yourself' 20
as_bot bank
wait_for 'EconBot has no bank screen (NO_ARBOR), chat fallback' 20
wait_for 'sidebar for EconBot: 15 coins' 20
wait_for 'EconBot left the game' 60
wait "$BOT_PID" || true
cat bot.log
expect 'got reply: .*Deposited 20 coins\. You now have 20' bot.log "the bot's own /deposit reply"
UUIDFILE="$(ls arbor-data/economy/players/*.properties | head -1)"
grep -q '^coins=15$' "$UUIDFILE" || { echo "purse file is not coins=15: $(cat "$UUIDFILE")" >&2; exit 1; }
echo "proof: saved purse file $UUIDFILE: $(grep coins "$UUIDFILE")"
stop_server
grep -E 'arbor|economy' console.log | grep -v hooked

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
"${BOT[@]/EconBot/EconPal}" 40 > bot_pal.log 2>&1 &
PAL_PID=$!
wait_for 'new player EconPal: purse created' 40
as_bot pay EconPal 100
wait_for "You cannot pay 100 coins: your coinpurse holds only 48 coins" 20
as_bot pay EconPal 5
wait_for 'EconBot paid 5 to EconPal (purse 48 -> 43, theirs 0 -> 5)' 20
wait_for 'sidebar for EconPal: 5 coins' 20
as_bot econ createcurrency 7
wait_for 'EconBot created 7 coins with /econ createcurrency' 20
as_bot econ nonsense
wait_for "Unknown /econ subcommand: 'nonsense'. Try /econ help." 20
sleep 2
wait_for 'EconBot left the game' 60
wait "$BOT_PID" || true
cat bot2.log
expect 'got reply: .*You need to be an operator' bot2.log "a non-operator refused /econ createcurrency"
wait "$PAL_PID" || true
cat bot_pal.log
grep -lx 'coins=43' arbor-data/economy/players/*.properties >/dev/null || { echo "payer purse file is not coins=43" >&2; exit 1; }
grep -lx 'coins=5' arbor-data/economy/players/*.properties >/dev/null || { echo "payee purse file is not coins=5" >&2; exit 1; }
stop_server
grep -E 'arbor|economy' console2.log | grep -v hooked

# ---- 2c. the coin vault: a virtual block (Arbor 0.8.0) ----
printf 'vault-drop-in-creative=true\n' > "$DIR/config/economy.properties"
start_server console2c.log
wait_for 'loaded: coin vault (virtual block economy:vault, recipe economy:vault)' 60
wait_for 'virtual block records: 0 read' 60
wait_for 'Done (' 240
"${BOT[@]}" 400 --events > bot2c.log 2>&1 &
BOT_PID=$!
wait_for 'EconBot joined the game' 40
echo "difficulty peaceful" >&3
echo "tp EconBot 0.5 -60 0.5 0 0" >&3; sleep 2
cue() { echo "tellraw EconBot \"arbor-cue $*\"" >&3; }
as_bot econ vault
wait_for 'Coin Vault given' 20
echo "datapack list enabled" >&3
wait_for 'arbor/economy (built-in)' 20
echo "item replace entity EconBot hotbar.0 with minecraft:gold_block[custom_data={arbor_id:\"economy:vault\"}] 3" >&3
cue useon 2 -1 0
wait_for 'EconBot placed economy:vault at minecraft:overworld 2, -60, 0' 20
echo "proof: the vault item was placed by a real use-item-on-block packet: a gold block plus an Arbor identity record"
# coins in hand: deposited
echo "item replace entity EconBot hotbar.0 with minecraft:gold_nugget[custom_data={arbor_id:\"economy:coin\"}] 10" >&3
sleep 1
cue useon 2 0 0
wait_for 'EconBot deposited 10 (purse 43 -> 53)' 20
wait_for 'vault reply to EconBot: Deposited 10 coins. You now have 53 coins in your coinpurse' 20
echo "proof: right-clicking the vault with 10 coins in hand deposited them (purse 43 -> 53)"
# a plain gold nugget in hand is not a coin: the bank opens instead (chat fallback for a client without Arbor)
echo "item replace entity EconBot hotbar.0 with minecraft:air" >&3
cue useon 2 0 0
wait_for 'EconBot has no bank screen (NO_ARBOR), chat fallback' 20
echo "proof: right-clicking the vault with an empty hand opens the bank (here the chat fallback, the bot has no Arbor client)"
# a plain gold block placed by the same bot is NOT a vault
echo "item replace entity EconBot hotbar.0 with minecraft:gold_block 2" >&3
cue useon 6 -1 0
sleep 2
echo "item replace entity EconBot hotbar.0 with minecraft:air" >&3
cue useon 6 0 0
sleep 2
if [ "$(grep -c 'EconBot used the coin vault' console2c.log)" != 2 ]; then echo "a plain gold block acted as a vault" >&2; exit 1; fi
echo "proof: a plain gold block is never a vault"
# breaking: the vault item drops (creative with the config switch), never the plain gold block
echo "kill @e[type=item]" >&3
cue break 2 0 0
wait_for 'EconBot broke economy:vault at minecraft:overworld 2, -60, 0' 20
# the "broke" log line comes before the drop is spawned, so ask again a few times (one ask right away raced the drop)
for _ in 1 2 3 4 5 6; do
  sleep 1
  echo "execute if entity @e[type=item,nbt={Item:{id:\"minecraft:gold_block\",components:{\"minecraft:custom_data\":{arbor_id:\"economy:vault\"}}}}] run say VAULT-DROP-OK" >&3
  sleep 1
  grep -q 'VAULT-DROP-OK' "$LOG" && break
done
wait_for 'VAULT-DROP-OK' 20
echo "execute if block 2 -60 0 minecraft:air run say VAULT-GONE" >&3
wait_for 'VAULT-GONE' 20
echo "proof: breaking the vault removed it and dropped the Coin Vault item (arbor_id kept), not a plain gold block"
# one vault stays in the world for the plain-game check
echo "item replace entity EconBot hotbar.0 with minecraft:gold_block[custom_data={arbor_id:\"economy:vault\"}] 1" >&3
cue useon 4 -1 0
wait_for 'EconBot placed economy:vault at minecraft:overworld 4, -60, 0' 20
sleep 3
echo "save-all flush" >&3; wait_for 'Saved the game' 60
cue leave
wait_for 'EconBot left the game' 60
wait "$BOT_PID" || true
grep -q '"id": "economy:vault"' arbor-data/economy/blocks/minecraft_overworld/r.0.0.json || { echo "no vault record on disk" >&2; exit 1; }
stop_server
echo "proof: the vault's identity record is on disk in arbor-data/economy/blocks (beside the world)"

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
expect 'arbor_id.*economy:coin' console3.log "the coin kept as a plain nugget with its arbor_id"
expect 'Gold Coin' console3.log "the coin kept its name"
expect 'id: "minecraft:gold_nugget"' console3.log "the stand-in is a vanilla item"
echo "execute if block 4 -60 0 minecraft:gold_block run say PLAIN-VAULT-OK" >&3
wait_for 'PLAIN-VAULT-OK' 20
# (the vault's recipe lives in Arbor's recipe data pack arbor/economy: the plain game lists it as missing, one line, like conveyors)
if grep -E '^\[[0-9:]+\] \[[^]]*/(WARN|ERROR)\]' console3.log | grep -v 'Missing data pack arbor/economy' | grep -iE 'item|coin|economy|arbor|data component|unknown|block|state|palette'; then
  echo "the plain game warned about the world" >&2; exit 1
fi
stop_server
echo "proof: mod removed, the plain game loaded the world and the bot's inventory: the coins are named gold nuggets"

trap - EXIT
