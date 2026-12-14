# Takes the README screenshots of the coin vault (a virtual block) with the real 26.3 client, headless (Xvfb), using
# arbor's scripts/run-test-client.sh. Sourced by it once the player is in the world with no screen open.
#
#   ARBOR_HELLO=0 ARBOR_SHOTS=<empty folder> ARBOR_SERVER_MODS="$PWD/build/libs/economy.jar" \
#   ARBOR_CLIENT_STEPS=$PWD/scripts/client-steps-vault.sh <arbor checkout>/scripts/run-test-client.sh
# Then crop each shot to the game window: convert in.png -crop 854x480+85+80 +repage -strip out.png
c() { echo "$*" >&3; }
wait_client 'joined a world or server' 60
sleep 14
c "op ArborDev"; c "gamemode creative ArborDev"; c "time set noon"; c "weather clear"
c "tp ArborDev 0.5 -60 0.5 0 39"; sleep 2
c "clear ArborDev"
c "execute as ArborDev run econ vault"; sleep 2
c "tp ArborDev 0.5 -60 0.5 0 39"; sleep 2
xdotool mousemove 512 320; sleep 1
xdotool click 3; sleep 3         # a real right-click: the game places the gold block, Arbor writes the record
client_shot vault-placed
# an empty hotbar slot, then right-click the vault: the bank opens
client_key 5; sleep 1
xdotool click 3; sleep 3
client_shot vault-bank
