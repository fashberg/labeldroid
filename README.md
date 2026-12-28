# LabelDroid

**Beautiful labels, printed straight from your phone.** LabelDroid is an unofficial open-source app that designs and prints labels on the **Phomemo D30** and **NIIMBOT D-series** printers. No account, no ads, no cloud. It does not even ask for internet permission.

<p align="center">
  <a href="https://play.google.com/store/apps/details?id=de.ashberg.labeldroid"><img src="docs/google-play-badge.png" width="240" alt="Get it on Google Play"></a>
  <br>
  or download the <a href="https://github.com/fashberg/labeldroid/releases/latest">APK from GitHub</a>. Both have the same signature, so you can switch at any time.
</p>

<p align="center">
  <img src="docs/editor.png" width="320" alt="Label editor with a birthday label, alignment tools and arrow pad">
  &nbsp;&nbsp;
  <img src="docs/templates.png" width="320" alt="Library with birthday templates">
</p>

## Why you'll love it

- **More than 100 built-in templates** for office, network cables, birthdays, Christmas and the jam jars in your kitchen. Each one is laid out separately for every label size, so ornaments stay crisp instead of being stretched.
- **A real editor.** Drag things around and they snap to edges, centers and each other. Align, distribute, rotate, layer, undo. Pinch to zoom in for the fine work, or nudge by a single print dot (0.125 mm) with the arrow pad.
- **Text boxes and free rotation.** Pull the handle below a text to make it taller: it wraps and grows to fill the box, aligned to the top, middle or bottom. Every element can be turned to any angle.
- **What you see is what you print.** The preview shows the exact dots that go to the printer.
- **60+ fonts**, plus decorative frames, lines, symbols, photos, QR codes and barcodes (Code 128, EAN-13). You can add your own TTF and OTF fonts.
- **Placeholders** for date, time and counters. Print ten copies and get `001` to `010`. It also counts `a`, `b`, `c`.
- **Linked fields.** A QR code, barcode or text can take over the content of another field, completely or from a given character. Type a cable number once and it appears on both halves of the cable flag and in the QR code.
- **Several printers.** Switch between them with two taps. Each one remembers its label size and fine-tuning.
- **Printer settings** for NIIMBOT: sounds and automatic power-off.
- **Calibration with one test label.** Print it, answer a few questions, and LabelDroid corrects offset and even slanted lines.
- **Your labels stay yours.** Export single labels or the whole library, save your own templates, and let Android back everything up to your Google account if you like.
- **Works with [NiimBlue](https://github.com/MultiMote/niimblue).** Import its label files (JSON) and export your own designs for it.
- **12 languages:** Bulgarian, Croatian, English, Finnish, French, German, Hungarian, Italian, Norwegian, Polish, Spanish and Swedish. Light and dark.

## Supported printers

| Printer | Status |
|---|---|
| Phomemo D30 | Tested on real hardware. Continuous tape is experimental. |
| NIIMBOT D110 | Tested on real hardware, including firmware flashing (tested) |
| Nelko P21, P22 | Experimental, not tested on real hardware yet |
| NIIMBOT D11, D11S, D11_H, D11_PRO, D110_M, D101 | Implemented, but not tested on real hardware. Reports are welcome! |

On NIIMBOT printers, LabelDroid reads the RFID chip of the roll and remembers its label size. Printing is limited to a height of 12 mm, and continuous tape is not supported there.

### Firmware flashing (NIIMBOT)

LabelDroid can flash firmware files that you download from [fw.niim.blue](https://fw.niim.blue/stable/). It rejects damaged files, files for the wrong model and other major versions. **You do this at your own risk: a failed flash can brick the printer.**

## Build it

Every push is built on GitHub: open the latest run under [Actions](https://github.com/fashberg/labeldroid/actions) and download the APK (GitHub login required). To build it yourself:

You need JDK 17 or newer and Android SDK 36. The app runs on Android 8.0 and up.

```sh
./gradlew assembleDebug        # APK in app/build/outputs/apk/debug
./gradlew testDebugUnitTest    # unit tests
```

Architecture, file formats and protocol details are in the [developer notes](docs/DEVELOPMENT.md) (in German).

## Credits

LabelDroid builds on the work of people who figured out how these printers talk. Thank you!

**NIIMBOT**
- [niimbluelib](https://github.com/MultiMote/niimbluelib) by MultiMote: the source of our NIIMBOT protocol. Our tests compare the print data with it byte by byte.
- [NiimBlue](https://github.com/MultiMote/niimblue) by MultiMote: the web app built on it. Take a look if you want to print from a browser.
- [fw.niim.blue](https://fw.niim.blue/stable/): the firmware archive

**Phomemo D30**
- [phomemo-d30-web-bluetooth](https://github.com/odensc/phomemo-d30-web-bluetooth) by odensc: printing over Bluetooth LE
- [phomemo_d30](https://github.com/polskafan/phomemo_d30) by polskafan: the D30 print protocol
- [phomemo-tools](https://github.com/vivier/phomemo-tools) by Laurent Vivier: the groundwork that phomemo_d30 builds on

**Nelko P21**
- [nelko-p21-print](https://github.com/merlinschumacher/nelko-p21-print) by Merlin Schumacher: the documentation of the P21 protocol

**Also inside:** [ZXing](https://github.com/zxing/zxing) for QR codes and barcodes, and many wonderful open fonts.

## License

LabelDroid is released under the [MIT License](LICENSE). The bundled fonts and third-party components keep their own licenses, see [`app/src/main/assets/licenses`](app/src/main/assets/licenses).

## Disclaimer

LabelDroid is an independent project. It is not affiliated with or endorsed by Phomemo, NIIMBOT or Nelko. Product names belong to their owners. Google Play and the Google Play logo are trademarks of Google LLC.

---

Made by [Folke Ashberg](https://www.ashberg.de)
