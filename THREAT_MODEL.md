# FORDOS PoC — Dreigingsmodel

Scope: de PoC-apps, het BLE-protocol, de toekomstige LoRa-koppeling en lokale opslag. Methode: STRIDE per aanvaller.
Niet in scope voor de PoC: staatsactoren met fysieke toegang tot ontgrendelde toestellen, supply-chain van besturingssystemen.

## Aanvallers
| ID | Aanvaller | Vermogen |
|---|---|---|
| A1 | Passieve afluisteraar binnen radiobereik | ontvangt alle BLE/LoRa-pakketten |
| A2 | Buitenstaander met eigen toestel | zendt, verbindt, maar kent de netwerksleutel niet |
| A3 | Deelnemer (kent netwerksleutel) die kwaadwillend is | gedraagt zich als relais of afzender |
| A4 | Overbelaster | stuurt veel berichten/verbindingen |
| A5 | Dief van een toestel | fysieke toegang, mogelijk vergrendeld |
| A6 | Volger | wil personen herkennen/volgen via radiosignalen |

## Dreigingen en maatregelen
| # | Dreiging (STRIDE) | Aanvaller | Maatregel | Restrisico |
|---|---|---|---|---|
| T1 | Inhoud meelezen (I) | A1, A3 | M1: alleen fictieve tekst. M3: HPKE E2E | M1 hoog (bewust), M3 laag |
| T2 | Deelnemen zonder toestemming (S) | A2 | HMAC-handshake met nonces | laag; sleutellek → middel |
| T3 | Zich voordoen als ander (S) | A3 | M3: handtekening + QR-verificatie | M1 hoog, M3 laag |
| T4 | Bericht wijzigen (T) | A3 | ID-hash, M3 AEAD+AAD | laag |
| T5 | Replay bericht/handshake (T) | A1, A3 | ID-deduplicatie tot vervaltijd, nonces | laag |
| T6 | Valse ontvangstbevestiging (S/R) | A3 | M3: commitment H(r) | M1 middel, M3 laag |
| T7 | Wachtrij vullen / spam (D) | A3, A4 | limieten per afzender, sessie, opslag; prioriteiten; TTL-maximum | middel: vervalste afzenders omzeilen per-afzender-limiet tot M3 |
| T8 | Eindeloze verspreiding / lussen (D) | A3 | hoplimiet, dedup, max. 6 relais, receipt-purge | laag |
| T9 | Geheugen uitputten via fragmenten (D) | A2 | herassemblagelimieten; vóór AUTH alleen handshake | laag |
| T10 | Accu leegtrekken via verbindingen (D) | A2, A4 | max. 3 uitgaande verbindingen, cooldown 20 s | middel (inkomend niet begrensd in M1) |
| T11 | FORDOS-gebruikers herkennen/volgen (I) | A6 | geen naam/ID in advertentie; BLE-adres roteert (OS) | **middel**: vaste service-UUID verraadt "hier is een FORDOS-toestel"; NodeId zichtbaar voor deelnemers |
| T12 | Verkeersanalyse (wie praat met wie) (I) | A1, A3 | sealed sender (M3) | middel: bestemming en timing blijven zichtbaar |
| T13 | Gegevens op gestolen toestel (I) | A5 | OS-versleuteling; M3 eigen versleuteling met Keystore/Keychain | laag–middel |
| T14 | Onbedoelde koppeling met openbare Meshtastic-netwerken (I/D) | — | eigen kanaal + PSK, PRIVATE_APP-poort, lage hoplimiet, alleen testapparaten | middel tot M4-configuratie is getest |
| T15 | AI verstuurt zelfstandig berichten / noodoproepen (E) | — | AI heeft geen toegang tot verzendfunctie; altijd bevestiging; geen noodoproep-functie | laag |
| T16 | Vervalste klok (verlopen berichten nieuw leven inblazen) (T) | A3 | tijden binnen ondertekende bundel (M3), max. 1 u klokafwijking | middel tot M3 |

## Open punten voor de security review
1. P-256 in hardware vs. X25519 in software (ADR-0005).
2. Forward secrecy voor langlevende wachtrijen.
3. Rotatie of verbergen van de service-UUID (bijv. dagelijks afgeleid van de netwerksleutel) — afweging tegen iOS-achtergrondscan, die een vaste UUID vereist.
4. Begrenzing van inkomende verbindingen per tijdseenheid.
