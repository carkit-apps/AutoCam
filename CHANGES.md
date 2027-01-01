# What was changed from EVCam, and when

This is the notice that section 5 of the GNU General Public License, version 3, asks for: **AutoCam is a modified version of EVCam.** It was made from the English edition, [BradTiming/EVCam](https://github.com/BradTiming/EVCam) at commit `046c2d5` (15 September 2026, EVCam 1.6.6), which in turn is made from [suyunkai/EVCam](https://github.com/suyunkai/EVCam). The changes were made in **December 2026** by the AutoCam authors. Most source files were changed.

**Taken out**

- The update check and its installer, the log upload to a server, the picture fetched at the first start, and the ADB client with its scripts.
- DingTalk, Feishu, the heartbeat server, the camera stream, and the choice of car models.
- The prebuilt library `libvhal_decoder.so`, which came without source code.

**New or rewritten**

- New name, new app ID (`com.github.autocam`) and its own signing key.
- A text about the risks to accept before the first use. Until then nothing runs.
- Recording follows the car's gear and starts without coming to the front. It never covers the car's 360° view. When the head unit starts while the car is in R, it records behind that view.
- Sentry mode after parking: always, or only while charging; not at home; can ask an EX5 to stay awake.
- Every screen. Side cameras and steering-wheel key. In an EX5, the side camera windows can stay closed while the car shows its own view, or the car's own view when indicating can be switched off (the same setting as in the car's 360 settings). Many repairs in the recorder and the storage.
- A video cut off by a power cut is repaired. Videos plays a whole drive on.
- Straighten: EVCam's fisheye correction is replaced by a model of the lens and a level virtual camera, drawn on the graphics chip. Four views leave the car itself out of the picture; the fifth shows it too. A backdrop fills the places without a picture. Only on the screen: the files are not changed.
- Which camera is front, rear, left and right is found from the cameras the car lists, again whenever that list changes, and can be chosen by hand.
- A camera that the car's own software holds is recognised and named. In an EX5, AutoCam can start the car's camera service again through the car's own ADB, if that is open, in Park only and once per start.
- Telegram: an empty list of who may send commands means nobody (in EVCam: everybody).
- In a car that isn't recognised as an EX5, nothing is ever written to the car, and what isn't possible there is said or not shown.
- "Allow all": AutoCam gives itself the permissions it needs through the car's own ADB, while that is open and only at a tap. New code, not EVCam's ADB client.

Left out of this copy of the source: EVCam's old APK, its public test key, its editor and release helper files, a debug log, and its logo, donation and Douyin pictures. They are in EVCam's own repositories.
