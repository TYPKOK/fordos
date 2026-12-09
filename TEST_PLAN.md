# FORDOS PoC — Testplan en testmatrix

## 1. Soorten bewijs (nooit door elkaar)
| Label | Betekenis | Voorbeeld |
|---|---|---|
| **S** | Geautomatiseerde softwaretest | `./gradlew :shared:jvmTest` |
| **Sim** | Simulatie (software, gesimuleerde ontmoetingen/tijd) | `StoreAndForwardTest` |
| **H** | Meting op echte hardware, handmatig of semi-automatisch uitgevoerd | Testgroep A–H |

Testresultaten worden nooit verzonnen of geëxtrapoleerd. Mislukte tests worden met reden geregistreerd.

## 2. Registratie per praktijktest
Elke H-test krijgt een regel in `testdata/results/<datum>-<testnr>.csv` met de kolommen:

`test_id, datum_tijd, groep, scenario, apparaat_a_model, os_a, apparaat_b_model, os_b, app_versie, firmware, transport, afstand_m, omgeving, app_toestand_a, app_toestand_b, berichtgrootte_b, detectie_ms, verbinding_ms, overdracht_ms, afleververtraging_ms, hops, succes, foutreden, accu_start_pct, accu_eind_pct, opmerkingen`

De app levert automatisch: `encounter`-regels (rol, adres, peer, RSSI, connect_ms, auth_ms, sync_ms, bundels, bytes, succes, uitkomst)
en `message_*`-regels (aangemaakt, overgedragen, bevestigd met `latency_ms`) — export als CSV/JSON via het Diagnose-scherm.
De tester vult omgeving, afstand, app-toestand en accu aan.

## 3. Testgroepen
### A — Directe communicatie (H)
iOS→iOS, Android→Android, iOS→Android, Android→iOS. Per richting **≥ 30 herhalingen**, beide apps op het scherm, 1 m en 10 m binnen.
Procedure: Diagnose → "Start reeks" (30 testberichten) → na afloop export op beide toestellen.
Meet: detectie-, verbindings-, overdrachtstijd, aflevering (bevestigd) — doel ≥ 95% (ontwikkeldoel, geen garantie).

### B — Multi-hop (H)
A, B, C op plaatsen waar A en C elkaar aantoonbaar **niet** zien (controle: Mesh Explorer van A toont C nooit; Bluetooth van A uit-aan bij twijfel). B staat ertussen.
Variant: relaisfunctie van B uit → bericht mag niet aankomen.

### C — Store-and-forward (H)
1. A maakt bericht voor D. 2. B komt bij A (≥ 1 min), loopt weg. 3. B komt bij C. 4. C komt bij D.
Herhaal met wachttijden van 5 min, 1 uur, 4 uur. Variant: B herstart tussendoor de telefoon → bericht moet blijven.
Controle: A toont pas "Ontvangen door eindontvanger" nadat de bevestiging terug is gereisd.

### D — Achtergrond (H) — zie matrix §4
### E — Bewegende apparaten (H)
Volgorde: (1) stilstaand met gesimuleerde contactduur (Bluetooth na *x* s uit), (2) lopen langs, (3) fietsen langs, (4) auto **alleen op afgesloten terrein,
met aparte bestuurder; de tester bedient geen telefoon tijdens het rijden**. Afstanden tot "weg": 2, 5, 10, 20 m. Snelheden noteren.
Meet: kans op succesvolle overdracht per passage (n ≥ 20 per combinatie).

### F — LoRa (H, M4) · G — Hybride (H, M5) · H — Offline AI (H, M6)
Zie DEVELOPMENT_PLAN.md; procedures worden bij de milestone uitgewerkt. Voor H: vliegtuigmodus + wifi/data uit + controle dat de app geen netwerkverbinding opent (Android: netwerk-inspectie in ontwikkelaarsopties; iOS: App Privacy Report).

### I — Beveiliging (S nu, H vanaf M3)
| Geval | Nu (S) | Vanaf M3 |
|---|---|---|
| Onjuiste netwerksleutel | `wrongNetworkKeyRejected` | + onjuiste ontvangersleutel → niet te ontsleutelen |
| Gewijzigd bericht | `tamperedBundleRejectedByIntegrityCheck` | + AEAD-fout |
| Dubbel bericht | `replayedBundleIsDuplicate`, `noDuplicateDeliveryViaTwoPaths` | idem op hardware |
| Vervalste afzender | — (nog niet beschermd) | handtekening |
| Replay | `replayedHandshakeRejected` | idem |
| Verlopen bericht | `expiredMessageNotForwardedAndMarkedExpired`, `excessiveTtlAndFutureTimestampsRejected` | idem |
| Overvolle wachtrij | `storageLimitEvictsLowPriorityRelayedFirst`, `spamFromOneSourceRateLimited` | idem |
| Ongeautoriseerde deelnemer | `wrongNetworkKeyRejected` | idem |
| Beschadigde fragmenten | `droppedFragmentsDoNotCorruptStore`, `FragmentationTest` | idem |
Alleen binnen de eigen testomgeving en met eigen toestellen.

