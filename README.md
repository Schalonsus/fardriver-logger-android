# Fardriver Logger (Android)

Android-App, die einen **Fardriver-Controller** und optional ein **JK-BMS** per Bluetooth mitloggt – ohne Worthless Controls. Die Logs sind im WLOG1-Format, also direkt kompatibel mit dem Log-Viewer und dem Video-Overlay-Editor, die beide in die App eingebaut sind.

> **Inoffizielles Projekt.** Nicht verbunden mit Fardriver, JK BMS oder Worthless Controls. Die App liest nur mit, sie schreibt keine Einstellungen in Controller oder BMS. Nutzung auf eigene Gefahr, ohne Gewähr.

## Installation

1. Unter **Releases** die neueste `FardriverLogger-*.apk` auf dem Handy herunterladen.
2. Öffnen und installieren (beim ersten Mal „Installation aus unbekannten Quellen“ für den Browser erlauben).
3. App öffnen → Rechte erlauben (Bluetooth, Standort, Benachrichtigungen).

Updates: neue APK einfach drüberinstallieren, Logs bleiben erhalten. Automatisch geht das mit [Obtainium](https://github.com/ImranR98/Obtainium) – dort die Adresse dieses Repos eintragen.

## Benutzung

1. **Geräte** → Fahrzeug einschalten → **Suchen** → beim Fardriver auf **Controller**, beim JK-BMS auf **BMS** tippen.
   Die Original-Fardriver-App darf dabei nicht verbunden sein.
2. **Live** → **● Aufnahme starten**. Die Aufnahme läuft im Hintergrund weiter (Handy in der Tasche, Display aus).
3. **■ Aufnahme beenden** → das Log erscheint unter **Logs**: Viewer, Overlay, Teilen, in Downloads speichern.

Logs liegen in `Android/data/de.fardriver.logger/files/logs/`. Bricht die App ab, wird die angefangene Aufnahme beim nächsten Start automatisch fertig gespeichert.

## Video-Overlay auf dem Handy

Gleiche Oberfläche wie am PC. Von der Kamera geteilte Aufnahmen (meist bei ca. 4 GB) einfach alle Teile gleichzeitig auswählen, sie werden wie ein Video behandelt. Export läuft über den Hardware-Encoder des Handys (WebCodecs). 1080p ist gut machbar, 4K dauert lange und das Handy wird warm. Die fertige MP4 landet in **Filme/Fardriver**.

## Was geloggt wird

| Quelle | Werte |
|---|---|
| Controller | Drehzahl, Geschwindigkeit (aus den Radparametern im Controller), Spannung, Batteriestrom, Leistung, Phasenstrom A/C, Motor-/Reglertemperatur, Gas (%, roh, Spannung), Modulation, Gang, SOC, Bremse, Feldschwächung, Rückwärts, Fehlercode, einige Konfigurationswerte |
| JK-BMS | Spannung, Strom, Leistung, SOC, Zellspannungen, min/max/Differenz, Temperaturen, MOSFET-Temp., Restkapazität, Zyklen, Balancing, Lade-/Entlade-FET |
| Handy | GPS-Position, GPS-Tempo, Höhe, Genauigkeit |

Getestet mit einem Fardriver ND72680 und einem JK-BMS. Das Fardriver-Protokoll ist nicht offiziell dokumentiert (Grundlage: [jackhumbert/fardriver-controllers](https://github.com/jackhumbert/fardriver-controllers) und Community-Wissen), andere Controller oder Firmware-Stände können abweichen. Das JK-BMS-Protokoll folgt [syssi/esphome-jk-bms](https://github.com/syssi/esphome-jk-bms) (JK02, Firmware < 11 und ≥ 11 werden automatisch erkannt).

## Fehler melden / mithelfen

Stimmt ein Wert nicht oder findet die App dein Gerät nicht, bitte ein [Issue](../../issues) aufmachen mit: Controller-Modell, BMS-Modell und Firmware, Android-Version, kurzes Log (CSV) und ein Screenshot der Original-App zum Vergleich. Pull Requests sind willkommen.

## Selbst bauen

Android Studio → Projekt öffnen → Build → APK. Oder per GitHub Actions (siehe `.github/workflows/build.yml`): Jeder Push auf `main` baut eine signierte APK und legt sie als Release ab. Für gleichbleibende Signatur (Updates ohne Neuinstallation) unter Settings → Secrets and variables → Actions die Secrets `KEYSTORE_B64` (Keystore als Base64) und `KEYSTORE_PASSWORD` anlegen (Alias `fardriver`, Schlüssel-Passwort = Keystore-Passwort). In Forks ohne diese Secrets wird mit einem Debug-Schlüssel signiert.

Tests der Dekoder laufen bei jedem Build mit (`gradle :app:testReleaseUnitTest`).

## Lizenz

[GNU General Public License v3.0](LICENSE). Du darfst die App nutzen, verändern und weitergeben – veränderte Versionen müssen ebenfalls als Quellcode unter der GPLv3 veröffentlicht werden. Verwendete Bibliotheken und Quellen: siehe [NOTICE.md](NOTICE.md).

## Bilder

<img width="480" height="1013" alt="Live" src="https://github.com/user-attachments/assets/a9572847-a436-400b-8c6e-19fed2eb2e95" />

<img width="480" height="1013" alt="Logs" src="https://github.com/user-attachments/assets/b8374346-0dd6-497c-b15a-1e98e698f9b3" />

<img width="480" height="1013" alt="Geräte" src="https://github.com/user-attachments/assets/6019ad2e-f8ed-46af-a5a9-bff3bb85f43a" />

<img width="480" height="1013" alt="Einstellungen" src="https://github.com/user-attachments/assets/34c50524-4ae2-4aad-855d-258e7dcd9fe3" />

<img width="480" height="1013" alt="Log_Viewer" src="https://github.com/user-attachments/assets/0864330d-294f-4e17-a615-a1cc4942fd85" />

<img width="480" height="1013" alt="OSD_Overlay" src="https://github.com/user-attachments/assets/ba8e922b-2320-4b0e-8167-2b8b463c23ae" />
