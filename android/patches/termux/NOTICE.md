Ces correctifs viennent du projet Termux
(https://github.com/termux/termux-packages, dossier packages/qemu-system-x86-64-headless,
commit 7bff2ed716d71d3add7b56c0cc91be517afaeb32).

Modifications pour AIR Box :
- 0001 (chemins Termux) et 0018 (libnfs) non repris ;
- 0016 : `__TERMUX__` remplacé par `__ANDROID__`, ajout des includes `malloc.h` et `android/api-level.h` ;
- `@TERMUX_PREFIX@` est remplacé au moment de la compilation par le dossier de l'appli AIR Box.

Ils ne sont appliqués que pendant la compilation Android (android/scripts/build-qemu-android.sh).
