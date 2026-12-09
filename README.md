# solaredge-fakemeter

Quarkus-Anwendung (Container), die einen **SolarEdge SE-MTR-3Y-400V-A** (Energy Meter mit
Modbus-Anbindung) per **Modbus RTU über RS485** emuliert. Die Messwerte kommen von einem
beliebigen Lesekopf (z. B. ESP8266 mit Tasmota-SML) über **MQTT**: als einfache Zahlen oder als Felder
in JSON-Objekten. Der Wechselrichter (z. B. SE17K) fragt die Werte so ab, als wäre das
Original-Meter angeschlossen. Damit funktionieren Eigenverbrauchsanzeige, Monitoring und
Einspeisebegrenzung.

```
 ┌──────────────┐  MQTT   ┌─────────────────────┐  USB  ┌──────────┐ RS485 ┌────────────┐
 │ ESP8266      │ ──────▶ │ solaredge-fakemeter │ ────▶ │ USB-RS485│ ────▶ │ SE17K      │
 │ Lesekopf     │ (3 s)   │ (Docker)            │       │ Adapter  │ A/B/G │ RS485-1/2  │
 └──────────────┘         └─────────────────────┘       └──────────┘       └────────────┘
```

## Funktionsweise

* Das SE-MTR-3Y verwendet das Meter-Protokoll „SolarEdge“, eine WattNode-kompatible
  Registerbelegung. Die App bedient diese Register:

  | Register (0-basiert) | Inhalt |
  |---|---|
  | 1000–1033 | Energie (Summe/Bezug), Wirkleistung gesamt + L1–L3, Spannungen L-N/L-L, Frequenz (float32) |
  | 1100–1181 | Energien je Phase, Einspeisung, Blind-/Scheinenergie, cos φ, Blind-/Scheinleistung, Ströme, Demand (float32) |
  | 1600–1622 | Konfiguration (CT-Nennstrom, Mittelung, …) |
  | 1650–1655 | Kommunikationsparameter |
  | 1700–1719 | Identifikation (Seriennummer, Uptime, Modell, Firmware) |

  Float32 nach IEEE 754, big-endian je Register, **Low-Word zuerst**. Unterstützt werden
  FC 03 und FC 04 (identischer Inhalt) sowie FC 06/16, die nur in den Konfigurationsbereich schreiben.
  Alle anderen Adressen beantwortet die App mit Exception 02 („Illegal Data Address“).
* Der RTU-Frame-Parser arbeitet längen- und CRC-basiert. Antworten anderer Slaves auf demselben
  Bus (z. B. Batterie) werden erkannt und übersprungen. Er ist damit robust gegen die Latenzen
  typischer USB-Adapter.
* **Fail-safe:** Kommt länger als `stale-timeout` (Standard 15 s) kein Leistungswert per MQTT,
  antwortet die App dem Wechselrichter nicht mehr (`stale-behavior: silent`). Der Wechselrichter
  erkennt dann einen Meter-Kommunikationsfehler und geht bei aktiver Einspeisebegrenzung in seinen
  sicheren Zustand, statt mit veralteten Werten zu regeln.
* Fehlende Größen leitet die App aus den vorhandenen ab (siehe unten). Minimal nötig ist
  die Gesamtwirkleistung oder die drei Phasenleistungen.

## Hardware

1. USB-RS485-Adapter (FTDI/CH340/CP210x mit automatischer Richtungsumschaltung) am Host.
2. Verdrahtung Adapter → Wechselrichter-Klemme **RS485-1** (oder RS485-2):
   `A(+)` → `A`, `B(-)` → `B`, `GND` → `G`.
3. Bus-Abschluss: am Wechselrichter den Terminierungs-DIP-Schalter für den genutzten Port
   aktivieren. Ist der Adapter das andere Busende, dort ebenfalls 120 Ω.
4. Das Original-Meter (falls vorhanden) darf nicht mit derselben Device-ID am Bus hängen.

## Wechselrichter-Konfiguration (SetApp)

*Kommunikation → RS485-1 (bzw. -2)*

* Protokoll: **Modbus (Multi-Device)**
* *Modbus-Gerät hinzufügen* → **Meter**
  * Meter-Protokoll: **SolarEdge**
  * Device ID: **2** (= `fakemeter.modbus.unit-id`)
  * Meter-Funktion: **Export+Import (E+I)** (Meter am Netzanschlusspunkt)
  * CT-Nennstrom und Netztopologie (3-phasig, Stern) wie gewünscht
