# FORDOS PoC — Beveiligingsmodel

> **Niet productiegeschikt.** Geen onafhankelijke beveiligingsreview uitgevoerd. Alleen fictieve gegevens gebruiken.
> Status (10-12-2026): §2 (netwerkdeelname), integriteits-/limietcontroles én **M3: identiteit, end-to-end-versleuteling, sealed sender en onvervalsbare bevestigingen zijn gebouwd** (kern + iOS + Android) en getest in simulatie en tegen officiële testvectoren. **Nog niet gebouwd:** QR-contactverificatie (§7), versleutelde opslag van eigen berichten met een Keychain-/Keystore-sleutel (§8). Nog niet op hardware getest met versleuteling.

## 1. Doelen
- Privéberichten alleen leesbaar voor de eindontvanger; tussenstations zien alleen wat nodig is om door te geven.
- Authenticiteit en integriteit van berichten en ontvangstbevestigingen.
- Bescherming tegen replay, impersonatie, manipulatie en overbelasting.
- Alleen expliciet toegestane deelnemers in het testnetwerk.
- **Geen eigen cryptografische algoritmen**: alleen gestandaardiseerde constructies uit platformbibliotheken.

## 2. Deelname aan het testnetwerk (gebouwd)
- Gedeelde testnetwerksleutel (PSK), per installatie instelbaar. Handshake: beide kanten bewijzen kennis van de sleutel via
  HMAC-SHA256 over **beide** verse nonces en beide ID's → een opgenomen handshake kan niet worden hergebruikt [S: `replayedHandshakeRejected`].
- Beperking: wie de sleutel kent, kan deelnemen. Dit is *lidmaatschap*, geen *identiteit*.
- **M3 (gebouwd):** na AUTH stuurt elk toestel een KEYS-frame met zijn sleutels én een handtekening over beide sessie-nonces
  (bewijs van bezit van de geheime sleutel). Pas daarna worden bundels uitgewisseld. Zich voordoen als een ander toestel vereist
  dus diens geheime sleutel [S: `keysFrameWithoutProofOfPossessionRejected`].

## 3. Identiteit en sleutels (M3)
| Onderdeel | Keuze | Bibliotheek |
|---|---|---|
| Ondertekening | Ed25519 | iOS CryptoKit `Curve25519.Signing`; Android/JVM **BouncyCastle** |
| Sleutelovereenkomst | X25519 | CryptoKit `Curve25519.KeyAgreement`; BouncyCastle |
| NodeId | eerste 8 bytes SHA-256(Ed25519-publieke sleutel) | — |
| Opslag privésleutels | iOS Keychain (`AfterFirstUnlockThisDeviceOnly`, niet in back-up); Android: AES-GCM met een niet-exporteerbare sleutel in de Android Keystore | platform |

**Afwijking van ADR-0005:** op Android/JVM BouncyCastle in plaats van Tink. Reden: Tink's openbare HPKE-API ondersteunt geen AAD
(alleen `contextInfo`), en één bibliotheek voor JVM-tests én Android houdt de gedeelde kern eenvoudig. Juistheid aangetoond met
RFC 9180 (bijlage A.2.1) en RFC 8032 (TEST 1) [S: `CryptoVectorTest`]; samenwerking met CryptoKit in CI (`scripts/crypto-interop.swift`).

**Sleutels leren (gebouwd):** bij elke ontmoeting worden het eigen sleutelrecord en tot 20 recent geziene contacten gedeeld.
Records zijn zelfondertekend en de NodeId volgt uit de sleutel, dus een tussenstation kan geen andere sleutel onder een bekende
NodeId schuiven (behalve met een 64-bit-botsing, zie THREAT_MODEL). Contacten zijn "zelf ontmoet" of "via anderen".

Waarom niet direct in Secure Enclave/StrongBox? Die ondersteunen P-256, geen Curve25519, en HPKE-ontsleuteling vereist de ruwe sleutel in de bibliotheek.
Alternatief (P-256 volledig in hardware) is uitgewerkt in [ADR-0005](docs/adr/0005-cryptografie.md) als open punt voor de security review.

## 4. End-to-end-versleuteling van berichten (M3)
- **HPKE** (RFC 9180), base mode, suite DHKEM(X25519, HKDF-SHA256) / HKDF-SHA256 / ChaCha20-Poly1305.
  Eenmalige versleuteling naar de statische sleutel van de ontvanger — geschikt voor store-and-forward waar geen live handshake mogelijk is.