## 4. Compatibiliteitsmatrix achtergrond (Testgroep D)
Vul per cel: ✅ (≥ 95%), ⚠️ (deels; % en vertraging), ❌, of — (niet getest). Verwachting tussen haakjes op basis van documentatie; **geen meetresultaat**.

### Android (per merk/versie een kolom)
| # | Toestand | als zender | als ontvanger | als relais |
|---|---|---|---|---|
| 1 | App op scherm | (✅) | (✅) | (✅) |
| 2 | Achtergrond, Mesh Test Mode aan | (✅) | (✅) | (✅) |
| 3 | Vergrendeld | (✅) | (✅) | (✅) |
| 4 | 5 min achtergrond | (✅) | (✅) | (✅) |
| 5 | 30 min achtergrond | (✅, scanherstart na 25 min) | (✅) | (✅) |
| 6 | Uren achtergrond | (⚠️ merkafhankelijk) | (⚠️) | (⚠️) |
| 7 | Energiebesparing | (⚠️) | (⚠️) | (⚠️) |
| 8 | Door systeem beëindigd | (⚠️ herstart dienst) | (⚠️) | (⚠️) |
| 9 | Geforceerd afgesloten | (❌) | (❌) | (❌) |
| 10 | Telefoon herstart | (❌ tot app geopend) | (❌) | (❌) |

### iOS
| # | Toestand | als zender | als ontvanger | als relais |
|---|---|---|---|---|
| 1 | App op scherm | (✅) | (✅) | (✅) |
| 2 | Achtergrond | (⚠️) | (⚠️) | (⚠️) |
| 3 | Vergrendeld | (⚠️) | (⚠️) | (⚠️) |
| 4 | 5 min achtergrond | (⚠️) | (⚠️) | (⚠️) |
| 5 | 30 min achtergrond | (⚠️ onbekend) | (⚠️) | (⚠️) |
| 6 | Uren achtergrond | (⚠️ onbekend) | (⚠️) | (⚠️) |
| 7 | Energiebesparing | (⚠️ onbekend) | (⚠️) | (⚠️) |
| 8 | Door systeem beëindigd | (⚠️ state restoration) | (⚠️) | (⚠️) |
| 9 | Geforceerd afgesloten | (❌) | (❌) | (❌) |
| 10 | Telefoon herstart | (❌ te verifiëren) | (❌) | (❌) |

### Kruiscombinaties (toestand A × toestand B)
| A \\ B | Android voorgrond | Android achtergrond | iOS voorgrond | iOS achtergrond |
|---|---|---|---|---|
| **Android voorgrond** | (✅) | (✅) | (✅) | (⚠️ alleen als iPhone verbindt) |
| **Android achtergrond** | | (✅) | (✅) | (⚠️ alleen als iPhone verbindt) |
| **iOS voorgrond** | | | (✅) | (⚠️ overflow-advertentie) |
| **iOS achtergrond** | | | | (❓ grootste onzekerheid) |

## 5. Eerste testronde: alleen 3 iPhones
| Test | Mogelijk met 3 iPhones? |
|---|---|
| A: iOS→iOS, 30× per richting | ✅ |
| B: multi-hop A→B→C (A en C buiten elkaars bereik) | ✅ (bijv. A en C in verschillende verdiepingen/huizen, B loopt) |
| C: store-and-forward A→B→C met wachttijd en herstart van B | ✅ |
| D: iOS-achtergrondmatrix, iPhone↔iPhone (de grootste onzekerheid) | ✅ |
| E: lopen/fietsen langs (iOS↔iOS) | ✅ |
| Alles met Android, LoRa | ❌ later |

## 6. Benodigde testopstelling
Minimaal 2 iPhones + 2 Android-toestellen (van verschillende merken) voor groep A/D; 4 toestellen voor groep C (A→B→C→D).
Zie HARDWARE_REQUIREMENTS.md.