* Baudrate/Parität des Ports müssen zu `baud-rate`/`parity` passen (Standard: 9600, 8N1).
  Steht der Port bei dir auf einer anderen Einstellung, passe die App-Konfiguration an.

Danach sollte unter *Status → Meter* nach wenigen Sekunden das Meter mit Leistung und Energie
erscheinen. Zum Debuggen `log-frames: true` setzen: Dann wird jede Anfrage des Wechselrichters
als Hex-Dump geloggt.

## Installation

Fertige Multi-Arch-Images (amd64, arm64, arm/v7) werden per GitHub Actions gebaut und
veröffentlicht:

* GitHub Container Registry: `ghcr.io/iamkonni/solaredge-fakemeter`
* Docker Hub: `<docker-user>/solaredge-fakemeter`

Tags: `latest` (Stand von `master`), `1.2.3`/`1.2`/`1` bei Git-Tags `v1.2.3`, `sha-<commit>`.
Um das fertige Image zu nutzen, im `docker-compose.yml` die Zeile `build: .` entfernen und
`image:` auf eines der Images setzen.

Selbst bauen:

```bash
git clone <repo> solaredge-fakemeter && cd solaredge-fakemeter
mkdir config && cp config-example/application.yaml config/
# config/application.yaml anpassen (Broker, Topics, Serial-Port)
docker compose up -d --build
docker compose logs -f
```

* Im `docker-compose.yml` den Adapter durchreichen, am besten über den stabilen Pfad:
  `- /dev/serial/by-id/usb-FTDI_..._if00-port0:/dev/ttyUSB0`
* Der Container läuft als Non-Root-User in der Gruppe `dialout` (GID 20, wie auf
  Debian/Ubuntu/Raspberry Pi OS). Hat `dialout` auf deinem Host eine andere GID, trage unter
  `group_add` die numerische GID ein (`getent group dialout`).
* Build für einen Raspberry Pi von einem x86-Rechner aus:
  `docker buildx build --platform linux/arm64 -t solaredge-fakemeter:latest --load .`
  (der Java-Build läuft auf der Build-Plattform, nur das Runtime-Image ist arm64).
* Ohne Docker (JDK 21 + Maven): `mvn package` und dann `java -jar target/quarkus-app/quarkus-run.jar`.
  Die Konfiguration liegt in diesem Fall in `config/application.yaml` relativ zum Arbeitsverzeichnis.

## Konfiguration

Alle Einstellungen stehen unter `fakemeter.*`. Jede Einstellung lässt sich auch per
Umgebungsvariable überschreiben, z. B. `FAKEMETER_MQTT_PASSWORD`.

### MQTT

| Schlüssel | Standard | Beschreibung |
|---|---|---|
| `mqtt.broker-url` | `tcp://localhost:1883` | `tcp://…` oder `ssl://…` |
| `mqtt.client-id` | `solaredge-fakemeter` | |
| `mqtt.username` / `mqtt.password` | – | optional |
| `mqtt.qos` | `0` | QoS der Subscriptions |

### Modbus / RS485

| Schlüssel | Standard | Beschreibung |
|---|---|---|
| `modbus.port` | `/dev/ttyUSB0` | Serielle Schnittstelle im Container |
| `modbus.baud-rate` | `9600` | |
| `modbus.parity` | `none` | `none`, `even`, `odd` |
| `modbus.data-bits` / `stop-bits` | `8` / `1` | |
| `modbus.unit-id` | `2` | Device ID des Meters in SetApp |
| `modbus.frame-gap` | `50ms` | Busruhe, nach der unvollständige Daten verworfen werden |
| `modbus.rs485-mode` | `false` | RTS-Richtungssteuerung per Kernel (nur für Adapter ohne Auto-Direction) |
| `modbus.log-frames` | `false` | Jede Anfrage/Antwort als Hex loggen |

### Meter

| Schlüssel | Standard | Beschreibung |
|---|---|---|
| `meter.serial-number` | `218170710` | Gemeldete Seriennummer |
| `meter.ct-current` | `100` | CT-Nennstrom in den Konfig-Registern |
| `meter.model-code` / `firmware-version` | `202` / `31` | Identifikationsregister |
| `meter.nominal-voltage` | `230` | Für nicht gelieferte Spannungen |
| `meter.nominal-frequency` | `50` | Wenn keine Frequenz geliefert wird |
| `meter.stale-timeout` | `15s` | Ab wann Leistungsdaten als veraltet gelten |
| `meter.stale-behavior` | `silent` | `silent` (nicht antworten, fail-safe) oder `serve-last` |
| `meter.word-order` | `low-word-first` | Wortreihenfolge der 32-Bit-Werte (`high-word-first` nur zum Experimentieren) |

