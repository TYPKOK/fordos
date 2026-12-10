# FORDOS PoC — Ontwikkelplanning

Werkwijze: per milestone een werkende, controleerbare versie. Elke milestone eindigt met: geslaagde geautomatiseerde tests,
bijgewerkte documenten, en een korte lijst "wat nu op echte toestellen getest moet worden".

| Milestone | Inhoud | Status | Afhankelijk van jou |
|---|---|---|---|
| **M0 Onderzoek** | haalbaarheid, architectuur, ADR's, hardware, licenties, risico's, testplan | ✅ eerste versie | review + antwoorden op vragen |
| **M1 Directe Bluetooth** | kern + Android-app + iOS-code; directe uitwisseling; cross-platform | 🟡 software klaar; hardware-test open | Android-toestellen; Mac voor iOS |
| **M2 Mesh & store-and-forward** | SQLite-opslag, automatische overdracht op achtergrond, start bij opstarten (Android), testvectoren JSON, meetscenario's B/C/D in de app | ⏳ kern al grotendeels klaar | ≥ 4 toestellen voor tests |
| **M3 Beveiliging** | identiteit, QR-contactverificatie, HPKE + Ed25519, onvervalsbare bevestigingen, versleutelde opslag | 🟡 kern gebouwd (identiteit, HPKE + Ed25519, sealed sender, bewijsbare bevestigingen, sleuteluitwisseling, sleutels in Keychain/Keystore); open: QR, versleutelde opslag eigen berichten, hardwaretest, security review | 48/48 tests [S], RFC-vectoren |
| **M4 LoRa** | Meshtastic BLE-koppeling, status, testbericht, LoRa Lab | ⏳ | **toestemming hardware-aankoop (± €160–205)** |
| **M5 Hybride** | compact LoRa-profiel, transportkeuze, zendtijdbudget | ⏳ | LoRa-hardware |
| **M6 Offline AI** (parallel) | runtime + model, huishoudprofiel, kennisbank, metingen | ⏳ | rekenregels/bronnen goedkeuren |
| **M7 Geïntegreerde testapp** | alles samen, testscenario's, export, vergelijken | ⏳ | — |
| **M8 Haalbaarheidsrapport** | classificatie per functie op basis van metingen | ⏳ | uitgevoerde praktijktests |

## Volgorde en schatting (ontwikkelsessies, indicatief)
1. M1-afronding: 1 sessie na jouw eerste testronde (fixes op basis van echte toestellen).
2. M2: 2 sessies. 3. M3: 2–3 sessies. 4. M6 parallel: 2–3 sessies. 5. M4: 2 sessies na binnenkomst hardware. 6. M5: 1–2. 7. M7/M8: 2.

## Ga/geen-ga-momenten
- Na Testgroep A+D (M1/M2): werkt iOS-achtergrond voldoende? Zo niet → FORDOS-concept bijstellen naar "bewust actief relais" en dit expliciet rapporteren.
- Vóór M4: licentiebesluit Meshtastic (GPL-3.0) en hardware-aankoop.

## Agentrollen (opdracht §22)
In deze sessie zijn alle rollen **achtereenvolgens door één agent** uitgevoerd (architect, Android, iOS, Bluetooth, security-ontwerp, QA, documentatie).
Er is dus **geen onafhankelijke** Security- of QA-beoordeling gedaan. Aanbeveling: vóór M3-afronding een aparte review-sessie (Security Agent + QA Agent)
met alleen leesrechten, die de code en dit model toetst zonder de ontwikkelkeuzes te kennen. Eén centrale backlog: dit bestand; architectuurregister: `docs/adr/`;
testregister: TEST_RESULTS.md.

## Besluitenlog
| Datum | Besluit | Gevolg |
|---|---|---|
| 9-12-2026 | Testen begint met **3 iPhones**; er zijn nog geen Android-toestellen | Eerst iOS↔iOS: directe overdracht, A→B→C, achtergrondmatrix iOS (grootste risico). Android-tests na aankoop. |
| 9-12-2026 | **Geen Mac**; wel Apple Developer-account | iOS wordt in de cloud gebouwd (GitHub Actions, macOS) en via **TestFlight** geïnstalleerd — zie docs/IOS_CLOUD_BUILD.md |
| 9-12-2026 | LoRa-hardware: akkoord in principe, **nog niet kopen** | M4 schuift achter M2/M3; geen aankoop zonder nieuw akkoord |
| 9-12-2026 | Meshtastic GPL-3.0: **geaccepteerd voor de PoC**; later uitzoeken wat dit commercieel betekent | ADR-0006 blijft open voor productfase |
| 9-12-2026 | Rekenregels AI (water e.d.): **later** | M6-berekeningen blijven configureerbaar zonder ingevulde waarden |
| 9-12-2026 | FORDOS naar **eigen privérepository** `fordos` | ADR-0008 bijgewerkt |

## Nieuwe volgorde (na besluiten)
1. iOS cloudbouw werkend + TestFlight → **eerste iPhone-test** (Testgroep A iOS↔iOS, C met 3 toestellen, D iOS-matrix).
2. M2 en M3 (opslag, achtergrond, versleuteling) — kan zonder extra hardware.
3. Android-toestellen aanschaffen → Testgroep A/D cross-platform.
4. M6 AI parallel. 5. LoRa (M4/M5) na akkoord aankoop.

## Afwijkingen van de opdracht
- Het project is gestart in de map `fordis/` van de repository `vastgoedbeheer` en daarna met volledige geschiedenis verhuisd naar `fordos` (ADR-0008).
