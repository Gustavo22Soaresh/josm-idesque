#!/usr/bin/env bash
# Downloads iD's sources, icons and presets, and generates the map style bundled with the plugin.
# Usage: scripts/update.sh
set -euo pipefail

ROOT="$(cd "$(dirname "$0")/.." && pwd)"
SOURCES="$ROOT/.sources"
mkdir -p "$SOURCES"

# iD's CSS, drawing rules, textures and icons
if [ ! -d "$SOURCES/iD" ]; then
  git clone --depth 1 --filter=blob:none --sparse https://github.com/openstreetmap/iD.git "$SOURCES/iD"
else
  git -C "$SOURCES/iD" pull --ff-only
fi
git -C "$SOURCES/iD" sparse-checkout set css modules/svg modules/osm svg dist/img/pattern

# Presets and icons used by iD (versions from its package.json)
npm_package() { # folder, package, version
  local target="$SOURCES/npm/$1" name="${2##*/}"
  [ -d "$target/package" ] && return
  mkdir -p "$target"
  curl -sfL "https://registry.npmjs.org/$2/-/$name-$3.tgz" | tar xz -C "$target"
}
npm_package _mapbox_maki_8 @mapbox/maki 8.2.0
npm_package _rapideditor_temaki_5 @rapideditor/temaki 5.13.0
npm_package _enzet_roentgen_0.16 @enzet/roentgen 0.16.0
npm_package pinhead @waysidemapping/pinhead 16.26.0
npm_package _openstreetmap_id-tagging-schema_7 @openstreetmap/id-tagging-schema 7.4.0

python3 -I "$ROOT/scripts/generate_theme.py" "$SOURCES" "$ROOT/src/main/resources"