### Werte-Zuordnung (`fakemeter.values.<größe>`)

```yaml
fakemeter:
  values:
    power-total:                 # JSON-Feld
      topic: tele/lesekopf/SENSOR
      json-path: SML.Power_curr
    import-energy:               # Wh -> kWh
      topic: tele/lesekopf/SENSOR
      json-path: SML.Total_in
      scale: 0.001
    voltage-l1:                  # primitiver Wert ("231.4" oder "231,4 V")
      topic: lesekopf/voltage/l1
    power-l2:                    # Vorzeichen drehen
      topic: lesekopf/power/l2
      invert: true
```

| Feld | Beschreibung |
|---|---|
| `topic` | MQTT-Topic, Wildcards `+`/`#` erlaubt. Mehrere Größen dürfen dasselbe Topic nutzen (JSON wird einmal geparst). |
| `json-path` | optional. `SML.Power_curr`, `$.SML.Power_curr`, `ENERGY.Voltage[0]`, `data[-1].value`, `obis['1.8.0'].value` oder JSON-Pointer `/SML/Power_curr`. Zahlen dürfen auch als String kommen. |
| `scale` | Faktor (Standard 1) |
| `offset` | wird nach dem Skalieren addiert (Standard 0) |
| `invert` | Vorzeichen umkehren (Standard false) |

**Verfügbare Größen.** Einheiten: W, var, VA, V, A, Hz, kWh. **Wirkleistung positiv = Bezug aus dem Netz,
negativ = Einspeisung.**

| Größe | Fehlt sie, dann … |
|---|---|
| `power-total` | Summe aus `power-l1..l3` |
| `power-l1`, `power-l2`, `power-l3` | Rest von `power-total` gleichmäßig auf fehlende Phasen verteilt |
| `voltage-l1..l3` | `nominal-voltage` |
| `voltage-l12`, `voltage-l23`, `voltage-l31` | aus L-N-Spannungen berechnet (120°) |
| `current-l1..l3` | Scheinleistung / Spannung |
| `frequency` | `nominal-frequency` |
| `import-energy`, `export-energy` | Summe der Phasenwerte, sonst 0 |
| `import-energy-l1..l3`, `export-energy-l1..l3` | Gesamtwert / 3 |
| `power-factor`, `power-factor-l1..l3` | P / S |
| `reactive-power`, `reactive-power-l1..l3` | aus S und P, sonst 0 |
| `apparent-power`, `apparent-power-l1..l3` | U·I (falls Strom geliefert), sonst \|P\| |
| `reactive-energy`, `apparent-energy` | 0 |

Unbekannte Schlüssel oder eine fehlende Leistungsquelle führen beim Start zu einer klaren
Fehlermeldung.

## Diagnose

| Endpoint | Inhalt |
|---|---|
| `GET /api/status` | Rohwerte inkl. Alter, an den WR gelieferte (abgeleitete) Werte, MQTT-/Modbus-Zähler, letzte Anfrage |
| `GET /api/registers?start=1000&count=34` | Registerinhalt, wie ihn der Wechselrichter liest |
| `GET /q/health/ready` | bereit = MQTT verbunden, Port offen, Daten frisch |
| `GET /q/health/live` | Liveness |

## Hinweise

* Die Registerbelegung ist **nicht offiziell dokumentiert**. Sie stammt aus Reverse Engineering
  (siehe `nmakel/solaredge_meterproxy`, `volkszaehler/mbmd` – Treiber `SEMTR`).
* Je nach Firmware fragt der Wechselrichter möglicherweise weitere Register ab. Solche Zugriffe
  werden einmalig mit Adressbereich geloggt („Inverter read unmapped registers …“). Damit lässt
  sich die Map bei Bedarf erweitern.
* Die Einspeisebegrenzung hängt an korrekten, aktuellen Werten. Prüfe nach der Inbetriebnahme das
  Vorzeichen (Einspeisung muss negativ ankommen) und teste den Ausfall des Lesekopfs.
