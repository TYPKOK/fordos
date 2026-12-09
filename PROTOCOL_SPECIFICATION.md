# FORDIS-protocol v1 — Specificatie

Status: **v1 geïmplementeerd** in `shared/src/commonMain/kotlin/nl/fordis/core/`. Alle getallen big-endian.
Wijzigingen aan dit document en aan de code gaan samen; de tests in `shared/src/commonTest` zijn normatief.

## 1. Lagen
```
Toepassing (berichten, bevestigingen)
  └─ Bundel (transport-onafhankelijk, onveranderlijk, ID = hash)      §2
      └─ Frame (sessieprotocol per ontmoeting)                         §4
          └─ Fragment (past in BLE-ATT-MTU of LoRa-pakket)             §5
              └─ Transport: BLE GATT (§3) · LoRa/Meshtastic (§8, M4)
```

## 2. Bundel
| Veld | Grootte | Betekenis |
|---|---|---|
| version | u8 | 1 |
| kind | u8 | 0 = DATA, 1 = RECEIPT |
| flags | u8 | bit0 ENCRYPTED, bit1 SEALED_SENDER (source = nul), bit7 TEST |
| priority | u8 | 0 HIGH, 1 NORMAL, 2 LOW |
| createdAt | u32 | Unix-seconden |
| expiresAt | u32 | Unix-seconden |
| hopLimit | u8 | max. aantal hops |
| destination | 8 B | NodeId ontvanger; `FF…FF` = broadcast |
| source | 8 B | NodeId afzender (nul bij sealed sender, vanaf M3) |
| payloadLen | u16 | ≤ 16 384 (configuratie: 4 096) |
| payload | n | tekst (M1, alleen testinhoud) of ciphertext (M3) |

- Kop = 31 bytes. **MessageId** = eerste 16 bytes van SHA-256 over de volledige gecodeerde bundel.
- Het **hop-aantal** is veranderlijk en zit daarom níet in de bundel maar in het BUNDLE-frame.
- **RECEIPT**: `destination` = oorspronkelijke afzender, `payload[0..16]` = MessageId van het bevestigde bericht.

### Afleverstatussen (alleen bij afzender)
`Aangemaakt → Lokaal opgeslagen → Overgedragen aan relais → Ontvangen door eindontvanger` of `→ Verlopen`.
"Ontvangen door eindontvanger" uitsluitend na een RECEIPT met `source == destination` van het origineel
(M3: bovendien cryptografisch bewezen, zie SECURITY_MODEL.md §5).

## 3. Bluetooth LE GATT-profiel
Service `F0D10001-0B5E-4A6C-9E7A-3C1D2B4F5A60` (primary). Alleen deze UUID wordt geadverteerd; geen naam of ID.

| Characteristic | UUID-prefix | Eigenschappen | Inhoud |
|---|---|---|---|
| PROTOCOL_INFO | `F0D10002-…` | read | version u8, NodeId 8 B, capabilities u8, platform u8 (1 iOS, 2 Android) |
| HANDSHAKE | `F0D10003-…` | write, notify | fragmenten van HELLO / AUTH / CLOSE |
| INVENTORY | `F0D10004-…` | write, notify | fragmenten van INVENTORY |
| DATA | `F0D10005-…` | write, notify | fragmenten van BUNDLE |
| ACK | `F0D10006-…` | write, notify | fragmenten van BUNDLE_ACK / DONE |
| STATUS | `F0D10007-…` | read | (diagnostiek) aantal opgeslagen/relais, relais aan/uit |

Gebruik: de **central** schrijft (write *with response* = natuurlijke flow control), de **peripheral** antwoordt via notify
(Android: wachten op `onNotificationSent`; iOS: `peripheralManagerIsReady`). De central abonneert in de volgorde
DATA, ACK, INVENTORY, HANDSHAKE; het laatste abonnement is voor de peripheral het startsein. Fragmentgrootte = ATT-MTU − 3
(Android vraagt MTU 517; iOS onderhandelt zelf).

