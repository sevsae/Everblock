#!/data/data/com.termux/files/usr/bin/sh
# Installs Everblock in Termux, then starts its setup. Run it as a file, not through a pipe: setup asks questions.
#   curl -fsSLO https://raw.githubusercontent.com/sevsae/Everblock/main/install.sh && sh install.sh
set -eu

EB="${EVERBLOCK_HOME:-$HOME/everblock}"
URL="${EVERBLOCK_URL:-https://github.com/sevsae/Everblock/releases/latest/download}"
APP="$EB/app"
die() { echo "everblock install: $*" >&2; exit 1; }

case "${PREFIX:-}" in */com.termux/*) ;; *) die "run this inside the Termux app on the tablet" ;; esac
[ "$(uname -m)" = aarch64 ] || die "this tablet isn't 64-bit ARM"

if [ "${1:-}" != --offline ]; then
  pkg update -y
  pkg install -y curl tar util-linux termux-api
fi

TMP=$(mktemp -d)
trap 'rm -rf "$TMP"' EXIT
curl -fsSL "$URL/latest.txt" -o "$TMP/latest.txt" || die "couldn't reach the Everblock releases"
read -r TAG MC SUM < "$TMP/latest.txt"
case "$TAG" in ''|.*|*[!A-Za-z0-9._-]*) die "the release list is unreadable" ;; esac
echo "Installing Everblock $TAG (Minecraft $MC)"
curl -fL --progress-bar "$URL/everblock-android-arm64.tar.gz" -o "$TMP/app.tar.gz" || die "the download failed"
echo "$SUM  $TMP/app.tar.gz" | sha256sum -c - >/dev/null || die "the download is damaged, nothing was installed"

# Horizon's own install layout, which its update and rollback commands work on.
mkdir -p "$APP/releases" "$APP/game-files/horizon-client" "$TMP/x"
tar -xzf "$TMP/app.tar.gz" -C "$TMP/x"
rm -rf "${APP:?}/releases/$TAG"
mv "$TMP/x/everblock-android-arm64" "$APP/releases/$TAG"
mkdir -p "$APP/releases/$TAG/.local"
ln -sfn "$APP/game-files/horizon-client" "$APP/releases/$TAG/.local/horizon-client"
ln -sfn "$APP/releases/$TAG" "$APP/current"
ln -sfn "$APP/current/everblock" "$PREFIX/bin/everblock"
"$APP/current/horizon-server" version || die "the server program doesn't run on this tablet"

[ "${1:-}" = --offline ] || exec everblock setup
