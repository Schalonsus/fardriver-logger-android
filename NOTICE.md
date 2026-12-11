# Hinweise zu Drittanbieter-Code und Quellen

Fardriver Logger steht unter der **GNU General Public License v3.0** (siehe `LICENSE`).
Copyright (C) 2026 Schalonsus und Mitwirkende.

Inoffizielles Projekt. Nicht verbunden mit Fardriver (Nanjing Fardriver Electronic Technology), JK BMS (Chengdu Jikong / Jikong BMS) oder Worthless Controls. Alle Marken gehören ihren Inhabern. Nutzung auf eigene Gefahr, ohne Gewähr.

## In der App enthalten (gebündelt in `overlay.html`)

| Bibliothek | Version | Lizenz |
|---|---|---|
| [mp4box.js](https://github.com/gpac/mp4box.js) | 2.6.0 | BSD-3-Clause, Copyright (c) 2012 Telecom ParisTech/TSI/MM/GPAC Cyril Concolato |
| [mp4-muxer](https://github.com/Vanilagy/mp4-muxer) | 5.2.2 | MIT, Copyright (c) 2023 Vanilagy |

Android-Bibliotheken (über Gradle eingebunden, Apache License 2.0): AndroidX Core, AndroidX WebKit.

## Protokoll-Grundlagen (Wissen übernommen, kein Code kopiert)

| Projekt | Verwendet für | Lizenz |
|---|---|---|
| [jackhumbert/fardriver-controllers](https://github.com/jackhumbert/fardriver-controllers) | Fardriver-Paketformat, CRC, Adresstabelle, Feldbedeutungen | MIT, Copyright (c) 2024 Jack Humbert |
| [syssi/esphome-jk-bms](https://github.com/syssi/esphome-jk-bms) | JK-BMS-BLE-Protokoll (JK02), Feld-Offsets, Beispielpaket im Unit-Test | Apache License 2.0 |

Weitere Community-Quellen: Threads „Fardriver BLE Communication“ und „Fardriver controller serial protocol reverse engineering“ auf endless-sphere.com.

## Kartendaten (werden zur Laufzeit geladen, nicht enthalten)

Esri World Street/Topo/Imagery/Canvas (© Esri, HERE, Garmin, Maxar, © OpenStreetMap-Mitwirkende) und OpenTopoMap (© OpenStreetMap-Mitwirkende, SRTM, © OpenTopoMap, CC-BY-SA). Es gelten die Nutzungsbedingungen der jeweiligen Anbieter.

Die vollständigen Lizenztexte stehen in der App unter **Einstellungen → Info & Lizenzen** und in `app/src/main/assets/www/licenses.html`.
