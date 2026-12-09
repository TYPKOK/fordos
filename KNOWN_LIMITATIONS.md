# FORDOS PoC — Bekende beperkingen

## Platform (niet op te lossen met toegestane middelen)
1. **iOS-advertentie op de achtergrond** komt in Apple's "overflow area": alleen iPhones die expliciet naar de FORDOS-service-UUID scannen vinden hem; Android niet. Een iPhone op de achtergrond moet dus zelf de verbinding starten.
2. **iOS-scannen op de achtergrond** is trager en meldt een apparaat niet herhaaldelijk; korte ontmoetingen worden daardoor waarschijnlijk vaker gemist.
3. **Geforceerd afsluiten** (wegvegen) stopt FORDOS op beide platformen tot de gebruiker de app opent. iOS herstart de app dan ook niet via state restoration.
4. **Na herstart van de telefoon** draait FORDOS niet tot de app geopend is (Android: automatisch starten bij opstarten is mogelijk, nog niet gebouwd; iOS: te verifiëren).
5. **Android vereist een zichtbare melding** (voorgronddienst) voor betrouwbare achtergrondwerking. Sommige fabrikanten beëindigen apps toch; de gebruiker moet accu-optimalisatie voor FORDOS uitzetten.
6. **Android-scans** worden na 30 minuten afgezwakt (opgelost met herstart elke 25 min) en zijn begrensd tot 5 starts per 30 s.
7. **Bluetooth LE Coded PHY (langere afstand)** is niet beschikbaar op iOS → niet bruikbaar voor gemengde netwerken.
8. **Formeel Bluetooth Mesh** is ongeschikt voor telefoons en store-and-forward (ADR-0002).

## LoRa / Meshtastic
9. Max. ±233 bytes per pakket; EU868 sub-band P max. 10% zendtijd (wettelijk) — weinig capaciteit, vooral voor versleutelde berichten.
10. Meshtastic-relais bewaren geen willekeurige berichten voor offline ontvangers; de Store & Forward-module werkt alleen op ESP32 met PSRAM en voor tekstberichten.
11. Meshtastic is GPL-3.0 (ook de protobuf-definities) — zie LICENSE_REGISTER.md.

## Huidige implementatie (v0.1.0-m1)
12. **Geen end-to-end-versleuteling** (M3). Testberichten zijn leesbaar voor tussenstations en afluisteraars. Alleen fictieve inhoud gebruiken.
13. Vervalste ontvangstbevestigingen zijn mogelijk voor een deelnemer die de netwerksleutel kent (M3 lost op).
14. iOS-app **niet gecompileerd en niet getest**.
15. Android-app **niet op een echt toestel getest**.
16. Opslag als snapshotbestand (geen database); volstaat voor ≤ 500 berichten.
17. Geen limiet op het aantal inkomende verbindingen per tijdseenheid.
18. Ontvanger-ID moet handmatig (of via Mesh Explorer) worden ingevoerd; geen contactenlijst/QR (M3).
19. LoRa Lab en AI Lab zijn plaatsaanduidingen.
20. Testnetwerksleutel staat standaard op een vaste waarde (`FORDOS-TESTNET-2026`); niet geschikt buiten een gecontroleerde test.
