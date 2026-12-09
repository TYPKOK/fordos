# FORDIS PoC — Beveiligingsmodel

> **Niet productiegeschikt.** Geen onafhankelijke beveiligingsreview uitgevoerd. Alleen fictieve gegevens gebruiken.
> Status: §2 (netwerkdeelname) en de integriteits-/limietcontroles zijn **gebouwd**; end-to-end-versleuteling (§3–§6) is **ontwerp voor Milestone 3**.

## 1. Doelen
- Privéberichten alleen leesbaar voor de eindontvanger; tussenstations zien alleen wat nodig is om door te geven.
- Authenticiteit en integriteit van berichten en ontvangstbevestigingen.
- Bescherming tegen replay, impersonatie, manipulatie en overbelasting.
- Alleen expliciet toegestane deelnemers in het testnetwerk.
- **Geen eigen cryptografische algoritmen**: alleen gestandaardiseerde constructies uit platformbibliotheken.

## 2. Deelname aan het testnetwerk (gebouwd)
- Gedeelde testnetwerksleutel (PSK), per installatie instelbaar. Handshake: beide kanten bewijzen kennis van de sleutel via
  HMAC-SHA256 over **beide** verse nonces en beide ID's → een opgenomen handshake kan niet worden hergebruikt [S: `replayedHandshakeRejected`].
- Beperking: wie de sleutel kent, kan deelnemen en zich als willekeurige NodeId voordoen. Dit is *lidmaatschap*, geen *identiteit*. M3 voegt identiteit toe.

## 3. Identiteit en sleutels (M3)
| Onderdeel | Keuze | Bibliotheek |
|---|---|---|
| Ondertekening | Ed25519 | iOS CryptoKit `Curve25519.Signing`; Android Tink / platform (API 33+) |
| Sleutelovereenkomst | X25519 | CryptoKit `Curve25519.KeyAgreement`; Tink |
| NodeId | eerste 8 bytes SHA-256(Ed25519-publieke sleutel) | — |
| Opslag privésleutels | iOS Keychain (`AfterFirstUnlockThisDeviceOnly`); Android: versleuteld met een niet-exporteerbare AES-sleutel in Android Keystore (StrongBox waar beschikbaar) | platform |

Waarom niet direct in Secure Enclave/StrongBox? Die ondersteunen P-256, geen Curve25519, en HPKE-ontsleuteling vereist de ruwe sleutel in de bibliotheek.
Alternatief (P-256 volledig in hardware) is uitgewerkt in [ADR-0005](docs/adr/0005-cryptografie.md) als open punt voor de security review.

## 4. End-to-end-versleuteling van berichten (M3)
- **HPKE** (RFC 9180), base mode, suite DHKEM(X25519, HKDF-SHA256) / HKDF-SHA256 / ChaCha20-Poly1305.
  Eenmalige versleuteling naar de statische sleutel van de ontvanger — geschikt voor store-and-forward waar geen live handshake mogelijk is.
- **AAD** = de onveranderlijke bundelkop → wie bestemming, vervaltijd of prioriteit wijzigt, breekt de ontsleuteling.
- **Binnenin** (alleen voor ontvanger zichtbaar): afzender-publieke sleutel, Ed25519-handtekening over (ontvanger-ID ‖ hash(kop) ‖ inhoud), inhoud,
  en een willekeurige 16-byte bevestigingssleutel *r*.
- **Sealed sender:** `source` = nul; relais zien de afzender niet.
- Overhead ≈ 32 (encapsulatie) + 16 (tag) + 64 (handtekening) + 32 (afzendersleutel) + 16 (*r*) ≈ 160 bytes → past ruim via BLE; voor LoRa is een compact profiel nodig.
- **Geen forward secrecy** in deze opzet: lekt een privésleutel later, dan zijn opgeslagen oude berichten leesbaar. Verbetering (pre-keys/rotatie) na de PoC.

## 5. Onvervalsbare ontvangstbevestigingen (M3)
De afzender plaatst *H(r)* (16 bytes) in de leesbare kop. De ontvanger kan *r* alleen kennen na ontsleutelen en stuurt *r* terug in de RECEIPT.
Iedereen (ook een relais) kan controleren dat H(r) klopt → een relais kan veilig zijn kopie wissen, en een aanvaller kan geen valse "afgeleverd" veroorzaken.
In M1 is dit nog niet zo: een vervalste RECEIPT met het juiste source-veld wordt geaccepteerd (gedocumenteerd in test `forgedReceiptFromNonDestinationIgnored`).

## 6. Replay, manipulatie, impersonatie
| Dreiging | Maatregel | Status |
|---|---|---|
| Gewijzigd bericht onderweg | ID = hash over inhoud (M1) + AEAD/handtekening (M3) | M1 [S] / M3 |
| Dubbel/replay van bericht | onthouden van ID's tot vervaltijd; max. TTL 7 d; tijd niet > 1 u in toekomst | [S] |
| Replay van handshake | nonce-gebonden HMAC | [S] |
| Vervalste afzender | handtekening binnen ciphertext + QR-geverifieerd contact | M3 |
| Beschadigde fragmenten | ID-controle na herassemblage; limieten | [S] |
| Overvolle wachtrij / spam | opslaglimiet met prioriteitsverdringing, 60/uur per afzender, 200 per sessie, max. 6 relais | [S] |

## 7. Contactverificatie en sleutelverlies (M3)
- QR-code met NodeId, publieke sleutels en een vingerafdruk; scannen = "geverifieerd".
- Nieuwe sleutel voor een bekend contact → contact wordt "onbevestigd", verzenden geblokkeerd tot herverificatie (geen stille sleutelwissel).
- Verlies van telefoon: nieuwe identiteit; contacten moeten opnieuw verifiëren. Oude berichten onderweg naar de oude sleutel zijn verloren.

## 8. Opslag op het toestel
- Nu: snapshot in de privé-opslag van de app (Android app-sandbox + bestandsversleuteling van het toestel; iOS Data Protection "tot eerste ontgrendeling").
- M3: wachtrij versleuteld met een Keystore/Keychain-sleutel. Relaisberichten zijn dan al E2E-versleuteld.

## 9. Wat tussenstations zien (metadata)
| Zichtbaar voor relais | Niet zichtbaar (M3) |
|---|---|
| bestemmings-NodeId, prioriteit, aanmaak- en vervaltijd, hoplimiet en hop-aantal, grootte, tijdstip van ontmoeting, NodeId van de directe buur | inhoud, afzender (sealed sender), handtekening |

Resterende privacyrisico's: zie [THREAT_MODEL.md](THREAT_MODEL.md) — o.a. herkenbaarheid via vaste service-UUID, verkeersanalyse, en de vaste NodeId van de ontvanger.

## 10. Linkniveau
BLE-verbindingen worden niet gekoppeld (*pairing*) — dat vereist gebruikersinteractie per apparaat en past niet bij korte ontmoetingen.
Gevolg: **in M1 zijn testberichten afluisterbaar**. Na M3 is de inhoud E2E-versleuteld; optioneel kan later een Noise-sessie de metadata per link verbergen.
