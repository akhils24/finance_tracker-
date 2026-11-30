# FinTrack

Private, fully offline Android spend tracker for UPI, cards and cash. See [PLAN.md](PLAN.md) for the full design.

**Privacy:** the app declares no `INTERNET` permission, so Android blocks every network call. The database is
encrypted (SQLCipher, key protected by the Android Keystore), and cloud backup is disabled.

## Build

The toolchain lives on the Projects partition (no system install needed):

| What | Where |
|---|---|
| JDK 21 (Temurin) | `~/Projects/.toolchains/jdk-21` |
| Android SDK (no emulator) | `~/Projects/.toolchains/android-sdk` |
| Gradle cache | `~/Projects/.toolchains/gradle-home` |
| Release signing key | `~/Projects/.toolchains/keys/fintrack-release.jks` |

```sh
. ~/Projects/.toolchains/env.sh
./gradlew assembleRelease
# → app/build/outputs/apk/release/app-release.apk
```

`keystore.properties` (git-ignored) points Gradle at the signing key. **Back up the `.jks` file and
`keystore.properties`**: Android only installs updates signed with the same key, so if the key is lost,
the app has to be uninstalled (after taking an in-app backup) to install a new build.

## Install on the phone

Either copy `app-release.apk` to the phone and open it (allow "Install unknown apps" for your file manager), or
with USB debugging on:

```sh
adb install -r app/build/outputs/apk/release/app-release.apk
```

## Verify there is no network access

```sh
$ANDROID_HOME/build-tools/35.0.0/aapt2 dump permissions app/build/outputs/apk/release/app-release.apk
```

The list must not contain `android.permission.INTERNET`.
