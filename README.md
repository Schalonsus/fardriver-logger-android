# Fardriver Logger (Android)

Android-App, die einen **Fardriver-Controller** und optional ein **JK-BMS** per Bluetooth mitloggt – ohne Worthless Controls. Die Logs sind im WLOG1-Format, also direkt kompatibel mit dem Log-Viewer und dem Video-Overlay-Editor, die beide in die App eingebaut sind.

## Installation

1. Unter **Releases** die neueste `FardriverLogger-*.apk` auf dem Handy herunterladen.
2. Öffnen und installieren (beim ersten Mal „Installation aus unbekannten Quellen“ für den Browser erlauben).
3. App öffnen → Rechte erlauben (Bluetooth, Standort, Benachrichtigungen).

## Benutzung

1. **Geräte** → Fahrzeug einschalten → **Suchen** → beim Fardriver auf **Controller**, beim JK-BMS auf **BMS** tippen.
   Die Original-Fardriver-App darf dabei nicht verbunden sein.
2. **Live** → **● Aufnahme starten**. Die Aufnahme läuft im Hintergrund weiter (Handy in der Tasche, Display aus).
3. **■ Aufnahme beenden** → das Log erscheint unter **Logs**: Viewer, Overlay, Teilen, in Downloads speichern.

Logs liegen in `Android/data/de.fardriver.logger/files/logs/`. Bricht die App ab, wird die angefangene Aufnahme beim nächsten Start automatisch fertig gespeichert.

## Video-Overlay auf dem Handy

Gleiche Oberfläche wie am PC. Export läuft über den Hardware-Encoder des Handys (WebCodecs). 1080p ist gut machbar, 4K dauert lange und das Handy wird warm. Die fertige MP4 landet in **Filme/Fardriver**.

## Was geloggt wird

| Quelle | Werte |
|---|---|
| Controller | Drehzahl, Geschwindigkeit (aus den Radparametern im Controller), Spannung, Batteriestrom, Leistung, Phasenstrom A/C, Motor-/Reglertemperatur, Gas (%, roh, Spannung), Modulation, Gang, SOC, Bremse, Feldschwächung, Rückwärts, Fehlercode, einige Konfigurationswerte |
| JK-BMS | Spannung, Strom, Leistung, SOC, Zellspannungen, min/max/Differenz, Temperaturen, MOSFET-Temp., Restkapazität, Zyklen, Balancing, Lade-/Entlade-FET |
| Handy | GPS-Position, GPS-Tempo, Höhe, Genauigkeit |

**Achtung:** Das Fardriver-Protokoll ist nicht offiziell dokumentiert (Grundlage: jackhumbert/fardriver-controllers und Community-Wissen). Werte nach der ersten Fahrt mit der Original-App vergleichen. Das JK-BMS-Protokoll folgt syssi/esphome-jk-bms (JK02, Firmware < 11 und ≥ 11 werden automatisch erkannt).

## Selbst bauen

Android Studio → Projekt öffnen → Build → APK. Oder per GitHub Actions (siehe `.github/workflows/build.yml`): Jeder Push auf `main` baut eine signierte APK und legt sie als Release ab. Für gleichbleibende Signatur (Updates ohne Neuinstallation) unter Settings → Secrets and variables → Actions die Secrets `KEYSTORE_B64` (Keystore als Base64) und `KEYSTORE_PASSWORD` anlegen (Alias `fardriver`, Schlüssel-Passwort = Keystore-Passwort).

## Bilder

<img width="1080" height="2280" alt="Live" src="https://github.com/user-attachments/assets/a9572847-a436-400b-8c6e-19fed2eb2e95" />

<img width="1080" height="2280" alt="Logs" src="https://github.com/user-attachments/assets/b8374346-0dd6-497c-b15a-1e98e698f9b3" />

<img width="1080" height="2280" alt="Geräte" src="https://github.com/user-attachments/assets/6019ad2e-f8ed-46af-a5a9-bff3bb85f43a" />

<img width="1080" height="2280" alt="Einstellungen" src="https://github.com/user-attachments/assets/34c50524-4ae2-4aad-855d-258e7dcd9fe3" />

<img width="1080" height="2280" alt="Log_Viewer" src="https://github.com/user-attachments/assets/0864330d-294f-4e17-a615-a1cc4942fd85" />

<img width="1080" height="2280" alt="OSD_Overlay" src="https://github.com/user-attachments/assets/ba8e922b-2320-4b0e-8167-2b8b463c23ae" />
