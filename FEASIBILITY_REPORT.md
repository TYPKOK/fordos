# FORDOS PoC — Technische haalbaarheidsanalyse (v0.1, 9 december 2026)

> **Status van dit rapport:** voorlopige beoordeling op basis van documentatie, broncode-onderzoek en
> geautomatiseerde softwaretests. **Er zijn nog géén metingen op echte telefoons of LoRa-hardware gedaan.**
> Iedere classificatie hieronder is daarom een *verwachting*, geen bewezen resultaat. Het eindrapport (Milestone 8)
> vervangt deze verwachtingen door meetresultaten.

Legenda bewijsniveau: **[D]** documentatie/bron · **[S]** geautomatiseerde softwaretest · **[Sim]** simulatie · **[H]** hardwaremeting (nog geen).

## 1. Samenvatting in gewone taal

| Doel | Verwachting | Belangrijkste reden |
|---|---|---|
| A. Telefoon ↔ telefoon via Bluetooth (alle 4 combinaties) | **Haalbaar, met beperkingen** | Werkt betrouwbaar als minstens één van beide apps op het scherm staat. Op de achtergrond verschilt het sterk per combinatie (zie §3). |
| B. Telefoons geven berichten automatisch door (mesh) | **Haalbaar met beperkingen** | Protocol werkt in simulatie [Sim]. In de praktijk beperkt door achtergrondregels van iOS en accu-beheer van Android-fabrikanten. |
| C. Store-and-forward (afzender en ontvanger nooit tegelijk in bereik) | **Haalbaar met beperkingen** | Kern geïmplementeerd en getest A→B→C→D met terugreizende bevestiging [S/Sim]. Hangt in de praktijk af van hoe vaak telefoons elkaar écht "zien". |
| D. LoRa via externe apparaten | **Technisch mogelijk, nog niet aangetoond** | Meshtastic heeft een gedocumenteerde Bluetooth-API [D]. Beperkt: ±233 bytes per pakket, 10% zendtijd, en Meshtastic bewaart géén willekeurige berichten voor offline ontvangers. GPL-3.0-licentie vraagt een beslissing. |
| E. Volledig lokale AI | **Haalbaar** | Meerdere runtimes en commercieel bruikbare modellen beschikbaar (Gemma 4 E2B/E4B Apache-2.0, Qwen3 Apache-2.0) [D]. Nederlandse kwaliteit en accu/warmte moeten gemeten worden. |
| F. Hybride (Bluetooth + LoRa in één route) | **Technisch mogelijk, nog niet aangetoond** | Berichtformaat is al transport-onafhankelijk ontworpen [S]. LoRa vereist een compact profiel. |
| Passerende auto (enkele seconden contact) | **Onzeker — grootste risico** | Bij 50 km/u is een telefoon ca. 3–5 s in bereik. Verbinden + handshake + overdracht kost naar verwachting 1–3 s als beide apps actief zijn; met vergrendelde iPhone kan alleen het ontdekken al langer duren. Moet gemeten worden. |

**Kernconclusie:** de software-architectuur is haalbaar en voor een belangrijk deel al gebouwd. Het grootste risico zit
niet in de code, maar in de **regels van iOS en Android voor apps op de achtergrond**. Een netwerk dat werkt terwijl
telefoons ongemerkt in zakken zitten, is op iPhones zeer waarschijnlijk **niet** volledig haalbaar met toegestane middelen.
Een netwerk van mensen die bewust "Mesh Test Mode" aanzetten (Android: zichtbare melding; iOS: app recent geopend) is wél realistisch.

## 2. Per doelstelling

### A. Directe smartphone-communicatie
- **Technologie:** Bluetooth Low Energy (BLE) met een eigen GATT-service. Beide platformen kunnen tegelijk *central*
  (zoeken/verbinden) en *peripheral* (adverteren/ontvangen) zijn [D: Apple Core Bluetooth, Android BLE-documentatie].
- **Gebouwd:** Android-app (APK) met beide rollen; iOS-broncode met beide rollen (nog niet gecompileerd — Mac nodig).
- **Interoperabiliteit iOS ↔ Android:** standaard GATT is platformonafhankelijk. Bekende valkuilen die het ontwerp al afvangt:
  - Android wisselt zijn Bluetooth-adres periodiek (privacy) → identiteit wordt via de handshake (NodeId) vastgesteld, niet via het adres.
  - iOS kan in advertenties geen eigen data meesturen (alleen service-UUID en naam) → ID volgt na verbinden.
  - Twee telefoons kunnen tegelijk naar elkaar verbinden → sessie-arbitrage (laagste NodeId is central) [S].
- **Onzeker:** achtergrondgedrag (zie §3), MTU-onderhandeling tussen merken, stabiliteit van gelijktijdige rollen op oudere Android-toestellen.

