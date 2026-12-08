# VPX Plus

A pinball app for Android, built on the newest Visual Pinball engine (open source, GPL).

## Get the app
Open **Releases** on this page and download the newest `VPX-Plus-….apk` on your phone, then install it.
Each new build updates the previous one in place.

## How it's built
Every change to this repository starts a build on GitHub's servers (the **Actions** tab):
1. The Visual Pinball engine is downloaded at the version in `engine.lock`.
2. VPX Plus engine changes (`engine-patches/`, `engine-src/`) are applied.
3. The engine and the app (`app/`) are compiled and signed with the key in `signing/`.
4. The APK is published under **Releases**.

The first build takes about an hour; later builds reuse the compiled libraries and are much faster.

No tables, ROMs or personal files are stored here.