- **AAD** = de onveranderlijke bundelkop → wie bestemming, vervaltijd of prioriteit wijzigt, breekt de ontsleuteling.
- **Binnenin** (alleen voor ontvanger zichtbaar): afzender-publieke sleutel, Ed25519-handtekening over (ontvanger-ID ‖ hash(kop) ‖ inhoud), inhoud,
  en een willekeurige 16-byte bevestigingssleutel *r*.
- **Sealed sender:** `source` = nul; relais zien de afzender niet [S: `relayCannotReadContentOrSender`].
- Gewijzigde kop of omgeleide bestemming → ontsleuteling faalt, geen bevestiging [S: `tamperedHeaderBreaksDecryption`, `messageForSomeoneElseCannotBeOpened`].
- Overhead ≈ 32 (encapsulatie) + 16 (tag) + 64 (handtekening) + 32 (afzendersleutel) + 16 (*r*) ≈ 160 bytes → past ruim via BLE; voor LoRa is een compact profiel nodig.
- **Geen forward secrecy** in deze opzet: lekt een privésleutel later, dan zijn opgeslagen oude berichten leesbaar. Verbetering (pre-keys/rotatie) na de PoC.

## 5. Onvervalsbare ontvangstbevestigingen (M3)
De afzender plaatst *H(r)* (16 bytes) in de leesbare kop. De ontvanger kan *r* alleen kennen na ontsleutelen en stuurt *r* terug in de RECEIPT.
Iedereen (ook een relais) kan controleren dat H(r) klopt → een relais kan veilig zijn kopie wissen, en een aanvaller kan geen valse "afgeleverd" veroorzaken.
Gebouwd: afzender én relais controleren H(r) [S: `forgedReceiptRejected`].

## 6. Replay, manipulatie, impersonatie
| Dreiging | Maatregel | Status |
|---|---|---|
| Gewijzigd bericht onderweg | ID = hash over inhoud + AEAD met kop als AAD + handtekening | [S] |
| Dubbel/replay van bericht | onthouden van ID's tot vervaltijd; max. TTL 7 d; tijd niet > 1 u in toekomst | [S] |
| Replay van handshake | nonce-gebonden HMAC | [S] |
| Vervalste afzender | handtekening binnen ciphertext [S] ; QR-geverifieerd contact | M3 gebouwd / QR open |
| Beschadigde fragmenten | ID-controle na herassemblage; limieten | [S] |
| Overvolle wachtrij / spam | opslaglimiet met prioriteitsverdringing, 120/uur **per directe buur** (afzender is verborgen), 200 per sessie, max. 6 relais | [S] |

## 7. Contactverificatie en sleutelverlies (M3)
- QR-code met NodeId, publieke sleutels en een vingerafdruk; scannen = "geverifieerd".
- Nieuwe sleutel voor een bekend contact → contact wordt "onbevestigd", verzenden geblokkeerd tot herverificatie (geen stille sleutelwissel).
- Verlies van telefoon: nieuwe identiteit; contacten moeten opnieuw verifiëren. Oude berichten onderweg naar de oude sleutel zijn verloren.

## 8. Opslag op het toestel
- Nu: snapshot in de privé-opslag van de app (Android app-sandbox + bestandsversleuteling van het toestel; iOS Data Protection "tot eerste ontgrendeling").
- Relaisberichten in de wachtrij zijn E2E-versleuteld (gebouwd). **Open:** eigen verzonden/ontvangen teksten staan leesbaar in de
  app-opslag (beschermd door de bestandsversleuteling van het toestel). Versleutelen met een Keychain-/Keystore-sleutel volgt bij M2 (database).

## 9. Wat tussenstations zien (metadata)
| Zichtbaar voor relais | Niet zichtbaar (M3) |
|---|---|
| bestemmings-NodeId, prioriteit, aanmaak- en vervaltijd, hoplimiet en hop-aantal, grootte, tijdstip van ontmoeting, NodeId van de directe buur | inhoud, afzender (sealed sender), handtekening |

Resterende privacyrisico's: zie [THREAT_MODEL.md](THREAT_MODEL.md) — o.a. herkenbaarheid via vaste service-UUID, verkeersanalyse, en de vaste NodeId van de ontvanger.

## 10. Linkniveau
BLE-verbindingen worden niet gekoppeld (*pairing*) — dat vereist gebruikersinteractie per apparaat en past niet bij korte ontmoetingen.
Gevolg: wie Bluetooth afluistert ziet de metadata uit §9, maar sinds M3 niet de inhoud of afzender. Optioneel kan later een Noise-sessie de metadata per link verbergen.
