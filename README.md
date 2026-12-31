<p align="center">
  <img src="app/src/main/ic_launcher-playstore.png" width="104" height="104" alt="AutoCam icon">
</p>

<h1 align="center">AutoCam</h1>

<p align="center">
  <strong>A dashcam for the Geely EX5 that uses the cameras the car already has.</strong><br>
  It starts recording when you shift out of Park, stops after you park, and stays out of your way.
</p>

<p align="center">
  <img src="docs/images/recording-day.png" width="80%" alt="The page Recording: what starts and stops a recording, which cameras, how long each video is">
</p>

AutoCam is a changed version of [EVCam](https://github.com/suyunkai/EVCam) by suyunkai (@greenteacher46), made from the [English edition](https://github.com/BradTiming/EVCam) by BradTiming. It is free software under the GPL-3. What was changed, and when, is in [CHANGES.md](CHANGES.md).

> **Experimental, and not tested in your car.** No version of the car's software is supported, and AutoCam may not work in yours. The maker of the car has nothing to do with it. You use it at your own risk, without any warranty: read [No warranty, no liability](#no-warranty-no-liability) and the [known limits](#known-limits). AutoCam shows the same text at its first start, and does nothing before you accept it.

## No warranty, no liability

This is the text that AutoCam asks you to accept at its first start:

> AutoCam is a free hobby project for research and testing. The maker of your car has not made it, checked it or approved it.
>
> It was **not tested in your car**. Cars and their software differ, also between versions and regions: yours may react differently.
>
> It can fail at any moment: miss or lose recordings, drain the battery, disturb the car's screen or cause damage. Its pictures can be late, frozen or wrong: never use them instead of your mirrors, your own eyes or the car's own cameras. Do not set it up while driving. Filming is restricted in some places: follow the law where you are.
>
> **You use it entirely at your own risk.** It is provided "as is", with all its faults and without any warranty. You stay responsible for the car, for your driving and for the safety of everyone in and around the car.
>
> To the fullest extent the law allows, the authors are not liable for any injury, death, damage, loss, cost or fine, direct or indirect, whatever the cause, including negligence, even if they were told it could happen. If others make a claim because of how you used AutoCam, you answer for it, not the authors.

More about the side cameras, from EVCam: [DISCLAIMER.md](DISCLAIMER.md).

## What it does

- **Records by itself.** It follows the gear: out of Park it records, and some seconds after you park it stops. You don't open anything.
- **All four cameras** (front, rear, left, right), each in its own video, with the date and time in the picture. No sound.
- **Makes room by itself.** The oldest videos go when the space you give it is used up. In the car or on a USB stick.
- **Survives a power cut.** If the power goes in the middle of a video, that video is repaired at the next start. Only the last few seconds are missing.
- **Plays a drive on.** Videos lists your drives by day, plays all cameras together, and goes on from one video to the next.
- **To your phone:** scan a code and copy a video over Wi-Fi. No account, no cloud.
- **Straight pictures.** The cameras see very wide, which bends straight things. *Straighten* turns that into a normal, level picture on Live cameras, the side camera windows, Videos and Photos. You choose how much it shows, from Natural to Widest, by comparing the views next to each other with your own cameras' pictures. One view for all cameras, or one for each. Your own car and its number plate stay out of the picture, unless you choose With car. A soft backdrop fills the places where the camera has no picture. In another car the last choice is called Everything and shows the camera's whole picture. The files stay as the camera recorded them.
- **Says when a camera is held by the car.** The others go on recording, and in an EX5 AutoCam can try to get it back (see below).
- **Side cameras** (off until you switch them on): indicate, and the camera on that side appears in a window over the map. An EX5 may show its own view when you indicate at low speed. AutoCam's window then stays closed, so you don't see the same side twice. In Settings you can have both next to each other, or switch the car's own view off while indicating and see only AutoCam.
- **Steering-wheel key** (off until you switch it on): the custom key opens the cameras as one large picture.
- **Sentry mode** (off until you switch it on): goes on recording while the car is parked. It uses the car's battery, several kWh in a full day, and stops at the level you set.
- **Telegram** (off until you set it up): ask your car for a photo or a video from anywhere. It obeys only the people you list. An empty list means nobody.

| | |
|---|---|
| ![Live cameras by night](docs/images/live-night.png) | ![Side cameras](docs/images/side-day.png) |
| Live cameras, here with the two cameras of an emulator. The car shows four. | Side cameras: drag the windows to where you want them. |
| ![Videos](docs/images/videos-night.png) | ![Sentry mode](docs/images/sentry-day.png) |
| Your drives by day, all cameras together. | Sentry mode, and what it may use of the battery. |

All pictures are from an Android emulator, not from a car.

**What leaves the car:** nothing, unless you ask for it. EVCam's update check, log upload and picture download are not in AutoCam. Copying to your phone stays on your Wi-Fi. The Telegram control talks to Telegram once you enter your own bot's key. "Show on a map", when you set a home place for sentry mode, fetches a few map pictures from OpenStreetMap.

## Will it work in my car?

| Your car | What to expect |
|---|---|
| **Geely EX5** | AutoCam is made for this model, but its software differs between versions and regions, even where the version has the same name. Some things may not work in yours, or nothing at all. The page App, *Credits and licence*, says whether AutoCam recognises the car. |
| **Another car or tablet** | Recording by hand, videos, photos and copying to your phone, if Android offers its cameras to apps. Many cars don't. |

In a car it doesn't recognise as an EX5, AutoCam **never writes anything to the car**. It only listens, and it says what isn't possible:

| Function | On an EX5 | Elsewhere |
|---|---|---|
| Record when you leave Park | yes | Only if the car has the same local vehicle service. If not, you record by hand, or switch on "Record the whole time the screen is on". |
| Cameras | four, in the right places | As many as there are: 4, 2 or 1. With four, the names (front, rear, left, right) follow the EX5's order and may be wrong: change them in Picture, *Which camera is which*. |
| Straighten | on, with the lens of the EX5's cameras | Off. Switch it on and set how wide each camera sees. |
| Side cameras | when you indicate, or all the time | Needs four cameras. "When you indicate" needs the vehicle service. |
| Sentry mode | records in Park, can keep the car awake | Without the vehicle service it records all the time. It never keeps the car awake. |
| Steering-wheel key | yes | not offered |

None of this is a promise: any car may behave differently.

## Install

The car's ADB has to be open once. The EX5 does not open ADB by itself, and how to do that is outside this project. Owners' groups for the car are the place to ask.

**1. Get the APK.** Take it from this repository's Releases, or [build it](#build-it-yourself).

**2. Install it** in any way that works in your car: an app store, a file manager, or `adb install -r AutoCam.apk` from a computer.

**3. Open AutoCam**, read and accept the text, and tap **Allow all** after the welcome, while ADB is still open. AutoCam then gives itself what it needs. Opening it once is needed anyway: Android starts a new app by itself only after that.

If ADB is closed, AutoCam says so. Open it and tap **Allow all** again, under App, *Permissions*. There you can also allow things one by one, as far as your car has the settings pages for it.

**Update:** install the new APK the same way. Your settings and videos stay. That works only if both APKs are signed by the same person: to change from one to the other, uninstall first.

**Remove:** uninstall it as any app. Your videos stay in `DCIM/AutoCam_Video`.

### A picture is black, or in the wrong place

The car doesn't always list its cameras under the same numbers. AutoCam finds the front, rear, left and right one by itself each time. If a picture is still black or in the wrong place, open Picture, *Which camera is which*, and pick another camera for it, with the live picture next to it. *Let AutoCam find them* undoes your choice.

If that doesn't help, open App, *If recordings fail*, save a log and attach it to an issue here. Look through it first: it holds the times of your recordings and, if you use Telegram, your chat number and messages.

### When the car holds a camera

After a start of the car's screen system, its own software can keep one camera for itself, so that no app gets a picture from it. AutoCam then shows "Held by the car" on that camera. In an EX5 it also tries to repair this without a tap from you: at most once per start of the screen system, only in Park, only while nothing is recording, and only if the car's ADB is open at that moment. It then starts the car's camera service again (`setprop ctl.restart vendor.camera-provider-2-4`). If that doesn't help, restart the car's screen system.

### What "Allow all" does

It talks to the ADB of the car's own screen system (`127.0.0.1`, ports 5566 and 5555), only when you tap it, and runs the commands below for AutoCam alone. It never opens ADB. You can also run them from a computer with [`adb`](https://developer.android.com/tools/releases/platform-tools). On Windows, in this folder:

```powershell
.\install.ps1 -Apk AutoCam.apk -Car 192.0.2.10:5566
```

Put your car's own address there. Leave `-Car` out if `adb devices` already shows the car.

Or type them yourself, on any computer:

```bash
adb install -r -g --user current AutoCam.apk
adb shell appops set --user current com.github.autocam SYSTEM_ALERT_WINDOW allow
adb shell appops set --user current com.github.autocam MANAGE_EXTERNAL_STORAGE allow
adb shell appops set --user current com.github.autocam GET_USAGE_STATS allow
adb shell dumpsys deviceidle whitelist +com.github.autocam
```

| Command | Why |
|---|---|
| `install -g` | Camera, files and location. Location is only used for sentry mode's "Pause at home". |
| `SYSTEM_ALERT_WINDOW` | To start recording while you use another app, and for the side camera windows. |
| `MANAGE_EXTERNAL_STORAGE` | To save videos, also on a USB stick, and to delete the oldest. |
| `GET_USAGE_STATS` | To see when the car's own 360° view is open, so that AutoCam never covers it. |
| `deviceidle whitelist` | So that Android doesn't stop AutoCam in the background. |

If the app Carkit is installed too, "Allow all" also gives `READ_LOGS`. Sentry mode reads one thing with it: whether Carkit is keeping the car awake.

## The Telegram control

Off until you set it up, on the page **Phone**:

1. In Telegram, open a chat with **BotFather** and send `/newbot`. It answers with a key. Enter it in AutoCam.
2. Switch the control on, and send your own bot any message. It answers with your Telegram number.
3. Enter that number at **Who may send commands**. **Until you do, the bot obeys nobody.**

Then `/photo`, `/record 30` (a video of 30 seconds), `/start_rec`, `/stop_rec`, `/status` and `/help` work, while the car's screen system is on and has internet. People who are not on the list get their own number as an answer, and nothing else.

## Known limits

- **It may not work in your car.** Other EX5s may behave differently. If something doesn't work, please open an issue and say what the page App, *Credits and licence*, calls your car.
- **After a power cut,** the last few seconds of a video may be missing, or more.
- **Sentry mode uses the car's battery.** It may not keep your car awake all night, and it may affect the climate control: if that was on when you left, the car may switch it on again, so switch it off before you get out. Look at the battery after the first night.
- **The side cameras add to your mirrors and a look over your shoulder. They don't replace them.** The picture is late by a fraction of a second and can freeze. Read the [disclaimer](DISCLAIMER.md).
- **Between two videos, about 0.1 seconds are missing.** No sound is recorded.
- **Cameras that are mounted turned,** as in many tablets: the live pictures are right, but the videos are stretched and the date in them stands on its side.
- **Filming in public** is restricted in some countries, above all from a parked car. Check the rules where you drive.

## Build it yourself

You need JDK 17 or later and the Android SDK with platform 36 (set `ANDROID_HOME`, or `sdk.dir` in `local.properties`). The first build downloads Gradle 9.1.0 and the libraries.

To try it:

```bash
./gradlew :app:assembleDebug          # Windows: .\gradlew.bat :app:assembleDebug
```

The APK is in `app/build/outputs/apk/debug/`, signed with the test key of your own computer.

To give it to others, or to keep updating it, sign it with a key of your own. Make one once, and keep it safe: without it you cannot update what you have installed.

```bash
keytool -genkeypair -keystore my.p12 -storetype PKCS12 -alias autocam -keyalg RSA -keysize 3072 -validity 10000
```

Then name it in the environment and build:

```bash
export AUTOCAM_KEYSTORE=/full/path/my.p12
export AUTOCAM_KEY_ALIAS=autocam
export AUTOCAM_KEYSTORE_PASSWORD=your-password
./gradlew :app:assembleRelease
```

In PowerShell: `$env:AUTOCAM_KEYSTORE = 'C:\full\path\my.p12'`, and so on. The APK is in `app/build/outputs/apk/release/`. No key is part of this repository. The key and the build folder are ignored by git.

`./gradlew :app:testDebugUnitTest` runs the tests that need no device.

**Where things are:** `drive/` reads the car and decides when to record. `drive/ThisCar.java` says what counts as an EX5, and `drive/DriveSignalSource.java` holds the only four values AutoCam may ever write to one. `camera/` records, `storage/` and `transfer/` keep and copy the files, `ui/` is the screens. The Java package is still `com.kooo.evcam`, as in EVCam. The app's ID is `com.github.autocam`, so both can be installed.

## Credits

- **[EVCam](https://github.com/suyunkai/EVCam)** by suyunkai (@greenteacher46), with work by Ghost3972 and others: the cameras, the recorder and the way to the car's signals come from there.
- **[English edition of EVCam](https://github.com/BradTiming/EVCam)** by BradTiming: the version AutoCam started from (commit `046c2d5`, EVCam 1.6.6). Its README is kept as [docs/EVCam-README.md](docs/EVCam-README.md).
- **Side cameras:** after ideas and work by StarshipSeen (星星舰见) and AbuCoder, both on Douyin.
- **Map:** © [OpenStreetMap](https://www.openstreetmap.org/copyright) contributors.

## Licence

AutoCam and EVCam are free software: you can redistribute them and/or modify them under the terms of the GNU General Public License, version 3, as published by the Free Software Foundation. They come **without any warranty**. The full text is in [LICENSE](LICENSE). If you pass on an APK, pass on its source code and this licence too.

*Geely, EX5 and Flyme Auto are names of their owners. AutoCam is not connected with them.*
