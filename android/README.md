# AIR Box pour Android

<img src="airbox-logo.png" width="128" alt="AIR Box">

AIR Box fait tourner un PC virtuel (x86_64 : Linux, anciennes versions de Windows…)
directement sur un téléphone Android arm64 (Android 7 ou plus récent).

## Récupérer l'APK

1. Onglet **Actions** du dépôt GitHub : la compilation « AIR Box - APK Android » se lance
   à chaque envoi sur `master` ou `air-box-android` (ou à la main avec *Run workflow*).
2. Quand elle est verte, l'APK est dans **Releases → AIR Box - dernière version → AIR-Box.apk**.

## Utilisation

1. *Choisir un CD (ISO)* et/ou *Créer un disque vide*.
2. Régler la mémoire et le nombre de processeurs.
3. *Démarrer* : l'écran de la machine s'ouvre (tactile = souris, clavier dans le menu de gauche).
4. La machine continue en arrière-plan ; *Arrêter* depuis l'appli ou la notification.

## Comment c'est construit

| Étape | Fichier |
|---|---|
| Correctifs Android du moteur (venant de Termux), appliqués **uniquement pendant la compilation** | `patches/termux/` |
| Compilation du moteur pour Android avec le NDK + bibliothèques Android prêtes de Termux | `scripts/build-qemu-android.sh` |
| Application (écran d'accueil, service, affichage noVNC) | `app/` |
| Compilation automatique + publication de l'APK | `../.github/workflows/airbox-android.yml` |

Le code source du moteur dans le dépôt n'est **pas modifié** : la compilation PC habituelle
(`./configure && make`) fonctionne toujours comme avant.

## Licences

- Moteur : QEMU, GPL v2 — <https://www.qemu.org>
- Correctifs Android et bibliothèques : projet Termux — <https://github.com/termux/termux-packages>
- Affichage : noVNC, MPL 2.0 — <https://github.com/novnc/noVNC>
