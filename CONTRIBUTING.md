# Contributing

Bug reports and ideas are welcome as [issues](https://github.com/riyadmondol2006/AppSet/issues).

## Building

You need JDK 17 or newer and the Android SDK with platform 37.2.

```bash
./gradlew :app:assembleDebug
./gradlew :core:test :app:lintDebug
```

The debug build installs next to the release as `com.riyadm.appset.debug`. Give it its permissions with:

```bash
adb shell "pm grant com.riyadm.appset.debug android.permission.WRITE_SECURE_SETTINGS; appops set com.riyadm.appset.debug GET_USAGE_STATS allow"
```

## How it is put together

- **`core`** is plain Kotlin without Android. `SessionEngine` decides what to write and what to put back. Everything that could lose a user's settings lives here and has tests.
- **`app`** is the Android part, in Kotlin and Jetpack Compose. `Coordinator` runs every change through one queue, `ForegroundTracker` knows which app is in front, `AndroidSettings` reads and writes.

Two rules hold the design together:

1. The old value is on disk before a setting is changed for the first time, and it is never overwritten while AppSet holds that setting.
2. A change to the engine comes with a test that fails without it.

## Releases

A push to `main` runs the tests and publishes a signed release. This needs four repository secrets:

| Secret | Content |
| --- | --- |
| `KEYSTORE_BASE64` | The release keystore, encoded with `base64 -w0` |
| `KEYSTORE_PASSWORD` | The password of the keystore |
| `KEY_ALIAS` | The name of the key inside it |
| `KEY_PASSWORD` | The password of that key |

Without them the tests still run and no release is published. The first two parts of the version number come from `version.properties`, the last one is the number of the workflow run.
