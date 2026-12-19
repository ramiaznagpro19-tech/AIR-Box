#!/usr/bin/env bash
# AIR Box - compile le moteur (QEMU, cible x86_64-softmmu) pour Android arm64.
#
# Utilise :
#   - le NDK Android (variable ANDROID_NDK_HOME ou ANDROID_NDK_LATEST_HOME)
#   - les bibliothèques déjà compilées pour Android par Termux
#     (glib, pixman, libslirp...), téléchargées depuis packages.termux.dev
#   - les correctifs Android de Termux (android/patches/termux), appliqués
#     seulement pendant la compilation : le code source du dépôt n'est pas modifié
#     dans git.
#
# Résultat : $OUT/jniLibs/arm64-v8a/*.so  et  $OUT/assets/pc-bios/
set -euo pipefail

ROOT=$(cd "$(dirname "$0")/../.." && pwd)
OUT=${OUT:-$ROOT/build-android}
API=${API:-24}
NDK=${ANDROID_NDK_HOME:-${ANDROID_NDK_LATEST_HOME:-}}
APP_ID=com.airbox.app
APP_PREFIX=/data/data/$APP_ID/files/usr
TRIPLE=aarch64-linux-android
TERMUX_PREFIX=/data/data/com.termux/files/usr
TERMUX_REPO=${TERMUX_REPO:-https://packages-cf.termux.dev/apt/termux-main}
JOBS=${JOBS:-$(nproc)}

[ -n "$NDK" ] && [ -d "$NDK" ] || { echo "::error::NDK Android introuvable"; exit 1; }
TC=$NDK/toolchains/llvm/prebuilt/linux-x86_64
CC=$TC/bin/${TRIPLE}${API}-clang
CXX=$TC/bin/${TRIPLE}${API}-clang++

mkdir -p "$OUT"/{debs,deps,bin,lib,jniLibs/arm64-v8a}
DEPS=$OUT/deps
P=$DEPS$TERMUX_PREFIX

# ---------------------------------------------------------------- 1. dépendances
echo "== 1/5 Téléchargement des bibliothèques Android (Termux)"
curl -fsSL "$TERMUX_REPO/dists/stable/main/binary-aarch64/Packages" -o "$OUT/Packages"
fetch() {
  local pkg=$1 fn
  fn=$(awk -v p="$pkg" '$1=="Package:"{cur=$2} cur==p && $1=="Filename:"{print $2; exit}' "$OUT/Packages")
  [ -n "$fn" ] || { echo "::error::paquet Termux introuvable : $pkg"; exit 1; }
  echo "   $pkg <- $fn"
  curl -fsSL "$TERMUX_REPO/$fn" -o "$OUT/debs/$pkg.deb"
  rm -rf "$OUT/debs/x" && mkdir "$OUT/debs/x"
  (cd "$OUT/debs/x" && ar x "../$pkg.deb" && tar xf data.tar.* -C "$DEPS")
}
for pkg in glib libffi libiconv pcre2 libandroid-support zlib libpixman libslirp libc++; do
  fetch "$pkg"
done

# ---------------------------------------------------------------- 2. outils
echo "== 2/5 Outils de compilation croisée"
for t in ar nm ranlib strip objcopy readelf; do ln -sf "$TC/bin/llvm-$t" "$OUT/bin/$TRIPLE-$t"; done
cat > "$OUT/bin/$TRIPLE-pkg-config" <<EOF
#!/bin/sh
export PKG_CONFIG_LIBDIR="$P/lib/pkgconfig:$P/share/pkgconfig"
export PKG_CONFIG_SYSROOT_DIR="$DEPS"
unset PKG_CONFIG_PATH
exec pkg-config "\$@"
EOF
chmod +x "$OUT/bin/$TRIPLE-pkg-config"
export PATH="$OUT/bin:$TC/bin:$PATH"

# Correctif setjmp/longjmp de Termux (coroutines QEMU sur Android arm64)
SJ=$OUT/setjmp && rm -rf "$SJ" && mkdir -p "$SJ/private"
for s in "$ROOT"/android/patches/termux/setjmp-aarch64/{setjmp.S,private-*.h}; do
  f=$(basename "$s"); cp "$s" "$SJ/${f/-//}"
done
(cd "$SJ" && "$CC" -I. -c setjmp.S -o setjmp.o && llvm-ar cr "$OUT/lib/libandroid-setjmp.a" setjmp.o)

# Android n'a pas de bibliothèque « rt » (tout est dans libc) : bibliothèque vide
# pour satisfaire la vérification. shm_open est fourni par le correctif 0017.
echo 'void airbox_empty_rt(void) {}' > "$OUT/lib/empty.c"
"$CC" -c "$OUT/lib/empty.c" -o "$OUT/lib/empty.o" && llvm-ar cr "$OUT/lib/librt.a" "$OUT/lib/empty.o"

# ---------------------------------------------------------------- 3. correctifs
echo "== 3/5 Correctifs Android (Termux)"
cd "$ROOT"
if [ ! -f "$OUT/.patched" ]; then
  for f in android/patches/termux/*.patch; do
    echo "   $f"
    sed "s|@TERMUX_PREFIX@|$APP_PREFIX|g" "$f" | patch -p1 --forward -s
  done
  touch "$OUT/.patched"
fi

# ---------------------------------------------------------------- 4. compilation
echo "== 4/5 Compilation du moteur AIR Box (x86_64)"
B=$OUT/qemu-build && mkdir -p "$B" && cd "$B"
"$ROOT/configure" \
  --cross-prefix=$TRIPLE- \
  --cc="$CC" --cxx="$CXX" --objcc="$CC" --host-cc=gcc \
  --extra-ldflags="-L$P/lib -Wl,-rpath-link,$P/lib -L$OUT/lib -l:libandroid-setjmp.a -llog" \
  --target-list=x86_64-softmmu \
  --without-default-features \
  --enable-tcg --enable-slirp --enable-vnc --enable-pixman \
  --with-coroutine=sigaltstack \
  --disable-fdt --disable-docs --disable-werror \
  --disable-guest-agent --disable-tools \
  --enable-trace-backends=nop
make -j"$JOBS"

# ---------------------------------------------------------------- 5. paquetage
echo "== 5/5 Préparation des fichiers pour l'APK"
J=$OUT/jniLibs/arm64-v8a
rm -f "$J"/*
# Le binaire est rangé comme « bibliothèque » pour qu'Android accepte de l'exécuter.
cp "$B/qemu-system-x86_64" "$J/libairbox.so"

# Copie récursive des bibliothèques nécessaires (DT_NEEDED) depuis Termux.
# Android n'installe que des fichiers nommés lib*.so : les noms du type
# libxxx.so.0 sont renommés libxxx_0.so et les références corrigées (patchelf).
SYSTEM_LIBS="libc.so libm.so libdl.so liblog.so libz.so libandroid.so"
declare -A done_lib
queue=("$J/libairbox.so")
while [ ${#queue[@]} -gt 0 ]; do
  cur=${queue[0]}; queue=("${queue[@]:1}")
  for n in $(llvm-readelf -d "$cur" | sed -n 's/.*(NEEDED).*\[\(.*\)\]/\1/p'); do
    case " $SYSTEM_LIBS " in *" $n "*) continue;; esac
    new=$n
    if [[ "$n" != *.so ]]; then new=$(echo "$n" | sed 's/\.so\./_/; s/\./_/g')".so"; patchelf --replace-needed "$n" "$new" "$cur"; fi
    [ -n "${done_lib[$new]:-}" ] && continue
    done_lib[$new]=1
    src=$(readlink -f "$P/lib/$n" 2>/dev/null || true)
    [ -f "$src" ] || { echo "::error::bibliothèque manquante : $n (demandée par $(basename "$cur"))"; exit 1; }
    cp "$src" "$J/$new"; chmod 644 "$J/$new"
    [ "$new" != "$n" ] && patchelf --set-soname "$new" "$J/$new"
    queue+=("$J/$new")
  done
done
llvm-strip --strip-unneeded "$J"/*.so || true
ls -la "$J"

# Micrologiciels (BIOS, ROM réseau, VGA...) et cartes clavier
FW=$OUT/assets/pc-bios
rm -rf "$FW" && mkdir -p "$FW"
# Seulement ce qui sert à un PC x86 (BIOS, VGA, ROM réseau, démarrage direct).
for pat in 'bios*.bin' 'vgabios*.bin' kvmvapic.bin 'linuxboot*.bin' 'multiboot*.bin' pvh.bin \
           'efi-*.rom' 'pxe-*.rom' qboot.rom; do
  for f in "$ROOT"/pc-bios/$pat "$B"/pc-bios/$pat; do
    if [ -f "$f" ]; then cp -f "$f" "$FW/"; fi
  done
done
# Cartes clavier (obligatoires pour l'écran VNC, sinon le moteur s'arrête)
mkdir -p "$FW/keymaps"
for d in "$B/pc-bios/keymaps" "$ROOT/pc-bios/keymaps"; do
  [ -d "$d" ] || continue
  for f in "$d"/*; do
    case "$f" in *meson.build|*.py) continue;; esac
    if [ -f "$f" ] && [ ! -e "$FW/keymaps/$(basename "$f")" ]; then cp "$f" "$FW/keymaps/"; fi
  done
done
ls "$FW/keymaps" | head
[ -s "$FW/keymaps/en-us" ] || { echo "::error::carte clavier en-us absente"; exit 1; }
du -sh "$FW"
echo "== Terminé"
