# Takes the README screenshots of medieval-economy (docs/media/) with the real 26.3 client, using
# arbor's scripts/run-test-client.sh. Sourced by it once the player is in the world with no screen open.
#
# Rerun (JDK 25, an arbor 0.4.0 checkout, the game files fetched as arbor's README describes):
#   JAVA_HOME=<jdk 25> ARBOR_REPO=<arbor checkout> ARBOR_SKIP_SERVER=1 ./check.sh      # builds the jar
#   JAVA_HOME=<jdk 25> ARBOR_PORT=<free port> ARBOR_PACK_PORT=<free port> ARBOR_DISPLAY=:<free> \
#     ARBOR_SHOTS=<empty folder> ARBOR_SERVER_MODS="$PWD/build/libs/medieval-economy.jar" \
#     ARBOR_CLIENT_STEPS=$PWD/scripts/doc-shots-steps.sh <arbor checkout>/scripts/run-test-client.sh
# Then crop each shot to the game window (854x480 at +85+80) and strip metadata:
#   convert in.png -crop 854x480+85+80 +repage -strip -define png:compression-level=9 out.png
# Mouse coordinates are for the harness window (Xvfb 1024x640, GUI scale 2, survival inventory).
chat() { client_key t; sleep 1; xdotool type --delay 40 "$1"; sleep 0.5; client_key Return; }
wait_client 'joined a world or server' 60
sleep 14
echo "op ArborDev" >&3
echo "gamemode survival ArborDev" >&3
sleep 3
chat "/balance"; sleep 1.5
client_shot 01-balance
sleep 10
client_key e; sleep 2
client_shot 02-inventory
xdotool mousemove ${COIN_X:-367} ${COIN_Y:-454}; sleep 1.5
client_shot 03-coin-tooltip
client_key Escape; sleep 1
chat "/deposit"; sleep 1.5
client_shot 04-deposit
sleep 10
chat "/withdraw 10"; sleep 1.5
client_shot 05-withdraw
sleep 10
chat "/econ help"; sleep 1.5
client_shot 06-econ-help
sleep 10
chat "/econ createcurrency 5"; sleep 1.5
client_shot 07-createcurrency