### B. Mesh networking
- **Formeel Bluetooth Mesh (Bluetooth SIG) is ongeschikt**: het is bedoeld voor beheerde netwerken van lampen/sensoren met
  *provisioning*, kleine berichten en *flooding* zonder bewaren voor offline ontvangers; smartphones kunnen alleen via een
  GATT-proxy meedoen. Zie [ADR-0002](docs/adr/0002-eigen-gatt-protocol-geen-bluetooth-mesh.md).
- **Gekozen:** een eigen *opportunistisch* netwerk: bij elke ontmoeting wisselen twee telefoons ontbrekende berichten uit
  (epidemisch/"gossip", met begrenzingen). Dit is het model van Delay-Tolerant Networking (RFC 9171 als referentie, niet als implementatie).

### C. Store-and-forward
Geïmplementeerd en getest in de gedeelde kern ([S]/[Sim], zie TEST_RESULTS.md): unieke ID's, deduplicatie, vervaldatum,
maximale bewaartermijn, hoplimiet, prioriteiten, wachtrij, eind-tot-eind-bevestiging, begrensde verspreiding (max. 6 relais per bericht),
opslaglimieten met verdringing, spam-limiet per afzender, persistentie na herstart, en de vijf afleverstatussen.
Efficiënte inventarisvergelijking: **Bloom-filter** (±1,2 byte per bekend bericht, 1% kans op overslaan per ontmoeting) — [ADR-0004](docs/adr/0004-bloom-inventaris.md).

### D. LoRa
- Meshtastic-apparaten zijn kant-en-klaar, goedkoop en hebben een **gedocumenteerde** telefoon-API via Bluetooth
  (service `6ba1b218-…`, ToRadio/FromRadio/FromNum) [D: meshtastic.org/docs/development/device/client-api].
- FORDOS-berichten gaan als binaire payload op een privé-poort (PRIVATE_APP) en worden door FORDOS zelf end-to-end versleuteld,
  bóven op de Meshtastic-kanaalversleuteling.
- **Beperkingen** [D]: max. ±233 bytes per LoRa-pakket (te verifiëren in `mesh.proto`); EU868 sub-band 869,4–869,65 MHz:
  max. 500 mW ERP en **10% zendtijd**; Meshtastic Store & Forward werkt alleen op ESP32-apparaten met PSRAM, als *router*, en
  bewaart tekstberichten — niet onze binaire berichten. **Bewaren voor offline ontvangers moet dus op de telefoons gebeuren.**
- **Licentie:** Meshtastic-firmware, apps én protobuf-definities zijn **GPL-3.0** [D]. Voor deze PoC geen probleem; voor een
  commercieel gesloten product wel een beslispunt (zie LICENSE_REGISTER.md en vragen).

### E. Lokale AI
Zie [docs/AI_MODEL_PROPOSAL.md](docs/AI_MODEL_PROPOSAL.md). Voorstel: Android LiteRT-LM + Gemma 4 E2B; iOS Apple Foundation Models
(nieuwere iPhones) plus LiteRT-LM of llama.cpp voor vergelijkbaarheid en oudere toestellen. Berekeningen en veiligheidsregels in gewone code.

### F. Hybride
De bundel (het berichtformaat) bevat geen transport-specifieke velden; hetzelfde versleutelde bericht kan via BLE of LoRa.
Voor LoRa komt een compact profiel (kleinere koppen, geen Bloom-filter over de radio, strengere prioriteit) — Milestone 5.

## 3. Achtergrond: wat de platformen toestaan (verwachting op basis van documentatie)

| Situatie | Android (met voorgronddienst "Mesh Test Mode") | iOS |
|---|---|---|
| App open | ✅ volledig | ✅ volledig |
| Achtergrond / vergrendeld | ✅ blijft werken (zichtbare melding verplicht); fabrikant-accubeheer kan ingrijpen | ⚠️ werkt, maar trager scannen; advertentie alleen vindbaar voor **iPhones** die actief naar FORDOS zoeken |
| 5 / 30 min / uren achtergrond | ✅ verwacht, mits accu-optimalisatie uit; per merk testen | ⚠️ systeem kan app beëindigen; *state restoration* kan hem voor Bluetooth-gebeurtenissen opnieuw starten |
| Energiebesparingsmodus | ⚠️ scans worden beperkt | ⚠️ onbekend, testen |
| Door systeem beëindigd | ✅ dienst wordt herstart (START_STICKY) | ⚠️ herstart via state restoration (niet gegarandeerd) |
| Handmatig geforceerd afgesloten | ❌ werkt niet tot gebruiker app opent | ❌ iOS herstart de app niet |
| Telefoon herstart | ❌ (nu) tot gebruiker app opent; automatisch starten is mogelijk als uitbreiding | ❌ waarschijnlijk tot gebruiker app opent (te verifiëren) |

