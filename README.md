# FORDOS — Technical Proof of Concept v0.1

Technische testapplicatie (iOS + Android) om de haalbaarheid te onderzoeken van offline communicatie
(Bluetooth, store-and-forward, LoRa) en lokale AI. **Geen eindproduct. Alleen fictieve testgegevens.**

> Verhuisd vanuit `vastgoedbeheer/fordis` (9-12-2026), met volledige geschiedenis.

## Besluiten opdrachtgever (9-12-2026)
Eerst testen met **3 iPhones** · iOS via **cloudbouw + TestFlight** (geen Mac nodig, [handleiding](docs/IOS_CLOUD_BUILD.md)) ·
Android-toestellen later aanschaffen · LoRa later · Meshtastic GPL geaccepteerd voor de PoC · AI-rekenregels later. Zie DEVELOPMENT_PLAN.md.

## Status (9 december 2026, versie 0.1.0-m1)
| Onderdeel | Status |
|---|---|
| Onderzoek & ontwerp (M0) | ✅ eerste versie — zie documenten hieronder |
| Gedeelde protocolkern (store-and-forward) | ✅ gebouwd, **34/34 geautomatiseerde tests geslaagd** |
| Android-app (Bluetooth, 6 schermen) | ✅ gebouwd (APK in `releases/`), **nog niet op een toestel getest** |
| iOS-app | 🟡 compileert in de cloud; TestFlight-build volgt zodra de Apple-secrets staan |
| End-to-end-versleuteling | 🟡 gebouwd (M3), getest in simulatie + officiële testvectoren; nog niet op iPhone getest |
| LoRa / AI | ⏳ onderzocht, bouw in M4 / M6 |

## Documenten
| Opdracht §25 | Document |
|---|---|
| 1. Haalbaarheidsanalyse · 3. Grootste onzekerheden | [FEASIBILITY_REPORT.md](FEASIBILITY_REPORT.md) |
| 2. Softwarearchitectuur + ADR's | [ARCHITECTURE.md](ARCHITECTURE.md), [docs/adr/](docs/adr/) |
| 4. Testhardware en kosten | [HARDWARE_REQUIREMENTS.md](HARDWARE_REQUIREMENTS.md) |
| 5. Planning per milestone | [DEVELOPMENT_PLAN.md](DEVELOPMENT_PLAN.md) |
| 6. Vergelijking Bluetooth/LoRa | [docs/TECHNOLOGY_COMPARISON.md](docs/TECHNOLOGY_COMPARISON.md) |
| 7. Lokale AI-modellen | [docs/AI_MODEL_PROPOSAL.md](docs/AI_MODEL_PROPOSAL.md) |
| 8. Testmatrix iOS/Android | [TEST_PLAN.md](TEST_PLAN.md) §4 |
| 9. Beveiligingsarchitectuur | [SECURITY_MODEL.md](SECURITY_MODEL.md), [THREAT_MODEL.md](THREAT_MODEL.md) |
| 10. Projectstructuur en code | deze map; protocol: [PROTOCOL_SPECIFICATION.md](PROTOCOL_SPECIFICATION.md) |
| Overig | [TEST_RESULTS.md](TEST_RESULTS.md), [KNOWN_LIMITATIONS.md](KNOWN_LIMITATIONS.md), [LICENSE_REGISTER.md](LICENSE_REGISTER.md) |

## Projectstructuur
```
fordos/
├── shared/        Kotlin Multiplatform-kern: protocol, store-and-forward, diagnostiek (+ tests)
├── androidApp/    Android-app (Kotlin, Jetpack Compose, BLE central + peripheral)
├── iosApp/        iOS-app (Swift, SwiftUI, Core Bluetooth) + XcodeGen-project
├── releases/      Installeerbare Android-testversie (APK) + SHA256-controlegetal
├── testdata/      Fictieve voorbeeldgegevens; exports van praktijktests
└── docs/          ADR's, technologievergelijking, AI-voorstel
```

## Android-testversie installeren (geen ontwikkeltools nodig)
1. Download `releases/fordos-poc-0.1.0-m1.apk` op de Android-telefoon (via GitHub, bestand openen → "Download").
2. Open het bestand; sta "installeren uit onbekende bron" toe voor je browser/bestandsbeheer.
3. Open **FORDOS PoC**, geef Bluetooth- en meldingstoestemming.
4. Dashboard → **Start Mesh Test Mode** (op beide telefoons). Zet bij Android-instellingen → Apps → FORDOS → Batterij op **Onbeperkt**.
5. Mesh-tab: de andere telefoon verschijnt met zijn apparaat-ID. Berichten-tab: kies het ID, typ een fictief bericht.
6. Verwacht: bij de afzender "Overgedragen…" en kort daarna "Ontvangen door eindontvanger".
7. Diagnose-tab → **CSV/JSON** om het logboek te bewaren en te delen.

De APK is ondertekend met een ontwikkelsleutel (testversie). Controlegetal: `releases/SHA256SUMS`.

## Zelf bouwen
```bash
cd fordos
./gradlew :shared:jvmTest                 # geautomatiseerde tests (elke computer met JDK 17+)
./gradlew :androidApp:assembleRelease     # Android-APK (Android SDK nodig: sdk.dir in local.properties)
```
iOS: zie [docs/IOS_CLOUD_BUILD.md](docs/IOS_CLOUD_BUILD.md) (zonder Mac) of [iosApp/README.md](iosApp/README.md).

CI: `.github/workflows/ci.yml` (tests, APK als artefact, iOS-compilatie) en `testflight.yml` (handmatig: bouwen, ondertekenen, TestFlight).

## Hardwareconfiguratie
- Telefoons: Bluetooth aan; internet mag aan of uit (de app gebruikt het niet).
- LoRa (vanaf M4): Meshtastic-firmware, regio `EU_868`, eigen privékanaal met eigen sleutel — stappen volgen in M4 in HARDWARE_REQUIREMENTS.md.
