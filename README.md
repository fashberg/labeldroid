<p align="center"><img src="docs/logo.svg" width="128" alt="LabelDroid logo: a phone with labels coming out of it"></p>

<h1 align="center">LabelDroid</h1>

<p align="center">
  <b>Beautiful labels, printed straight from your phone.</b><br>
  The unofficial open-source app for label printers from Phomemo, NIIMBOT, Nelko and Detonger.
</p>

<p align="center"><b>Free · Open source · Fully offline · No ads · No account</b></p>

<p align="center">
  <a href="https://play.google.com/store/apps/details?id=de.ashberg.labeldroid"><img src="docs/google-play-badge.png" width="220" alt="Get it on Google Play"></a>
  <br>
  or download the <a href="https://github.com/fashberg/labeldroid/releases/latest">APK from GitHub</a>. Both have the same signature, so you can switch at any time.
</p>

<p align="center">
  <a href="#features">Features</a> · <a href="#supported-printers">Printers</a> · <a href="#build-it">Build it</a> · <a href="#credits">Credits</a>
</p>

![From cable tag to shipping label: labels in four sizes](app/src/main/play/listings/en-US/graphics/feature-graphic/feature.png)

LabelDroid designs labels and prints them over Bluetooth. Pick a template, type your text, print. Or start with a blank label and arrange everything yourself. Your data stays on your phone: the app does not even ask for internet permission.

<table align="center">
  <tr>
    <td align="center"><img src="app/src/main/play/listings/en-US/graphics/phone-screenshots/1.png" width="250" alt="Label editor with a jam jar label"><br><sub><b>Editor</b></sub></td>
    <td align="center"><img src="app/src/main/play/listings/en-US/graphics/phone-screenshots/2.png" width="250" alt="Library with templates for round labels"><br><sub><b>Templates</b></sub></td>
    <td align="center"><img src="app/src/main/play/listings/en-US/graphics/phone-screenshots/3.png" width="250" alt="Cutting a shipping label out of a PDF page"><br><sub><b>Label from a PDF</b></sub></td>
  </tr>
  <tr>
    <td align="center"><img src="app/src/main/play/listings/en-US/graphics/phone-screenshots/4.png" width="250" alt="Table with ports, VLANs and IP addresses"><br><sub><b>Tables</b></sub></td>
    <td align="center"><img src="app/src/main/play/listings/en-US/graphics/phone-screenshots/5.png" width="250" alt="Cable label with a QR code in the dark theme"><br><sub><b>QR codes, dark theme</b></sub></td>
    <td align="center"><img src="app/src/main/play/listings/en-US/graphics/phone-screenshots/6.png" width="250" alt="Home screen with recent labels"><br><sub><b>Home</b></sub></td>
  </tr>
</table>

## Features

**Design**
- **More than 250 templates** for office, cables, inventory, shipping, celebrations, Christmas and the jam jars in your kitchen. Each one is laid out separately for every label size, round ones included, so ornaments stay crisp.
- **Texts, frames, shapes, lines, symbols and photos.** 60+ fonts, or load your own (TTF, OTF). Bold, italic, underline, superscript and more work for just a part of a text, too. Text can be curved, wrap in a box, or be white on black.
- **Tables.** Merge and split cells, drag column widths, add rows and columns, align every cell on its own.
- **Codes.** QR, Data Matrix, Aztec, PDF417, ArUco markers, Code 128, EAN-13 and seven more barcode types, with the number below, above or left out.
- **Scan a label.** Take a photo of a printed label, square or round, and LabelDroid rebuilds it: text in a similar font and place, QR codes and barcodes with exactly the same content. You can also scan a single code into your label. Everything is recognized on your phone.
- **Precise when you need it.** Elements snap to edges, centers and each other, or move freely. Rulers in millimeters or inches, pinch to zoom, nudge by a single print dot (0.125 mm).
- **What you see is what you print.** The preview shows the exact dots that go to the printer.

**Automate**
- **Date, time and running numbers:** 001, 002, 003, with the next one on every label.
- **Linked fields:** type a cable number once and it also appears in the QR code.

**Print**
- **Shipping labels from a PDF.** Share the page with LabelDroid or choose it as the printer in any app’s print dialog. It finds the label on the page, redraws the barcodes on whole printer dots and checks that they are still readable.
- **Several printers**, each with its own label size, print darkness and fine-tuning.
- **One test label** corrects offset and even slanted lines.