Gevolg voor de kruiscombinaties: **iPhone op achtergrond ↔ Android** werkt naar verwachting alleen als de **iPhone de verbinding start**
(Android ziet de achtergrond-advertentie van iOS niet). **Twee iPhones die allebei op de achtergrond staan** vinden elkaar mogelijk slecht of niet — dit is
de belangrijkste meetvraag van Testgroep D.

## 4. Grootste technische onzekerheden (gerangschikt)

| # | Onzekerheid | Impact | Hoe we het vaststellen |
|---|---|---|---|
| 1 | iOS-achtergrond: ontdekken iPhone↔iPhone en iPhone↔Android met vergrendelde schermen | Zeer hoog: bepaalt of "telefoon in de zak" werkt | Testgroep D, compatibiliteitsmatrix |
| 2 | Korte ontmoetingen (auto/fiets): ontdek- + verbindtijd | Hoog | Testgroep E, eerst stilstaand met timers, dan lopend/fietsend, voertuig alleen op afgesloten terrein |
| 3 | Fabrikant-specifiek accubeheer Android (Samsung, Xiaomi, …) | Hoog | Testen op ≥2 merken |
| 4 | LoRa-capaciteit: 10% zendtijd en ±233 bytes per pakket versus versleutelingsoverhead (±100+ bytes) | Middel | Compact profiel; zendtijdbudget meten |
| 5 | GPL-3.0 van Meshtastic voor latere commerciële toepassing | Middel (juridisch) | Beslissing opdrachtgever; alternatief MeshCore (MIT, te verifiëren) of eigen implementatie op basis van documentatie (juridisch advies) |
| 6 | Nederlandse taalkwaliteit en warmte/accu van lokale modellen | Middel | Testgroep H met vaste NL-vragenset |
| 7 | Metadata-privacy: vaste service-UUID maakt FORDOS-gebruikers herkenbaar in de buurt | Middel | Bewust geaccepteerd voor PoC; zie THREAT_MODEL.md |
| 8 | Cryptografie-keuze zonder onafhankelijke review | Middel | Gestandaardiseerde bouwstenen (HPKE, Ed25519); review vóór productie |

## 5. Wat al werkt (aantoonbaar) en wat niet

- ✅ **[S]** 34 geautomatiseerde tests van de protocolkern slagen (direct, multi-hop, store-and-forward, herstart, beveiligingsgevallen).
- ✅ Android-APK bouwt zonder fouten; lint zonder fouten. **Niet** op een echt toestel getest.
- ⏳ iOS-app: broncode klaar, **niet gecompileerd** (Mac nodig).
- ⏳ End-to-end-versleuteling: ontworpen (SECURITY_MODEL.md), nog **niet** gebouwd (Milestone 3). Tot dan: alleen fictieve testberichten; tussenstations kunnen M1-testberichten lezen.
- ⏳ LoRa, AI: onderzocht, nog niet gebouwd.

## 6. Bronnen (geraadpleegd 9 december 2026)
- Meshtastic Client API: https://meshtastic.org/docs/development/device/client-api/
- Meshtastic Store & Forward-module: https://meshtastic.org/docs/configuration/module/store-and-forward-module/
- Meshtastic radio-instellingen: https://meshtastic.org/docs/overview/radio-settings
- Meshtastic juridisch/licentie: https://meshtastic.org/docs/legal/
- Meshtastic protobufs (GPL-3.0-only): https://jsr.io/@meshtastic/protobufs
- Meshtastic Python BLE-interface (UUID's): https://python.meshtastic.org/ble_interface.html
- Bitchat: https://github.com/permissionlesstech/bitchat
- LiteRT-LM: https://developers.google.com/edge/litert-lm/overview en https://developers.googleblog.com/blazing-fast-on-device-genai-with-litert-lm/
- Gemma 4 (Apache 2.0): https://blog.google/innovation-and-ai/technology/developers-tools/gemma-4/ en https://huggingface.co/google/gemma-4-E2B
- Apple Foundation Models: https://www.apple.com/newsroom/2025/09/apples-foundation-models-framework-unlocks-new-intelligent-app-experiences/
- Qwen3 GGUF (Apache 2.0): https://huggingface.co/Qwen/Qwen3-1.7B-GGUF
- EU868-limieten: https://www.thethingsnetwork.org/docs/lorawan/regional-limitations-of-rf-use/
- Apple Core Bluetooth (achtergrond): https://developer.apple.com/library/archive/documentation/NetworkingInternet/Conceptual/CoreBluetooth_concepts/CoreBluetoothBackgroundProcessingForIOSApps/PerformingTasksWhileYourAppIsInTheBackground.html
- Android BLE: https://developer.android.com/develop/connectivity/bluetooth/ble/ble-overview
- RFC 9171 Bundle Protocol v7: https://www.rfc-editor.org/rfc/rfc9171
- RFC 9180 HPKE: https://www.rfc-editor.org/rfc/rfc9180

Niet alle bronnen zijn in deze sessie opnieuw volledig gelezen; feiten met "te verifiëren" worden bij de betreffende milestone gecontroleerd.
