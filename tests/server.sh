#!/data/data/com.termux/files/usr/bin/sh
# Runs in Termux on ARM64: does the real build install, load and reach the internet the Android way?
# Starting a world needs Minecraft's files, which can't be in a public repository, so that is not tested here.
set -eu
fail() { echo "FAIL: $*"; exit 1; }
pkg install -y curl tar util-linux >/dev/null 2>&1 || fail "couldn't install packages"
export EVERBLOCK_URL="file:///repo/dist"
sh /repo/install.sh --offline
everblock help >/dev/null
app="$HOME/everblock/app/current"

timeout 60 "$app/horizon-engine" --help > "$HOME/engine.txt" 2>&1 || { cat "$HOME/engine.txt"; fail "the game program doesn't load"; }
echo "ok: the game program loads"

mkdir -p "$HOME/everblock/world"; : > "$HOME/everblock/world/server.toml"
everblock server config set engine.low_memory=true server.view_distance=8 server.simulation_distance=6 \
  server.max_players=10 backups.keep=8 server.motd=Everblock
everblock stop   # turned off, so changing the panel address doesn't try to start a world
everblock remote 100.101.102.103
grep -q '100.101.102.103:8130' "$HOME/everblock/world/server.toml" || fail "the panel address wasn't saved"
everblock remote off
echo "ok: settings are accepted"

# Checking accounts needs DNS and TLS from inside the program. This asks Horizon's releases list for an update.
everblock server update --check > "$HOME/net.txt" 2>&1 || true
cat "$HOME/net.txt"
! grep -qiE 'dns|resolve|lookup|certificate|tls|timed out|connection' "$HOME/net.txt" || fail "the server program can't reach the internet"
echo "ok: network"
