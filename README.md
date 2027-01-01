<p align="center">
  <img src="app/src/main/ic_launcher-playstore.png" width="104" height="104" alt="AutoCam icon">
</p>

<h1 align="center">AutoCam</h1>

<p align="center">
  <strong>A dashcam for the Geely EX5 that uses the cameras the car already has.</strong><br>
  It starts recording when you shift out of Park, stops after you park, and stays out of your way.
</p>

<p align="center"><a href="#get-started"><strong>Get started</strong></a></p>

<p align="center">Apps for the EX5: <a href="https://github.com/carkit-apps/Carstick">Carstick</a> · <a href="https://github.com/carkit-apps/Carkit">Carkit</a> · <strong>AutoCam</strong> · <a href="https://github.com/carkit-apps/AutoTether">AutoTether</a></p>

<p align="center">
  <img src="docs/images/recording-day.png" width="80%" alt="The page Recording: what starts and stops a recording, which cameras, how long each video is">
</p>

> **Experimental, and not tested in your car.** It may not work in yours, and you use it at your own risk: read [No warranty, no liability](#no-warranty-no-liability) first.

## Get started

> **Before you start:** your car has to accept apps from a computer. That setting is called *wireless ADB*, and you open it in the car yourself. How to do that is not part of this project: owners' groups for the EX5 are the place to ask.

1. **On a Windows computer**, download [Carstick.exe](https://github.com/carkit-apps/Carstick/releases/latest) and start it. If Windows says that it doesn't know the app, click *More info*, then *Run anyway*.
2. **Connect:** put the car and the computer on the same Wi-Fi, then click **Connect to the car**. If the car asks "Allow USB debugging?", tick *Always allow* and tap *Allow*.
3. **Install:** click **Install** next to AutoCam.
4. **In the car**, open AutoCam once and accept its text. From then on it records by itself when you drive.

No Windows computer, or something doesn't work? See [Help](#help).

## What it does

- **Records by itself,** with the front, rear, left and right camera. You don't open anything.
- **Makes room by itself.** The oldest videos go when the space you give it is used up, in the car or on a USB stick.
- **Plays your drives,** sorted by day, with all cameras together.
- **To your phone:** scan a code and copy a video over Wi-Fi. No account, no cloud.
- **Straight pictures** instead of the round look of the car's cameras. You choose how much you see.

Off until you switch them on:

- **Side cameras:** indicate, and the camera on that side appears over the map.
- **Sentry mode:** goes on recording while the car is parked. It uses the car's battery.
- **Steering-wheel key:** opens the cameras as one large picture.
- **Telegram:** ask your car for a photo or a video from anywhere. [How to set it up](docs/details.md#the-telegram-control)

| | |
|---|---|
| ![Live cameras by night](docs/images/live-night.png) | ![Side cameras](docs/images/side-day.png) |
| Live cameras, here with the two cameras of an emulator. The car shows four. | Side cameras: drag the windows to where you want them. |
| ![Videos](docs/images/videos-night.png) | ![Sentry mode](docs/images/sentry-day.png) |
| Your drives by day, all cameras together. | Sentry mode, and what it may use of the battery (those settings are there in an EX5 only). |

All pictures are from an Android emulator, not from a car.

**What leaves the car:** nothing, unless you ask for it. EVCam's update check, log upload and picture download are not in AutoCam. Copying to your phone stays on your Wi-Fi. The Telegram control talks to Telegram once you enter your own bot's key. "Show on a map", when you set a home place for sentry mode, fetches a few map pictures from OpenStreetMap.

## More for your EX5

Free apps that go well together. Take one, or all of them.

| | | |
|---|---|---|
| <a href="https://github.com/carkit-apps/Carstick"><img src="https://raw.githubusercontent.com/carkit-apps/Carstick/main/branding/png/logo-128.png" width="56" alt=""></a> | **[Carstick](https://github.com/carkit-apps/Carstick)** | The app store for your EX5, on a Windows computer. **Start here:** it installs all the others with one click. |
| <a href="https://github.com/carkit-apps/Carkit"><img src="https://raw.githubusercontent.com/carkit-apps/Carkit/main/docs/icon.png" width="56" alt=""></a> | **[Carkit](https://github.com/carkit-apps/Carkit)** | Everyday extras: charge limit, Android Auto that reconnects by itself, cooling, lights, loudspeaker, Home Assistant. |
| <a href="https://github.com/carkit-apps/AutoTether"><img src="https://raw.githubusercontent.com/carkit-apps/AutoTether/main/docs/icon.png" width="56" alt=""></a> | **[AutoTether](https://github.com/carkit-apps/AutoTether)** | Your phone's internet on the car's screen, while Android Auto runs. |

## Help

**A picture is black, or in the wrong place.** Open Picture, *Which camera is which*, and pick another camera for it. *Let AutoCam find them* undoes your choice.

**It doesn't record.** Open App, *Permissions*, and tap **Allow all** while the car's wireless ADB is open. Carstick normally does this for you.

**Still stuck?** Open App, *If recordings fail*, save a log and attach it to an [issue](https://github.com/carkit-apps/AutoCam/issues). Look through it first: it holds the times of your recordings and, if you use Telegram, your chat number and messages.

**No Windows computer?** Download the APK file from the [release page](https://github.com/carkit-apps/AutoCam/releases/latest) and install it any way that works in your car. Then open AutoCam and tap **Allow all**, while wireless ADB is still open.

**Update:** click *Update* in Carstick, or install the new APK over the old one. Your settings and videos stay.

**Remove:** uninstall it as any app. Your videos stay in `DCIM/AutoCam_Video`.

**More:** [other cars, permissions, all functions in detail, building it yourself](docs/details.md).

## Known limits

- **It may not work in your car.** Other EX5s may behave differently. If something doesn't work, please open an issue and say what the page App, *Credits and licence*, calls your car.
- **After a power cut,** the last few seconds of a video may be missing, or more.
- **Sentry mode uses the car's battery.** It may not keep your car awake all night, and it may affect the climate control: if that was on when you left, the car may switch it on again, so switch it off before you get out. Look at the battery after the first night.
- **The side cameras add to your mirrors and a look over your shoulder. They don't replace them.** The picture is late by a fraction of a second and can freeze. Read the [disclaimer](DISCLAIMER.md).
- **Between two videos, about 0.1 seconds are missing.** No sound is recorded.
- **Cameras that are mounted turned,** as in many tablets: the live pictures are right, but the videos are stretched and the date in them stands on its side.
- **Filming in public** is restricted in some countries, above all from a parked car. Check the rules where you drive.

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


## Credits

AutoCam is a changed version of [EVCam](https://github.com/suyunkai/EVCam). What was changed, and when, is in [CHANGES.md](CHANGES.md).

- **[EVCam](https://github.com/suyunkai/EVCam)** by suyunkai (@greenteacher46), with work by Ghost3972 and others: the cameras, the recorder and the way to the car's signals come from there.
- **[English edition of EVCam](https://github.com/BradTiming/EVCam)** by BradTiming: the version AutoCam started from (commit `046c2d5`, EVCam 1.6.6). Its README is kept as [docs/EVCam-README.md](docs/EVCam-README.md).
- **Side cameras:** after ideas and work by StarshipSeen (星星舰见) and AbuCoder, both on Douyin.
- **Map:** © [OpenStreetMap](https://www.openstreetmap.org/copyright) contributors.

## Licence

AutoCam and EVCam are free software: you can redistribute them and/or modify them under the terms of the GNU General Public License, version 3, as published by the Free Software Foundation. They come **without any warranty**. The full text is in [LICENSE](LICENSE). If you pass on an APK, pass on its source code and this licence too.

*Geely, EX5 and Flyme Auto are names of their owners. AutoCam is not connected with them.*
