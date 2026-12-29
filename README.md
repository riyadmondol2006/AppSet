<div align="center">

<img src="fastlane/metadata/android/en-US/images/icon.png" width="112" alt="AppSet app icon">

# AppSet – Per-App Settings for Android

**Give every app its own phone settings. No root needed.**

AppSet changes Android settings while an app is open and puts them back when you leave. Hide Developer options and USB debugging from a banking app, keep the screen on for a recipe, or turn a distracting app black and white.

[![Latest release](https://img.shields.io/github/v/release/riyadmondol2006/AppSet?label=release&color=0E6B4E)](https://github.com/riyadmondol2006/AppSet/releases/latest)
[![Build](https://img.shields.io/github/actions/workflow/status/riyadmondol2006/AppSet/build.yml?branch=main)](https://github.com/riyadmondol2006/AppSet/actions/workflows/build.yml)
[![Android 8.0+](https://img.shields.io/badge/Android-8.0%2B-0E6B4E)](#install)
[![License: GPL v3](https://img.shields.io/badge/license-GPL--3.0-0E6B4E)](LICENSE)

[**Download the APK**](https://github.com/riyadmondol2006/AppSet/releases/latest) · [Set it up](#set-it-up) · [Questions](#questions)

</div>

## Screenshots

<p>
<img src="fastlane/metadata/android/en-US/images/phoneScreenshots/1_apps.png" width="240" alt="AppSet app list showing which Android apps have their own settings">
<img src="fastlane/metadata/android/en-US/images/phoneScreenshots/2_profile.png" width="240" alt="Per-app settings profile that hides Developer options and USB debugging for one app">
<img src="fastlane/metadata/android/en-US/images/phoneScreenshots/3_presets.png" width="240" alt="Ready-made presets: Banking, Developer options only, Video, Gaming, Reading">
<img src="fastlane/metadata/android/en-US/images/phoneScreenshots/4_editor.png" width="240" alt="Choosing a per-app screen timeout and what happens when the app closes">
<img src="fastlane/metadata/android/en-US/images/phoneScreenshots/5_activity.png" width="240" alt="History of every setting AppSet changed and put back">
<img src="fastlane/metadata/android/en-US/images/phoneScreenshots/6_dark.png" width="240" alt="AppSet in dark theme">
</p>

## What you can do with it

| You want | AppSet can |
| --- | --- |
| A banking app that refuses to open with Developer options on | Hide Developer options, USB debugging and wireless debugging while it is open |
| An app that complains about accessibility services | Switch them off for that app only, all or just some of them |
| Videos or recipes without the screen going dark | Set a longer screen timeout and free rotation |
| Games without interruptions | Block pop-up notifications and keep the brightness steady |
| Less time in one app | Turn the screen black and white while it is open |
| An app that breaks with your private DNS | Switch private DNS off for it |
| A different refresh rate, font size, volume or animation speed per app | Set it, and get the old value back afterwards |

Anything else in Android's System, Secure and Global settings works too. Type the key, or find it with the built-in explorer.

## Features

- **Works by itself.** Open your apps as always, from the launcher, a notification or recents. AppSet reacts the moment an app comes to the front.
- **Always puts back what was there.** AppSet writes the old value down before it changes anything. A crash, a reboot or an empty battery does not make it forget.
- **Rescues Developer options.** Android wipes your animation scales, debugging and everything else on that screen if it is opened while the menu is switched off. AppSet notices and brings it all back. [More about this](#why-do-my-developer-options-keep-resetting).
- **Grace period.** Look up a code in your messages and return, without anything switching back in between.
- **Smooth hand-over.** Going from one banking app straight to another does not flick debugging on and off.
- **Settings explorer and change monitor.** Browse every key on your phone, or flip a switch and see which key it changes.
- **Optional shortcuts.** A home screen shortcut applies the settings first and opens the app second, for the rare app that checks before anything can react.
- **Quick settings tiles.** Pause AppSet, restore everything, or hide Developer options with one tap.
- **History.** See what was changed, when, and for which app.
- **Tasker, MacroDroid and Automate.** Apply, restore and pause from other apps, protected by a token.
- **Export and import** your profiles, with a preview of what a file will change.
- **Built-in updates** from GitHub, checked against the signing key before they are installed.
- **Clean Material 3 design** with light, dark and pure black themes, wallpaper colors, and layouts for phones and tablets.

No ads, no account, no tracking. [Privacy policy](PRIVACY.md).

## Install

1. Download `AppSet-x.y.z.apk` from the [latest release](https://github.com/riyadmondol2006/AppSet/releases/latest).
2. Open it and allow your browser or file manager to install apps when Android asks.

AppSet needs Android 8.0 or newer. It is tested on Android 8, 15 and 17.

## Set it up

Android protects its settings, so AppSet needs one permission that only a computer or Shizuku can give. You do this once.

**With a computer**

1. On the phone, turn on USB debugging in Developer options and connect the cable.
2. Install [platform-tools](https://developer.android.com/tools/releases/platform-tools) and run:

```bash
adb shell "pm grant com.riyadm.appset android.permission.WRITE_SECURE_SETTINGS; appops set com.riyadm.appset GET_USAGE_STATS allow"
```

**Without a computer**

Install and start [Shizuku](https://shizuku.rikka.app/), then tap *Allow with Shizuku* in AppSet.

> On Xiaomi, Redmi and POCO also turn on *USB debugging (Security settings)*. On Oppo, Realme and OnePlus turn on *Disable permission monitoring*.

Then turn on *App detection* in AppSet, pick an app, tap *Add settings*, and choose a preset. That is all: from now on just open the app.

## Questions

### Does AppSet need root?

No. One adb command or Shizuku is enough.

### How do I hide Developer options from a banking app?

Pick the app in AppSet and add the *Banking* preset. From then on just open the app as always. If you use Shizuku, take *Developer options only* instead, because Shizuku stops when USB debugging goes off.

### Will it make every banking app work?

No. AppSet changes settings. It does not hide root, an unlocked bootloader or a custom ROM, and it does not get around Play Integrity.

### Why do my Developer options keep resetting?

The Developer options screen resets everything on it when it becomes visible while the menu is switched off. That happens easily: an app or a command hides the menu, and the screen is still open in the background. Going back to it is enough. Your animation speed, USB debugging, *Stay awake* and the rest are gone.

AppSet saves a copy before it hides the menu, notices the reset, and puts the values back within seconds. With Shizuku it also closes the leftover screen, so the reset cannot happen at all. A few options live outside Android's settings, such as the mock location app and the background process limit. No app can bring those back.

### What about Android 17?

Android 17 always tells apps that Developer options and USB debugging are off, even when they are on. Apps that only ask for these two should open without any help. It hides the real values from AppSet too, so under *Settings* you can say what is normal for you. With Shizuku running, AppSet can see them itself.

### Accessibility service or usage access?

Turn on both. Accessibility notices an app the moment it opens. Usage access never misses a switch. If a banking app objects to accessibility services, usage access alone works too and reacts up to a second later. AppSet only looks at which app is in front. It does not read your screen.

### Which settings need Shizuku?

Android keeps some System keys to itself, for example `peak_refresh_rate` and `show_touches`. AppSet marks the ones it knows.

### How do I use it with Tasker?

Turn on *Allow Tasker and similar apps* in the settings and send a broadcast:

| Field | Value |
| --- | --- |
| Action | `com.riyadm.appset.action.APPLY`, `.RESTORE`, `.PAUSE` or `.RESUME` |
| Package | `com.riyadm.appset` |
| Class | `com.riyadm.appset.session.AutomationReceiver` |
| Extras | `token` (required), `package` (the app, needed for APPLY), `minutes` (for PAUSE) |

## Build it yourself

```bash
git clone https://github.com/riyadmondol2006/AppSet.git
cd AppSet
./gradlew :app:assembleDebug
```

AppSet is written in Kotlin with Jetpack Compose. [CONTRIBUTING.md](CONTRIBUTING.md) explains how it is put together.

## License

[GPL-3.0](LICENSE). The Figtree typeface is licensed under the [SIL Open Font License](licenses/Figtree-OFL.txt).
