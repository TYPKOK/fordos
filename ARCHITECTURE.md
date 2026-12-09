# FORDOS PoC — Architectuur

## 1. Uitgangspunten
1. **Elke module los testbaar en vervangbaar.** De protocolkern kent geen Bluetooth, LoRa of UI.
2. **Hardware native, logica gedeeld.** Bluetooth/LoRa/AI-runtimes via de officiële platform-API's; protocol en store-and-forward één keer, gedeeld.
3. **Deterministisch waar het ertoe doet.** Routering, berekeningen en veiligheidsregels zijn gewone, geteste code — nooit het taalmodel.
4. **Communicatie werkt zonder AI.** De berichtenlaag heeft geen afhankelijkheid van de AI-engine.

## 2. Platformkeuze (zie [ADR-0001](docs/adr/0001-kmp-kern-native-ble-ui.md))

| Criterium | Flutter | React Native | Volledig native (2× apart) | **Kotlin Multiplatform-kern + native** |
|---|---|---|---|---|
| BLE peripheral-rol (adverteren + GATT-server) | via plugins; peripheral-ondersteuning beperkt/wisselend | idem | volledig | volledig (native laag) |
| iOS state restoration / achtergrondmodi | moet alsnog native | moet alsnog native | volledig | volledig |
| Protocol één keer schrijven | ja (Dart) | ja (JS) | **nee — 2 implementaties, risico op verschillen** | **ja (Kotlin, gecompileerd naar iOS-framework)** |
| Testbaar zonder telefoon | ja | ja | per platform | **ja, op elke computer (JVM)** |
| Onderhoud / bekendheid | goed | goed | 2 codebases | gemiddeld (KMP is volwassen sinds 2023) |

**Keuze:** gedeelde kern in Kotlin Multiplatform, Bluetooth en UI native (Kotlin/Compose op Android, Swift/SwiftUI op iOS).
Flutter/React Native zijn afgewezen omdat juist de kritieke onderdelen (peripheral-rol, achtergrond, herstel) tóch native moeten,
en de pluginlaag dan een extra foutbron is.

## 3. Modules

```mermaid
flowchart TB
  subgraph UI["Shared Application Layer (UI per platform)"]
    D[Dashboard] --- M[Berichten] --- X[Mesh Explorer] --- L[LoRa Lab] --- A[AI Lab] --- G[Diagnostics]
  end
  subgraph CORE["Gedeelde kern (Kotlin Multiplatform) — gebouwd"]
    R[Message Routing Engine<br/>PeerLink: handshake, inventaris, overdracht]
    S[Store-and-Forward Engine<br/>MeshNode: wachtrij, dedup, TTL, hops, limieten]
    B[Bundelformaat + fragmentatie]
    DL[Logging & Benchmark<br/>DiagnosticsLog]
  end
  subgraph SEC["Encryption & Identity — M3"]
    K[Identiteit + sleutels<br/>Keychain / Keystore]
    E[E2E: HPKE + Ed25519]
  end
  subgraph TR["Transports (native)"]
    BLE[Bluetooth Transport<br/>Android: gebouwd · iOS: code klaar]
    LORA[LoRa Transport<br/>Meshtastic Client API — M4]
  end
  subgraph AI["Offline AI — M6 (los van berichten)"]
    AIE[Offline AI Engine] --- KB[Local Knowledge DB] --- HP[Household Profile]
    DET[Deterministische rekenregels]
  end
  DB[(Local Message Database<br/>nu: snapshotbestand · M2: SQLite)]
  T[Test & Diagnostics Engine]

  UI --> CORE
  UI --> AI
  R --> S --> DB
  R --> B
  BLE --> R
  LORA --> R
  S --> E
  E --> K
  AIE -. "stelt concept voor; gebruiker bevestigt" .-> M
  T --> DL
```

