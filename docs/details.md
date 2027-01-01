# AutoCam in detail

How to install it, in short: the [README](../README.md#get-started).

## What it does

- **Records by itself.** It follows the gear: out of Park it records, and some seconds after you park it stops. You don't open anything.
- **All four cameras** (front, rear, left, right), each in its own video, with the date and time in the picture. No sound.
- **Makes room by itself.** The oldest videos go when the space you give it is used up. In the car or on a USB stick.
- **Survives a power cut.** If the power goes in the middle of a video, that video is repaired at the next start. Only the last few seconds are missing.
- **Plays a drive on.** Videos lists your drives by day, plays all cameras together, and goes on from one video to the next.
- **To your phone:** scan a code and copy a video over Wi-Fi. No account, no cloud.
- **Straight pictures.** The cameras see very wide, which bends straight things. *Straighten* turns that into a normal, level picture on Live cameras, the side camera windows, Videos and Photos. You choose how much it shows, from Natural to Widest, by comparing the views next to each other with your own cameras' pictures. One view for all cameras, or one for each. Your own car and its number plate stay out of the picture, unless you choose With car. A soft backdrop fills the places where the camera has no picture. In another car the last choice is called Everything and shows the camera's whole picture. The files stay as the camera recorded them.
- **Says when a camera is held by the car.** The others go on recording, and in an EX5 AutoCam can try to get it back ([more](#when-the-car-holds-a-camera)).
- **Side cameras** (off until you switch them on): indicate, and the camera on that side appears in a window over the map. An EX5 may show its own view when you indicate at low speed. AutoCam's window then stays closed, so you don't see the same side twice. In Settings you can have both next to each other, or switch the car's own view off while indicating and see only AutoCam.
- **Steering-wheel key** (off until you switch it on): the custom key opens the cameras as one large picture.
- **Sentry mode** (off until you switch it on): goes on recording while the car is parked. It uses the car's battery, several kWh in a full day, and stops at the level you set.
- **Telegram** (off until you set it up): ask your car for a photo or a video from anywhere. It obeys only the people you list. An empty list means nobody.

## Will it work in my car?

| Your car | What to expect |
|---|---|
| **Geely EX5** | AutoCam is made for this model, but its software differs between versions and regions, even where the version has the same name. Some things may not work in yours, or nothing at all. The page App, *Credits and licence*, says whether AutoCam recognises the car. |
| **Another car or tablet** | Recording by hand, videos, photos and copying to your phone, if Android offers its cameras to apps. Many cars don't. |

In a car it doesn't recognise as an EX5 (the Starray may be one of them), AutoCam **never writes anything to the car**. It only listens, and it says what isn't possible:

| Function | On an EX5 | Elsewhere |
|---|---|---|
| Record when you leave Park | yes | Only if the car has the same local vehicle service. If not, you record by hand, or switch on "Record the whole time the screen is on". |
| Cameras | four, in the right places | As many as there are: 4, 2 or 1. With four, the names (front, rear, left, right) follow the EX5's order and may be wrong: change them in Picture, *Which camera is which*. |
| Straighten | on, with the lens of the EX5's cameras | Off. Switch it on and set how wide each camera sees. |
| Side cameras | when you indicate, or all the time | Needs four cameras. "When you indicate" needs the vehicle service. |
| Sentry mode | records in Park, can keep the car awake | Without the vehicle service it records all the time. It never keeps the car awake, so the settings for the battery level and the number of hours are not there. Recording ends when the car switches its screen system off. |
| Steering-wheel key | yes | not offered |

None of this is a promise: any car may behave differently.

## When the car holds a camera

After a start of the car's screen system, its own software can keep one camera for itself, so that no app gets a picture from it. AutoCam then shows "Held by the car" on that camera. In an EX5 it also tries to repair this without a tap from you: at most once per start of the screen system, only in Park, only while nothing is recording, and only if the car's ADB is open at that moment. It then starts the car's camera service again (`setprop ctl.restart vendor.camera-provider-2-4`). If that doesn't help, restart the car's screen system.

## What "Allow all" does

It talks to the ADB of the car's own screen system (`127.0.0.1`, ports 5566 and 5555), only when you tap it, and runs the commands below for AutoCam alone. It never opens ADB. You can also run them from a computer with [`adb`](https://developer.android.com/tools/releases/platform-tools). On Windows, in the main folder of this repository:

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
