#!/bin/sh
# Construit le paquet Debian dans debian/sortie/, à partir des sources de ce dossier.
set -e
cd "$(dirname "$0")"
version=$(sed -n 's/^Version: //p' control)
tmp=$(mktemp -d); trap 'rm -rf "$tmp"' EXIT
mkdir -p "$tmp/DEBIAN" "$tmp/usr/lib/mediasort" sortie
cp control "$tmp/DEBIAN/"
cp -r paquet/usr "$tmp/"
cp -r mediasort "$tmp/usr/lib/mediasort/"
find "$tmp" -name __pycache__ -prune -exec rm -rf {} +
chmod -R u=rwX,go=rX "$tmp"
chmod 755 "$tmp/usr/bin/mediasort"
dpkg-deb --root-owner-group --build "$tmp" "sortie/mediasort_${version}_all.deb"
