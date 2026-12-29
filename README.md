# LabelDroid

**Beautiful labels, printed straight from your phone.** LabelDroid is an unofficial open-source app that designs and prints labels on the **Phomemo D30** and **NIIMBOT D-series** printers. Support for the wider **NIIMBOT B1, B21** and **Phomemo M110, M120, M220** and the shipping label printers **PM-241-BT, D450BT, D520-BT, PL50E, M421** is new and experimental. No account, no ads, no cloud. It does not even ask for internet permission.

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

- **More than 250 built-in templates** for office, network cables, personal things, celebrations, Christmas and the jam jars in your kitchen, with 100 made for large labels and 50 for round ones. Each one is laid out separately for every label size, so ornaments stay crisp instead of being stretched.
- **A real editor.** Drag things around and they snap to edges, centers and each other. Align, distribute, rotate, layer, undo. Pinch to zoom in for the fine work, or nudge by a single print dot (0.125 mm) with the arrow pad.
- **Text boxes and free rotation.** Pull the handle below a text to make it taller: it wraps and grows to fill the box, aligned to the top, middle or bottom. Every element can be turned to any angle.
- **Tidy editor.** Tabs for new elements, text, format and position leave the space to your label. Double-tap a text to type. Bold, italic, underline, strikethrough, superscript and subscript also work for just a part of it. While you move things, rulers appear, finer the closer you zoom in; drop something on the trash can to delete it. All sizes can be shown in millimeters or inches.
- **Underline and strike through**, for the whole text or just the selected part.
- **Portrait or landscape**, whichever way you read your label.
- **What you see is what you print.** The preview shows the exact dots that go to the printer.
- **60+ fonts**, plus decorative frames, lines, symbols, photos, 2D codes (QR, Data Matrix, Aztec, PDF417, ArUco markers) with selectable error correction and barcodes (Code 128, EAN-13). Text can be curved. You can add your own TTF and OTF fonts.
- **Tables.** Merge and split cells, drag column widths, add rows and columns, align every cell on its own. The Tab key moves to the next cell.
- **Placeholders** for date, time and counters. Print ten copies and get `001` to `010`. It also counts `a`, `b`, `c`.
- **Linked fields.** A QR code, barcode or text can take over the content of another field, completely or from a given character. Type a cable number once and it appears on both halves of the cable flag and in the QR code.
- **Several printers.** Switch between them with two taps. Each one remembers its label size and fine-tuning.
- **Printer settings** for NIIMBOT: sounds and automatic power-off.
- **Calibration with one test label.** Print it, answer a few questions, and LabelDroid corrects offset and even slanted lines.
- **Your labels stay yours.** Export single labels or the whole library, save your own templates, and let Android back everything up to your Google account if you like.
- **Shipping labels from a page.** Share a PDF with LabelDroid, open it in the app, or choose “LabelDroid” as the printer in any app’s print dialog. The app suggests the label on the page, rotates it, redraws its barcodes on whole printer dots and checks that they are still readable.
- **Pictures in and out.** Import photos, SVG and PDF files; export labels as PNG or SVG.
- **Round labels** up to 80 mm for the wide printers (new, not yet tested on a real printer).
- **Works with [NiimBlue](https://github.com/MultiMote/niimblue).** Import its label files (JSON) and export your own designs for it.
- **12 languages:** Bulgarian, Croatian, English, Finnish, French, German, Hungarian, Italian, Norwegian, Polish, Spanish and Swedish. Light and dark.

## Supported printers

| Printer | Status |
|---|---|
| Phomemo D30 | Tested on real hardware. Continuous tape is experimental. |
| NIIMBOT D110 | Tested on real hardware, including firmware flashing (tested) |
| Nelko P21, P22 | Experimental, not tested on real hardware yet |
| NIIMBOT B1, B1 SE, B21, B21S, B21 C2B, B21 L2B | New (48 mm wide). Not tested on real hardware yet. The B1 Pro and B21 Pro are not supported. |
| Phomemo M110, M120 | New (48 mm wide). Not tested on real hardware yet, continuous tape included. The M110S is not supported. |
| Phomemo PM-241-BT, D520-BT, M421 | New (shipping labels, 102 mm wide, up to 4 × 6 in and 200 mm long). Not tested by us yet. Some PM-241-BT units may only offer Bluetooth Classic, which LabelDroid does not support. |
| Phomemo D450BT | New (as above). Not tested by us yet. It often shows up under its serial number (Q356…). |
| Phomemo PL50E (also sold as ETIKEZ) | New (as above, labels from 40 mm wide). Not tested on real hardware yet, and its Bluetooth service is not documented, so connecting may fail. Reports are welcome! |
| Phomemo M220 | New (72 mm wide, labels up to 80 mm wide and 150 mm long). Not tested on real hardware yet. Labels up to 50 mm wide print 48 mm wide, as on the M110. |
| NIIMBOT D11, D11S, D11_H, D11_PRO, D110_M, D101 | Implemented, but not tested on real hardware. Reports are welcome! |

On NIIMBOT printers, LabelDroid reads the RFID chip of the roll and remembers its label size. Continuous tape is not supported there. D-series printers print at most 12 mm high, B-series printers 48 mm wide.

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

**Phomemo shipping label printers**
- [phomymo](https://github.com/transcriptionstream/phomymo), [opentlp](https://github.com/opentlp/opentlp), [LabelPrint](https://github.com/r3d42-git/LabelPrint) and [Abdoullaye_sow_project](https://github.com/hahimniane/Abdoullaye_sow_project): facts about commands, flow control and print position, measured on real printers
- [labelife](https://github.com/thermal-label/labelife), [PatriotPeptides](https://github.com/patriotpepps-ai/PatriotPeptides) and [binkeeper](https://github.com/halbritt/binkeeper): the D450BT takes TSPL, and its Bluetooth name
- [brand-my-label](https://github.com/seamoce/brand-my-label) and [Nelko-PL70e-CUPS](https://github.com/Orbsa/Nelko-PL70e-CUPS): the PL50E takes TSPL; Bluetooth channels of a related printer

**Phomemo M110, M120 and M220**
- [phomemo-tools issue 13](https://github.com/vivier/phomemo-tools/issues/13): recordings that show the M220 takes the same commands
- [pyphomemo](https://github.com/mkuhlmann/pyphomemo) and [phomymo](https://github.com/transcriptionstream/phomymo): the print commands

**Nelko P21**
- [nelko-p21-print](https://github.com/merlinschumacher/nelko-p21-print) by Merlin Schumacher: the documentation of the P21 protocol

**Also inside:** the ArUco marker tables of [OpenCV](https://github.com/opencv/opencv), [ZXing](https://github.com/zxing/zxing) for QR codes and barcodes, [AndroidSVG](https://github.com/BigBadaboom/androidsvg) for SVG import, and many wonderful open fonts.

## License

LabelDroid is released under the [MIT License](LICENSE). The bundled fonts and third-party components keep their own licenses, see [`app/src/main/assets/licenses`](app/src/main/assets/licenses).

## Disclaimer

LabelDroid is an independent project. It is not affiliated with or endorsed by Phomemo, NIIMBOT or Nelko. Product names belong to their owners. Google Play and the Google Play logo are trademarks of Google LLC.

---

Made by [Folke Ashberg](https://www.ashberg.de)
