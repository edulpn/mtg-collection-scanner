# mtg-collection-scanner

A free, open-source Magic: The Gathering collection scanner for Android (iOS later), built with
Kotlin Multiplatform and Compose Multiplatform.

- Scans sleeved cards to the exact printing, including in a fixed scanning stand under ambient light.
- Scan a deck once and it is in your collection, already in the deck.
- Every physical copy lives in exactly one place (a folder, a deck, or Unsorted), and moving cards between them is cheap.

Status: design. See [the design spec](docs/superpowers/specs/2026-11-29-mtg-collection-scanner-design.md).

## Legal

Licensed under the [GNU General Public License v3.0](LICENSE).

Card data and images come from [Scryfall](https://scryfall.com). This project is not affiliated with or endorsed by
Scryfall.

This app is unofficial Fan Content permitted under the Fan Content Policy. It is not approved or endorsed by Wizards.
Portions of the materials used are property of Wizards of the Coast. ©Wizards of the Coast LLC.

## Building

Requirements: any JDK 17 or newer to launch Gradle (`JAVA_HOME` set) and the Android SDK with platform 37. The build itself runs on Temurin 21, which Gradle downloads if it is missing. Xcode is only needed for iOS targets.

```bash
./gradlew jvmTest                      # all shared unit tests, fast
./gradlew :androidApp:installDebug     # install on a connected phone
./gradlew check                        # everything CI runs (on macOS this also runs iOS simulator tests)
```