## 4. Frames (sessie per ontmoeting)
| Type | Naam | Inhoud |
|---|---|---|
| 0x01 | HELLO | version u8, NodeId 8 B, nonce 16 B, capabilities u8 |
| 0x02 | AUTH | mac 16 B = HMAC-SHA256(netwerksleutel, "FORDIS-AUTH-v1" ‖ eigenId ‖ peerId ‖ eigenNonce ‖ peerNonce)[0..16] |
| 0x03 | INVENTORY | Bloom: m u16, k u8, seed u32, bits ⌈m/8⌉ |
| 0x04 | BUNDLE | hopCount u8, MessageId 16 B, bundel |
| 0x05 | BUNDLE_ACK | MessageId 16 B, resultaat u8 (§6) |
| 0x06 | DONE | aantal aangeboden u16 |
| 0x07 | CLOSE | reden u8 |

**Verloop:** beide zenden HELLO → elk antwoordt met AUTH over beide nonces (replay van een oude handshake faalt) →
na geldige AUTH: INVENTORY → elk zendt bundels die niet in het filter van de ander staan, in volgorde
(bestemming = peer) › prioriteit › leeftijd, met maximaal 4 onbevestigd → DONE ⇄ DONE.
Vóór geldige AUTH worden alleen HELLO/AUTH/CLOSE geaccepteerd. Ontvangt een eindontvanger een bericht, dan
wordt de RECEIPT nog in dezelfde ontmoeting aangeboden.

**Dubbele verbindingen:** maken A en B tegelijk verbinding (beide central), dan blijft na AUTH alleen de sessie
waarin het apparaat met de laagste NodeId central is; de andere krijgt CLOSE(DUPLICATE_SESSION).

## 5. Fragmentatie
Kop 6 bytes: `transferId u16 | index u16 | count u16`, dan data. Per kanaal een eigen herassemblage met limieten:
max. 64 KiB per overdracht, 8 gelijktijdig, 30 s time-out, max. 1 024 fragmenten. Dubbele fragmenten worden genegeerd;
tegenstrijdige of ongeldige fragmenten verworpen. Beschadigde inhoud wordt ontdekt doordat de ontvanger de MessageId herberekent.

## 6. Acceptatieregels (resultaatcodes BUNDLE_ACK)
| Code | Naam | Regel |
|---|---|---|
| 0 | ACCEPTED_FOR_ME | bestemming = dit apparaat |
| 1 | ACCEPTED_RELAY | opgeslagen om door te geven |
| 2 | DUPLICATE | ID al eerder gezien (deduplicatie, ook na aflevering) |
| 3 | EXPIRED | expiresAt ≤ nu |
| 4 | HOP_LIMIT | hopCount ≥ hopLimit (of buiten 1..hopLimit) |
| 5 | STORE_FULL | geen ruimte, ook niet na verdringen van gelijk/lager geprioriteerde relaisberichten |
| 6 | RATE_LIMITED | > 60 relaisberichten/uur van één afzender, of > 200 per sessie |
| 7 | INVALID | ID klopt niet, ongeldig formaat, createdAt > 1 u in de toekomst |
| 8 | TTL_TOO_LONG | expiresAt − createdAt > 7 dagen |
| 9 | NOT_RELAYING | relaisfunctie uitgeschakeld door gebruiker |

Verder: een bericht wordt aan maximaal **6 verschillende relais** gegeven (daarna alleen nog rechtstreeks aan de bestemming);
een relais verwijdert zijn kopie zodra de bijbehorende RECEIPT passeert. Alle limieten staan in `MeshConfig`.

## 7. Versiebeheer
`version` in bundel en HELLO. Ongelijke HELLO-versie → CLOSE(VERSION_MISMATCH). Nieuwe velden alleen via een nieuwe versie.

## 8. LoRa-profiel (ontwerp, Milestone 4–5)
- Transport: Meshtastic `ToRadio`/`FromRadio` over de Meshtastic-BLE-service; FORDIS-data als `Data.payload` op poort PRIVATE_APP (256), te verifiëren tegen `portnums.proto`.
- Geen sessie/inventaris over de radio (te duur): alleen BUNDLE-fragmenten als broadcast of naar een LoRa-node, met eigen 4-byte fragmentkop.
- Compacte bundelkop (v2-kandidaat): 4-byte bestemmings-hash, 16-bit relatieve tijden; doel ≤ 200 bytes per versleuteld kort bericht.
- Zendtijdbudget per apparaat afgedwongen in software (≤ 10% per uur, standaard veel lager), alleen HIGH/NORMAL over LoRa.

## 9. Testvectoren
`shared/src/commonTest/kotlin/nl/fordis/core/CodecTest.kt` (rondreizen, SHA-256-vector). Een JSON-bestand met vaste vectoren voor
externe implementaties volgt in M2 (`testdata/vectors.json`).
