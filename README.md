# MomoStack for Android

MomoStack keeps the things you mean to come back to: links, screenshots, notes and the text
inside them, in one private vault on the phone. There is no account, no sync and no MomoStack
server.

This repository is the Android app: Kotlin, Jetpack Compose, Material 3, Room, WorkManager and
Google ML Kit for on-device text recognition. The landing page lives separately at
[bilal140202.github.io/momostack](https://bilal140202.github.io/momostack/).

## Licence

**GNU General Public License v3.0.** See [LICENSE](LICENSE) for the full text.

You can use, study, change and share this app. If you distribute a modified version, the GPL
requires you to publish its source under the same licence, which is the point: nobody can take
this code, close it and sell a locked copy. The copyright holder keeps the right to license the
same code under other terms as well.

## What it does

- Share a link from any app: the app reads the page, keeps its title, description and preview
  image, strips tracking parameters from the address, and files it into one of thirteen vaults.
- Share a screenshot or pick one with Android's photo picker: ML Kit reads the text on the phone
  and the result is searchable.
- Write notes beside the links and screenshots they belong to, and export a note as `.txt`,
  `.md`, `.doc` or `.html`.
- Archive a page as an offline PDF.
- Import a browser bookmark export (the HTML file Chrome, Firefox and Edge produce):
  folders become vaults and tags, tracking parameters are stripped, and anything
  already saved is skipped instead of duplicated.
- Vault Insights shows what you actually keep — links, notes, screenshots, offline
  PDFs, most-saved sites and duplicate addresses — computed on the phone.
- A short welcome tour on first launch explains share capture, screenshot search
  and offline archiving; it can be replayed from Settings > Help & FAQs.
- Everything is stored in local SQLite databases inside the app's private storage. Android's own
  backup can copy them to the user's Google account; a manual export works without one.

## Build it

Requirements: JDK 17 and an Android SDK with platform 36 installed.

```sh
git clone https://github.com/Bilal140202/momostack-android.git
cd momostack-android
echo "sdk.dir=$ANDROID_HOME" > local.properties
./gradlew test          # unit tests
./gradlew assembleDebug # app/build/outputs/apk/debug/
```

`assembleRelease` also works and produces an **unsigned** APK unless signing material is
configured. Release builds published from this repository are signed with the maintainer's key;
see [SIGNING.md](SIGNING.md) for the certificate fingerprint so you can verify a download.

The release pipeline (`.github/workflows/release.yml`) runs on a `v*` tag: build, unit tests,
sign, checksums, GitHub Release. It signs only where the signing secrets exist, so a fork builds
unsigned instead of failing.

## Layout

```
app/src/main/java/com/momostack/app/
  data/          Room database, DAOs, repository, preferences
  ui/            MainActivity, ShareCaptureActivity, Compose screens and theme
  feature/       notes, screenshot vault, offline archive, backup, categories
  classifier/    automatic filing of a saved link
  worker/        WorkManager enrichment
  util/          URL extraction, rich text formatting
app/src/test/    unit tests for backup, classification, URL extraction, formatting
docs/            privacy, backup spec, architecture, release process
```

## Privacy

The app collects nothing itself. Two things leave the device and both are disclosed in the app's
privacy policy at [bilal140202.github.io/momostack/privacy](https://bilal140202.github.io/momostack/privacy/):
the page you chose to save, and the performance metrics Google ML Kit reports to Google. The
policy lists every permission and why it exists.

## Proprietary dependency, and app stores

The OCR uses Google ML Kit, which is proprietary. That is worth knowing before asking about
free-software app stores:

- **F-Droid's main repository:** not eligible. F-Droid builds every app from source with a
  FLOSS toolchain and forbids proprietary dependencies, so inclusion would need a build without
  ML Kit.
- **IzzyOnDroid:** its policy tolerates a proprietary component that is essential to the app's
  core function, while trackers are rejected outright. Whether ML Kit's own metrics count as
  telemetry is a call its maintainers make, not something this repository can promise.

## Contributing

Open an issue before a large change. Keep the privacy posture: no analytics, no ads, no network
call the privacy policy does not name. Builds must stay warning-free, tests must pass, and any
change to what the app sends or stores updates `docs/PRIVACY.md` and the published policy in the
same change.

---

Built and maintained with help from [Muse](https://muse.ai/join), my personal AI agent — try it via my invite (referral code `1RPZ2J`; redeem in Settings within 48 hours of joining and we both get 1 billion Muse tokens).
