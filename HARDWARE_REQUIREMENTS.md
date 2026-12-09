# FORDOS PoC — Benodigde hardware en indicatieve kosten

> Prijzen zijn **indicatief** (geschat, december 2026, incl. btw, excl. verzending) en niet live gecontroleerd.
> **Er wordt niets gekocht zonder jouw toestemming.** Budget PoC: max. €500 excl. bestaande telefoons.

## 1. Telefoons (bij voorkeur bestaande toestellen)
| Rol | Minimaal | Aanbevolen | Eisen |
|---|---|---|---|
| iPhone | 2 | 3 | iOS 16+; voor Apple Foundation Models: iPhone 15 Pro of nieuwer met iOS 26+ |
| Android | 2 | 3, van ≥ 2 merken (bijv. Samsung + Pixel) | Android 8+ (bij voorkeur 12+), BLE-peripheral-ondersteuning |
| Totaal voor store-and-forward A→B→C→D | 4 | 5–6 | |

Als er te weinig Android-toestellen zijn: tweedehands Pixel 6a / Samsung A-serie, indicatief **€80–150 per stuk**.

### Aankoopadvies Android (nog niet gekocht)
Twee toestellen van **verschillende merken**, Android 13 of nieuwer, Bluetooth 5:
- 1× **Samsung Galaxy A-serie** (nieuw, indicatief €150–220) — veelgebruikt merk met streng accubeheer; belangrijk om te testen.
- 1× **Google Pixel** (refurbished, bijv. Pixel 7a/8a, indicatief €150–250) — referentiegedrag van Android zonder fabrikantaanpassingen.

Let op het budget: twee toestellen (± €300–470) plus LoRa (± €160–205) kan boven de €500 uitkomen. Alternatief: één nieuw Android-toestel nu,
een tweede (of goedkoop tweedehands) later. Prijzen niet live gecontroleerd.

## 2. Ontwikkelomgeving
| Item | Nodig voor | Kosten |
|---|---|---|
| ~~Mac met Xcode~~ | vervangen door cloudbouw (GitHub Actions macOS) + TestFlight | €0 binnen gratis Actions-minuten |
| Apple ID (gratis) | installeren op eigen iPhones; app verloopt na 7 dagen | €0 |
| Apple Developer Program | TestFlight, meer testers, geen 7-dagenlimiet | **aanwezig** (account opdrachtgever) |
| Android | APK direct installeren ("onbekende bronnen") | €0 |

## 3. LoRa-hardware (Milestone 4) — voorstel
| # | Apparaat | Waarom | Indicatief |
|---|---|---|---|
| 2× | **Seeed SenseCAP T1000-E** (nRF52840 + LR1110) | Meshtastic-ondersteund, ingebouwde accu, behuizing, zuinig, kant-en-klaar | 2 × €40 = €80 |
| 1× | **LilyGO T-Beam Supreme** (ESP32-S3 met PSRAM, SX1262) | Enige categorie waarop de Meshtastic Store & Forward-module draait → kunnen we die toetsen | €50 |
| optioneel 1× | Heltec Mesh Node T114 (nRF52840 + SX1262) of RAK WisBlock (RAK4631) | goedkoop/modulair alternatief, afwijkende chipset voor vergelijking | €30–45 |
| — | 868 MHz-antennes, USB-C-kabels, 18650-accu, behuizing | | €30 |

**Subtotaal LoRa: ± €160 (zonder optie) tot ± €205 (met optie).**
Alle apparaten moeten in de **EU868-variant** besteld worden en in Meshtastic op regio `EU_868` worden ingesteld.

## 4. Totaalraming
| Scenario | Kosten |
|---|---|
| Alle telefoons aanwezig, Mac aanwezig, geen Apple-betaalaccount | **± €160–205** |
| + 2 tweedehands Android-toestellen | ± €320–500 |
| + Apple Developer Program | + €99/jaar |

## 5. Regelgeving LoRa in Nederland (te verifiëren vóór eerste uitzending)
- Vergunningvrij gebruik volgens EU-besluit 2006/771/EG (met wijzigingen) en de Nederlandse regeling voor vergunningvrij gebruik; toezicht door de Rijksinspectie Digitale Infrastructuur (RDI).
- Meshtastic `EU_868` gebruikt standaard sub-band P (869,4–869,65 MHz): **max. 500 mW (27 dBm) ERP, max. 10% zendtijd** [bron: TTN regional limitations, ETSI EN 300 220].
- Praktisch: zendvermogen niet boven de standaard van de firmware zetten, geen versterkers, antennewinst meetellen, eigen privékanaal met eigen sleutel, lage hoplimiet.
- Ik verifieer de actuele Nederlandse regeling (RDI) en de standaardinstellingen van de gebruikte firmwareversie vóór Milestone 4.

## 6. Veiligheid bij tests
Voertuigtests (Testgroep E) uitsluitend op afgesloten terrein, met aparte bestuurder; niemand bedient een telefoon tijdens het rijden.
