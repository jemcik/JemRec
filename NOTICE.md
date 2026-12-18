# Third-party notices

JemRec is licensed under the Apache License, Version 2.0.

The APK carries what each library's licence asks to travel with it - the
notices and the licence texts - in `app/src/main/assets/licenses/`:
`NOTICES.txt` lists every library on the release runtime classpath (R8 keeps
fewer), with those notices. The build fails when one of them is a library
that file does not name (`checkLicenceNotices`, `app/build.gradle.kts`).

## libadb-android

Copyright 2021 Muntashir Al-Islam.
Dual licensed GPL-3.0-or-later **OR** Apache-2.0. JemRec takes it under
**Apache-2.0**, which the author explicitly offers ("Use whatever license you
need for your project"). Five of its files carry terms of their own as well,
AND the dual licence, as their SPDX headers say: BSD-3-Clause in
`AdbConnection`, `AdbProtocol` and `AdbStream` (Copyright 2013 Cameron Gutman)
and `AdbAuthenticationFailedException` (Copyright 2020 Sam Palmer), and MIT in
`PRNGFixes` (Copyright 2013 Google Inc.).

<https://github.com/MuntashirAkon/libadb-android>

Vendored, as source, in `libadb/` since 1.14: tag **3.1.1** (commit
`c849886`), built with the app. JemRec's changes are listed in
`libadb/PATCHES.md` and marked in place; every other file is the tag's. The
licence texts are in `libadb/COPYING` and `libadb/LICENSES/`, as upstream
ships them.

Note the library's own caveat, repeated here rather than buried: it has never
had a security audit.

Its dependency `spake2-android` 2.2.1, for the pairing exchange, is taken
prebuilt from JitPack. Copyright 2021 Muntashir Al-Islam, under the
**LGPL-3.0**; its C part, spake2-c, under the LGPL-3.0-or-later. That holds
BoringSSL's SPAKE2 (ISC, Copyright 2020 Google Inc.), fiat-crypto's Curve25519
code (MIT) and the GNU C Library's SHA-512 (LGPL-2.1-or-later) as well. The
APK carries the notice and the LGPL and GPL texts that the LGPL's section 4
asks for.
<https://github.com/MuntashirAkon/spake2-java>

## Bouncy Castle

Copyright 2000-2026 The Legion of the Bouncy Castle Inc. MIT licence. JemRec
uses it to assemble the ASN.1 of the self-signed X.509 certificate that
carries its ADB public key; libadb, for the pairing exchange's HKDF and
AES-GCM and the key's Base64. <https://www.bouncycastle.org/licence.html>

## Conscrypt

Copyright The Android Open Source Project, Apache-2.0. Bundled because SPAKE2
binds the pairing exchange to the TLS channel with RFC 5705 exported keying
material, and the platform's own Conscrypt is behind the hidden-API blocklist -
so without this dependency `exportKeyingMaterial` simply does not exist and
pairing cannot complete. Bundling it is what lets JemRec avoid hidden-API
exemptions altogether. <https://github.com/google/conscrypt>

## scrcpy

Copyright 2018 Genymobile; Copyright 2018-2026 Romain Vimont. Apache-2.0.
Vendored, as source, in `shellserver/`:
an audio-only fork of `scrcpy-server` at tag **v4.1**, 23 of its 90 server
files, built from source by `shellserver/build.sh`. Package names are left as
`com.genymobile.scrcpy` so that a diff against upstream is a diff.

Every modification is listed in [shellserver/PATCHES.md](shellserver/PATCHES.md)
and marked `PATCHED:` at the site. The full licence text is in
`shellserver/LICENSE-scrcpy`.

<https://github.com/Genymobile/scrcpy>

## Fonts - the Deck and Multitrack themes

Four typefaces, bundled unmodified in `app/src/main/res/font/` from
<https://github.com/google/fonts> (downloaded 2026-10-23), each under the SIL
Open Font License 1.1. The licence text of each travels in the app, in
`app/src/main/assets/licenses/`. The website wears the same looks and serves
the same files, unmodified, from `docs/fonts/` with each licence text beside
its font (`tools/build_site.py` copies both).

- **Doto** (`doto.ttf`, the LCD): Copyright 2024 The Doto Project Authors.
  <https://github.com/oliverlalan/Doto>
- **Share Tech Mono** (`share_tech_mono.ttf`, Deck's engraved labels):
  Copyright (c) 2012 Carrois Type Design, Ralph du Carrois, with Reserved
  Font Name "Share" - which is why it is used as it came, never cut down.
- **JetBrains Mono** (`jetbrains_mono.ttf`, Multitrack): Copyright 2020 The
  JetBrains Mono Project Authors. <https://github.com/JetBrains/JetBrainsMono>
- **Space Grotesk** (`space_grotesk.ttf`, Multitrack): Copyright 2020 The
  Space Grotesk Project Authors. <https://github.com/floriankarsten/space-grotesk>

## F-Droid logo - the website only

`docs/fdroid-logo.svg`, on the website's "Get it on F-Droid" button, is
F-Droid's own logo, unmodified. Copyright 2012 William Theaker, 2013 Robert
Martinez, 2015 Andrew Nayenko. Dual licensed CC-BY-SA 3.0 Unported **OR**
GPL-3.0-or-later; used here under **CC-BY-SA 3.0**. It is not part of the app.
<https://gitlab.com/fdroid/artwork>

## Material icons - the website and the notifications

The icons beside the website's reasons and privacy points, and the app's
notification icons (`app/src/main/res/drawable/ic_notify_*.xml`, since 1.16),
are Google's Material Icons, filled - the set the app's own icons come from -
their shapes copied from `src/<group>/<name>/materialicons/24px.svg` in
<https://github.com/google/material-design-icons> (read 2026-10-27,
2026-12-06 for the notifications, and 2026-12-17 for Undo's), under the
Apache License 2.0, whose text
travels in the app (`app/src/main/assets/licenses/Apache-2.0.txt`).

## GitHub mark - the website only

The GitHub mark on the website's APK button is GitHub's, as drawn in Primer
Octicons (`mark-github`, MIT, Copyright GitHub, Inc.), used to link to GitHub
as GitHub's logo guidelines allow. <https://github.com/primer/octicons>

## ShizuCallRecorder - reference only, no code taken

`kitsumed/ShizuCallRecorder` is GPL-3.0. It is a **reference for the approach
only**; no code from it is copied into JemRec, which is why JemRec can be
Apache-2.0. <https://github.com/kitsumed/ShizuCallRecorder>