**Keep and share**
- Save your own templates, export single labels or the whole library, and let Android back everything up if you like.
- Import SVG and PDF, export PNG and SVG.
- Exchange label files with [NiimBlue](https://github.com/MultiMote/niimblue) (JSON).
- **12 languages**, light and dark: Bulgarian, Croatian, English, Finnish, French, German, Hungarian, Italian, Norwegian, Polish, Spanish and Swedish.

## Supported printers

✅ tested on real hardware · 🧪 experimental, not tested on real hardware yet. **Reports are welcome!** Please open an [issue](https://github.com/fashberg/labeldroid/issues).

| | Printer | Print width | Notes |
|---|---|---|---|
| ✅ | **Phomemo D30** | 12 mm | Continuous tape is experimental. |
| ✅ | **NIIMBOT D110** | 12 mm | Firmware flashing tested as well. |
| 🧪 | NIIMBOT D11, D11S, D11_H, D11_PRO, D110_M, D101 | 12 mm | |
| ✅ | **Nelko P21** | 12 mm | Tested with 14 × 40 mm labels (firmware 4.2.14). On continuous tape, the printer feeds about 30 mm of blank tape after each print; a roll chip marked as continuous does not change that. Several copies are therefore printed as one strip with cut marks. |
| 🧪 | Nelko P22 | 12 mm | |
| 🧪 | NIIMBOT B1, B1 SE, B21, B21S, B21 C2B, B21 L2B | 48 mm | The B1 Pro and B21 Pro are not supported. |
| ✅ | **Phomemo M110** | 48 mm | Tested from version 1.16.2 with 40 × 30 mm labels. Some units only print on genuine Phomemo rolls with a chip; that lock is in the printer. Continuous tape is experimental. The M110S is not supported. |
| 🧪 | Phomemo M120 | 48 mm | |
| 🧪 | Detonger P1, P2, DP23, DP23S, DP230S | 48 mm | New in 1.18.0. Works out 203 or 300 dpi by asking the printer. The P1 connects over Bluetooth Classic. |
| 🧪 | Phomemo M220 | 72 mm | Labels up to 80 mm wide and 150 mm long. Labels up to 50 mm wide print 48 mm wide, as on the M110. |
| 🧪 | Detonger DP30, DP30S | 72 mm | New in 1.18.0, 203 and 300 dpi. Labels up to 80 mm wide. |
| 🧪 | Phomemo PM-241-BT, D520-BT, M421 | 102 mm | Shipping labels up to 4 × 6 in and 200 mm long. Units that only offer Bluetooth Classic should work from version 1.18.0. |
| ✅ | **Phomemo D450BT** | 102 mm | As above. Tested with firmware 1.3.4. Often shows up under its serial number (Q356…). |
| 🧪 | Phomemo PL50E (also sold as ETIKEZ) | 102 mm | As above, labels from 40 mm wide. Its Bluetooth service is not documented, so connecting may fail. |

On NIIMBOT and Nelko printers, LabelDroid reads the chip of the roll and remembers the label size you chose for it. On NIIMBOT printers it can also change sounds and automatic power-off; continuous tape is not supported there.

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

**Detonger**
- [detonger_web_bt](https://github.com/Endriur24/detonger_web_bt) by Andrzej Rusinowski and [detonger_dp30_findings](https://github.com/halamix2/detonger_dp30_findings): the DP30S
- [detonger](https://github.com/IvanLi-CN/detonger): the P2, its Bluetooth service and how it ends a label
- [DzPrinterCsharpSDK](https://github.com/wx-dev/DzPrinterCsharpSDK), [dz-print](https://github.com/sb-child/dz-print) and [kaori3](https://github.com/lynzrand/kaori3): the command set, status codes and the 300 dpi models

**Also inside:** the ArUco marker tables of [OpenCV](https://github.com/opencv/opencv), [ZXing](https://github.com/zxing/zxing) for QR codes and barcodes, [Tesseract](https://github.com/tesseract-ocr/tesseract) with [Tesseract4Android](https://github.com/adaptech-cz/Tesseract4Android) and [Leptonica](http://www.leptonica.org) for text recognition, [AndroidSVG](https://github.com/BigBadaboom/androidsvg) for SVG import, and many wonderful open fonts.

## License

LabelDroid is released under the [MIT License](LICENSE). The bundled fonts and third-party components keep their own licenses, see [`app/src/main/assets/licenses`](app/src/main/assets/licenses).

## Disclaimer

LabelDroid is an independent project. It is not affiliated with or endorsed by Phomemo, NIIMBOT, Nelko or Detonger. Product names belong to their owners. Google Play and the Google Play logo are trademarks of Google LLC.

---

Made by [Folke Ashberg](https://www.ashberg.de)
