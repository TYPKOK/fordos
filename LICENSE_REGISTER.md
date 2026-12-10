# FORDOS PoC — Licentieregister

Gecontroleerd op 9 december 2026 via de genoemde bronnen. **Geen juridisch advies**; vóór commercieel gebruik juridisch laten toetsen.

## In gebruik (v0.1.0-m1)
| Component | Versie | Licentie | Commercieel gebruik | Bron |
|---|---|---|---|---|
| Kotlin / Kotlin Multiplatform | 2.1.21 | Apache-2.0 | ja | kotlinlang.org |
| Android Gradle Plugin, AndroidX, Jetpack Compose | 8.7.3 / BOM 2024.12.01 | Apache-2.0 | ja | developer.android.com |
| kotlinx.coroutines | 1.9.0 | Apache-2.0 | ja | github.com/Kotlin/kotlinx.coroutines |
| Gradle (wrapper) | 8.14.3 | Apache-2.0 | ja | gradle.org |
| Apple Core Bluetooth, SwiftUI, CommonCrypto | iOS SDK | Apple SDK-licentie | ja, binnen Apple-voorwaarden | developer.apple.com |
| XcodeGen (alleen ontwikkeltool) | — | MIT | ja | github.com/yonaskolb/XcodeGen |
| Bouncy Castle (bcprov-jdk18on) | 1.79 | Bouncy Castle-licentie (MIT-stijl) | ja | bouncycastle.org/licence.html — crypto JVM/Android (M3) |
| Apple CryptoKit | iOS SDK (iOS 17+) | Apple SDK-licentie | ja, binnen Apple-voorwaarden | crypto iOS (M3) |

## Gepland / onderzocht
| Component | Licentie | Commercieel gebruik | Opmerking |
|---|---|---|---|
| Meshtastic firmware, apps, **protobufs** | **GPL-3.0(-only)** | ja, maar afgeleid werk moet onder GPL-3.0 met broncode | Officieel: "All commercial use must comply with the terms of the GPLv3" (meshtastic.org/docs/legal). Of een app die alleen de protobufs gebruikt een afgeleid werk is: **juridisch open punt**. Merknaam "Meshtastic" heeft eigen richtlijnen. |
| MeshCore (alternatieve LoRa-firmware) | MIT (te verifiëren) | ja | Alternatief als GPL bezwaarlijk is; functionaliteit niet geverifieerd |
| Bitchat (iOS/Android) | Unlicense / publiek domein (volgens repository, te verifiëren in LICENSE-bestand) | ja | Alleen als referentie gebruikt; geen code overgenomen |
| Google Tink | Apache-2.0 | ja | overwogen voor Android-crypto; vervangen door Bouncy Castle (zie SECURITY_MODEL §3) |
| SQLDelight | Apache-2.0 | ja | database (M2) |
| Google LiteRT-LM | Apache-2.0 | ja | AI-runtime (M6) |
| llama.cpp | MIT | ja | AI-runtime (M6) |
| Apple Foundation Models framework | Apple SDK + gebruiksrichtlijnen | ja, binnen Apple-voorwaarden | alleen op Apple Intelligence-toestellen |
| Gemma 4 (E2B/E4B) | Apache-2.0 | ja | model (M6) |
| Gemma 3 (1B e.a.) | Gemma Terms of Use + Prohibited Use Policy | ja, met gebruiksbeperkingen | alleen indien nodig |
| Qwen3 (0,6B / 1,7B / 4B) | Apache-2.0 | ja | model (M6) |
| Llama 3.2 (1B/3B) | Llama 3.2 Community License | ja, met voorwaarden (o.a. naamsvermelding, AUP) | alleen ter vergelijking |
| Phi-4-mini | MIT (te verifiëren) | ja | ter vergelijking |

## Besluiten
- 9-12-2026: GPL-3.0 van Meshtastic **geaccepteerd voor de PoC**. Commerciële gevolgen worden vóór een productfase uitgezocht.

## Regels
- Nieuwe afhankelijkheid → eerst in dit register, met licentie en bron.
- Geen GPL-code in de gedeelde kern of iOS/Android-apps zonder besluit van de opdrachtgever (zie vraag in README).
