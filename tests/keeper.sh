#!/data/data/com.termux/files/usr/bin/sh
# Runs in Termux: does the keeper start, revive, stop and update the server as promised? A small stand-in plays
# horizon-server, so this needs neither the real build nor any Minecraft files.
set -eu
export EVERBLOCK_HOME="$HOME/eb" EVERBLOCK_CHECK_EVERY=1 EVERBLOCK_URL="file://$HOME/dist"
EB=$EVERBLOCK_HOME
fail() { echo "FAIL: $*"; echo '--- log'; cat "$EB/everblock.log" 2>/dev/null; exit 1; }
wait_for() { n=0; until eval "$1"; do n=$((n + 1)); [ $n -lt 20 ] || fail "$2"; sleep 1; done; echo "ok: $2"; }

# make_release TAG MINECRAFT: packs a stand-in release into $HOME/dist, as the build does.
make_release() {
  rm -rf "$HOME/pack" "$HOME/dist"; mkdir -p "$HOME/pack/everblock-android-arm64" "$HOME/dist"
  p="$HOME/pack/everblock-android-arm64"
  cp /repo/everblock "$p/everblock"; echo "$2" > "$p/minecraft-version"
  cat > "$p/horizon-server" <<'EOF'
#!/data/data/com.termux/files/usr/bin/sh
[ "$1" != version ] || { echo stand-in; exit 0; }
w=$2; app="$w/../app"; shift 2
case "$1" in
  status) if [ -e "$w/up" ]; then echo '{"phase":"running"}'; else echo '{"phase":"stopped"}'; fi ;;
  start) touch "$w/up"; echo x >> "$w/starts" ;;
  stop) rm -f "$w/up" ;;
  cmd) echo "There are $(cat "$w/online" 2>/dev/null || echo 0) of a max of 10 players online:" ;;
  update)
    [ ! -e "$w/break-updates" ] || exit 1
    mkdir -p "$app/releases/$5" && tar -xzf "$3" -C "$app/releases/$5" --strip-components=1
    ln -sfn "$(readlink -f "$app")/releases/$5" "$app/current" ;;
esac
EOF
  chmod 755 "$p/everblock" "$p/horizon-server"
  tar -czf "$HOME/dist/everblock-android-arm64.tar.gz" -C "$HOME/pack" everblock-android-arm64
  echo "$1 $2 $(sha256sum "$HOME/dist/everblock-android-arm64.tar.gz" | cut -d' ' -f1)" > "$HOME/dist/latest.txt"
}
current() { basename "$(readlink -f "$EB/app/current")"; }
keepers() { pgrep -f 'everblock keeper' | wc -l; }

pkg install -y curl tar util-linux procps >/dev/null 2>&1 || fail "couldn't install packages"
make_release v1 26.3
sh /repo/install.sh --offline
[ "$(current)" = v1 ] || fail "install didn't switch to v1"
mkdir -p "$EB/world/logs"; printf '[server]\nport = 25565\n[panel]\nbind = "127.0.0.1:8130"\n' > "$EB/world/server.toml"

everblock start
wait_for '[ -e "$EB/world/up" ] && [ "$(keepers)" -ge 1 ]' "starts with a keeper"
everblock boot; sleep 2
[ "$(keepers)" -eq 1 ] || fail "two keepers run at once ($(keepers))"; echo "ok: only one keeper"

rm "$EB/world/up"
wait_for '[ -e "$EB/world/up" ]' "revives a dead server"

everblock stop; sleep 3
[ ! -e "$EB/world/up" ] || fail "the server came back after everblock stop"; echo "ok: stays off when turned off"
everblock start

make_release v2 26.3; echo 3 > "$EB/world/online"; rm -f "$EB/last-update-check"; sleep 3
[ "$(current)" = v1 ] || fail "updated while players were on"; echo "ok: waits for players to leave"
echo 0 > "$EB/world/online"
wait_for '[ "$(current)" = v2 ]' "updates by itself"
sleep 2; [ "$(keepers)" -eq 1 ] || fail "keeper lost after the update ($(keepers))"; echo "ok: keeper survives the update"

make_release v3 26.4.1; everblock update
[ "$(current)" = v2 ] || fail "took a release for another Minecraft version"; echo "ok: refuses another Minecraft version"

make_release v4 26.3; echo "v4 26.3 $(printf '%064d' 0)" > "$HOME/dist/latest.txt"
! everblock update || fail "accepted a damaged download"
[ "$(current)" = v2 ] || fail "installed a damaged download"; echo "ok: refuses a damaged download"

make_release v5 26.3; touch "$EB/world/break-updates"
! everblock update || fail "reported a failed update as done"
[ "$(cat "$EB/bad-release")" = v5 ] || fail "a failed release isn't remembered"; echo "ok: remembers a release that failed"

pkill -f 'everblock keeper' || true; sleep 1; rm -f "$EB/world/up"
everblock boot
wait_for '[ -e "$EB/world/up" ]' "a new keeper takes over after the old one was killed"
pkill -f 'everblock keeper' || true
echo "all keeper tests passed"
