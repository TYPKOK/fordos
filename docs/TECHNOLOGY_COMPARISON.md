# Vergelijking Bluetooth- en LoRa-technologieën

## 1. Telefoon-naar-telefoon
| Technologie | iOS | Android | iOS↔Android | Bereik (indicatief) | Achtergrond | Oordeel voor FORDIS |
|---|---|---|---|---|---|---|
| **BLE GATT (eigen protocol)** | ✅ Core Bluetooth | ✅ | ✅ standaard | 10–50 m binnen/buiten, afhankelijk van toestel | beperkt, maar door beide platformen ondersteund | **Gekozen** |
| Bluetooth SIG Mesh | ❌ geen native node-rol | ❌ idem | via GATT-proxy | — | — | Ongeschikt (provisioning, kleine berichten, geen store-and-forward) |
| BLE Coded PHY (lange afstand) | ❌ niet beschikbaar voor apps | ✅ op veel toestellen | ❌ | tot ~4× | — | Alleen Android↔Android; later onderzoeken |
| Apple Multipeer Connectivity | ✅ | ❌ | ❌ | wifi/BT | voorgrond | Niet cross-platform |
| Google Nearby Connections | ⚠️ iOS-versie bestaat (open source), niet geverifieerd | ✅ (Play Services) | ⚠️ te verifiëren | | voorgrond | Afhankelijk van Google; nader onderzoek optioneel |
| **Wi-Fi Aware (NAN)** | ⚠️ nieuw sinds iOS 26 (te verifiëren) | ✅ Android 8+ (toestelafhankelijk) | ⚠️ mogelijk | 50–100 m, hoge snelheid | beperkt | **Interessante vervolgoptie** voor grotere berichten; na M2 verkennen |
| Wi-Fi Direct | ❌ | ✅ | ❌ | | | Niet cross-platform |

## 2. Bestaande open-sourceprojecten (telefoon-mesh)
| Project | Licentie | Platformen | Wat het doet | Waarom (niet) hergebruikt |
|---|---|---|---|---|
| **Bitchat** | publiek domein (Unlicense, te verifiëren) | iOS + Android-port | BLE-mesh-chat, Noise-versleuteling, max. 7 hops, Nostr via internet | Goed referentiemateriaal voor BLE-dual-role. Doel verschilt (chat/flooding, geen expliciete store-and-forward met bevestiging); README waarschuwt dat geen externe security review is gedaan. Niet geforkt; ideeën vergeleken (ADR-0002). |
| Briar | GPL-3.0 | alleen Android | BT/wifi/Tor, sterke beveiliging | Geen iOS |
| Meshtastic-apps | GPL-3.0 | iOS + Android | Bedienen LoRa-radio | Gebruiken we alleen als referentie voor de Client API |

## 3. LoRa
| Optie | Licentie | Telefoon-API | Store-and-forward | Kosten | Oordeel |
|---|---|---|---|---|---|
| **Meshtastic** | GPL-3.0 | ✅ gedocumenteerd (BLE, serieel, TCP) | alleen tekst, ESP32+PSRAM, router-rol | €25–50 per node | **Gekozen voor PoC** (bewezen, veel hardware, documentatie) |
| MeshCore | MIT (te verifiëren) | companion-protocol | "room servers" (te verifiëren) | idem | Alternatief bij licentiebezwaar; eerst verifiëren |
| LoRaWAN | open specificatie | via gateway + internet | n.v.t. | gateway nodig | Afgewezen: afhankelijk van gateway/netwerkserver |
| Eigen firmware | eigen | eigen | eigen | ontwikkeltijd | Pas na PoC, als Meshtastic aantoonbaar tekortschiet |

Kernpunten Meshtastic: BLE-service `6ba1b218-15a8-461f-9fa8-5dcae273eafd`, characteristics ToRadio (`f75c76d2-…`), FromRadio (`2c55e69e-…`, oudere firmware: `8ba2bcc2-…`), FromNum (`ed9da18c-…`, 4-byte teller als wekker; daarna FromRadio leeglezen). UUID's per firmwareversie verifiëren.