| Module (opdracht §5) | Implementatie | Status |
|---|---|---|
| Shared Application Layer | Compose (Android), SwiftUI (iOS); zelfde 6 schermen | M1: Android gebouwd, iOS code |
| Bluetooth Transport Layer | `BleTransport.kt`, `MeshController.swift` | M1 |
| LoRa Transport Layer | adapter op Meshtastic Client API | M4 |
| Message Routing Engine | `PeerLink` (sessie per ontmoeting), `SessionRegistry` | M1 gebouwd |
| Store-and-Forward Engine | `MeshNode` | M1/M2 gebouwd (kern) |
| Encryption & Identity | interface + platform-crypto (CryptoKit / Tink) | M3 |
| Local Message Database | nu binaire snapshot; M2: SQLite (SQLDelight) | deels |
| Offline AI Engine | LiteRT-LM / llama.cpp / Apple Foundation Models | M6 |
| Local Knowledge Database | SQLite FTS5 met bron + versie per document | M6 |
| Household Profile | lokaal, versleuteld opgeslagen | M6 |
| Test & Diagnostics Engine | testreeksen, scenario's, export | M1 basis |
| Logging & Benchmark Engine | `DiagnosticsLog` (CSV/JSON) + `encounter`-metingen | M1 gebouwd |

## 4. Gegevensstroom van één bericht

1. Gebruiker maakt bericht → `MeshNode.createMessage` → status **Aangemaakt** → **Lokaal opgeslagen**.
2. Telefoons ontmoeten elkaar → BLE-verbinding → `PeerLink`: HELLO/AUTH (lidmaatschap testnetwerk) → INVENTORY (Bloom-filter).
3. Elke kant stuurt bundels die de ander nog niet kent (prioriteit eerst) → ontvanger controleert integriteit, vervaldatum, hops, limieten → link-bevestiging.
4. Afzender ziet **Overgedragen aan relais** (nooit "afgeleverd").
5. Eindontvanger maakt een **ontvangstbevestiging** (eigen bundel, hoge prioriteit) die via het netwerk terugreist.
6. Pas bij die bevestiging: **Ontvangen door eindontvanger**. Zonder bevestiging vóór de vervaltijd: **Verlopen**.

## 5. Threading en opslag
- Alle kern-aanroepen lopen per app via één seriële wachtrij (Android `HandlerThread`, iOS `DispatchQueue`). De kern is bewust niet thread-safe → eenvoudiger en voorspelbaar.
- Persistentie: na elke wijziging (max. 2×/s) een atomaire snapshot in de privé-opslag van de app. Overleeft app- en telefoonherstart [S].

## 6. Architectuurbeslissingen (ADR's)
- [ADR-0001](docs/adr/0001-kmp-kern-native-ble-ui.md) Kotlin Multiplatform-kern, native Bluetooth en UI
- [ADR-0002](docs/adr/0002-eigen-gatt-protocol-geen-bluetooth-mesh.md) Eigen GATT-protocol, geen Bluetooth SIG Mesh, Bitchat als referentie
- [ADR-0003](docs/adr/0003-bundelformaat-en-store-and-forward.md) Bundelformaat en store-and-forward-regels
- [ADR-0004](docs/adr/0004-bloom-inventaris.md) Bloom-filter voor inventarisvergelijking
- [ADR-0005](docs/adr/0005-cryptografie.md) Cryptografie: HPKE + Ed25519, netwerksleutel voor deelname
- [ADR-0006](docs/adr/0006-lora-via-meshtastic.md) LoRa via Meshtastic Client API
- [ADR-0007](docs/adr/0007-lokale-ai.md) Lokale AI-runtimes en modellen
- [ADR-0008](docs/adr/0008-locatie-in-repository.md) Locatie van FORDOS in deze repository

Zie ook: [docs/TECHNOLOGY_COMPARISON.md](docs/TECHNOLOGY_COMPARISON.md) en [PROTOCOL_SPECIFICATION.md](PROTOCOL_SPECIFICATION.md).
