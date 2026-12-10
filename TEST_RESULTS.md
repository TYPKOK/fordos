# FORDOS PoC — Testresultaten

## Geautomatiseerde softwaretests (S / Sim)
Uitgevoerd op 9 december 2026 in de ontwikkelomgeving (Linux, JDK 21) met `./gradlew :shared:jvmTest`.
**Resultaat: 35 van 35 tests geslaagd** (sinds 9-12-2026 ook in GitHub Actions bij elke push). Dit zijn software- en simulatietests, **geen** metingen op telefoons.

| Testklasse | Tests | Label | Wat aangetoond is |
|---|---|---|---|
| CodecTest | 5 | S | bundel- en frameformaat, ID-stabiliteit, SHA-256-testvector, afkappen gedetecteerd |
| FragmentationTest | 6 | S | fragmentatie, volgorde, duplicaten, limieten, time-out |
| BloomFilterTest | 1 | S | geen valse negatieven; < 3% valse positieven; 500 ID's < 700 bytes |
| StoreAndForwardTest | 13 | Sim | (incl. 200× directe aflevering met willekeurige Bloom-seeds); directe aflevering + bevestiging; relais ≠ afgeleverd; A→B→C→D met terugreizende bevestiging; geen dubbele aflevering; verlopen; hoplimiet; begrensde verspreiding; opslaglimiet; relais uit; herstart; MTU 20; 30+30 berichten |
| SecurityTest | 9 | Sim | verkeerde netwerksleutel; replay handshake; gemanipuleerde bundel; verloren fragment + herstel; replay bundel; te lange TTL / toekomsttijd; spam-limiet; valse bevestiging van niet-bestemming; arbitrage dubbele sessies |
| DiagnosticsTest | 1 | S | CSV/JSON-export |

Gevonden en hersteld via CI: een vals positief in het Bloom-filter kon een direct bericht in één ontmoeting overslaan (zelden, ~1%).

Bekende beperking aangetoond door test: een bevestiging met een vervalst `source`-veld wordt in M1 nog geaccepteerd (oplossing in M3).

## Bouw
- Android: `./gradlew :androidApp:assembleRelease` — geslaagd; `lintRelease` — 0 fouten, 4 waarschuwingen (versie-updates, onschuldige API-melding).
- iOS: **compileert** in GitHub Actions (simulator) sinds 9-12-2026, en een ondertekende build (Xcode 26, versie 0.1.0) is op 9-12-2026 **geüpload naar TestFlight**. Nog niet op een iPhone getest.

## Hardwaremetingen (H)
**Nog geen.** Testgroepen A–I wachten op toestellen (zie DEVELOPMENT_PLAN.md, "Wat ik van je nodig heb").

## Eerste hardwaretest: 2 iPhones (10-12-2026, uitgevoerd door opdrachtgever)
Soort resultaat: **hardware**, informeel (nog geen volledig testprotocol).
- Ontdekking + verbinding + authenticatie iPhone↔iPhone: **gelukt** (apparaat-ID van de ander werd zichtbaar; dat kan alleen na een geslaagde handshake).
- Testbericht A→B na die eerste synchronisatie: **niet afgeleverd** (status "Lokaal opgeslagen", 0× overgedragen).
- Oorzaak (analyse broncode): iOS meldt een toestel maar één keer per scan; na de eerste sessie werd nooit opnieuw verbonden.
- Herstel in build 0.1.0 (TestFlight, 10-12-2026): bekende toestellen opnieuw verbinden, scan elke minuut herstarten. **Nog niet opnieuw getest.**
- Hertest na update (10-12-2026): het **oude** bericht kwam aan; een **nieuw** bericht daarna niet.
- Waarschijnlijke oorzaak: het Close-frame ging verloren bij het verbreken, de oude sessie bleef "actief" en elke volgende sessie werd als dubbel geweigerd. **Nagebootst in simulatie** (test `staleSessionDoesNotBlockNextEncounter` faalt zonder herstel, slaagt met herstel; 36/36 tests groen).
- Herstel in volgende TestFlight-build (10-12-2026). **Nog niet op hardware getest.**
- Derde test (10-12-2026, build 10, iOS 27.2): gebruiker zag "niets komt aan". **Logboek toestel A geanalyseerd:**
  - Beide berichten A→B zijn wél afgeleverd en bevestigd, maar pas na ±7–9 minuten (latency 442 s en 536 s); bericht B→A kwam in dezelfde sessie aan.
  - Oorzaak van de vertraging: veel sessies waarin A (central) een HELLO stuurde en **geen antwoord** kreeg (41 bytes uit, 0 in), of direct PROTOCOL_ERROR. B kreeg bij een nieuwe verbinding over dezelfde Bluetooth-verbinding geen nieuwe aanmelding van iOS; de HELLO kwam bij de oude (afgesloten of al gesynchroniseerde) sessie terecht.
  - Daarnaast botsten gelijktijdige verbindingen in beide richtingen vaak (DUPLICATE_SESSION).
  - Herstel (build 11): peripheral start een verse sessie bij een nieuwe HELLO (`PeerLink.needsNewSession`, ook op Android), en het toestel met de hoogste ID wacht langer met opnieuw verbinden. 37/37 tests groen. **Nog niet op hardware getest.**
- **Vierde test (10-12-2026, build 13, iOS 27.2): versturen én ontvangen werkt in beide richtingen (A→B en B→A)** volgens opdrachtgever. Eerder logboek A: aflevering + bevestiging in 2,7 s. Informeel; de herhaalde meting (30× per richting, deel 19) staat nog open.

### Status Testgroep A (iOS↔iOS direct)
Werkend aangetoond op hardware (2 × iPhone, iOS 27.2, beide apps op de voorgrond). Nog te meten: herhaalbaarheid, tijden, achtergrond. Vervolg: docs/TESTRONDE_1.md.

## M3 — end-to-end-versleuteling (10-12-2026)
Soort resultaat: **software/simulatie [S]** + officiële testvectoren. **Nog niet op hardware.**
- Kern-tests: **48/48 geslaagd** (JVM).
- `CryptoVectorTest`: Bouncy Castle geeft exact de uitkomst van **RFC 9180 bijlage A.2.1** (HPKE X25519/ChaCha20-Poly1305) en **RFC 8032 TEST 1** (Ed25519).
- `SecurityTest` (nieuw): relais ziet inhoud en afzender niet; gewijzigde kop of omgeleide bestemming wordt geweigerd; vervalste bevestiging wordt geweigerd door afzender én relais; KEYS-frame zonder bezitsbewijs wordt geweigerd; sleutels worden via een tussenstation geleerd en A→B→C werkt versleuteld; contacten overleven herstart.
- `InteropVectorTest` + `scripts/crypto-interop.swift`: een echt FORDOS-bericht van Bouncy Castle is in CI (macOS, 10-12-2026) met **Apple CryptoKit** geopend en gecontroleerd: **12/12 controles OK** (RFC 9180, RFC 8032, ontsleutelen, beide handtekeningen, H(r), afzender-ID, gewijzigde kop geweigerd).
- iOS-app met M3 compileert en is als **build 15** naar TestFlight geüpload. Nog niet op een iPhone getest.
