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

## Huidige implementatie (v0.2.0-m3)
12. End-to-end-versleuteling is gebouwd (M3), maar **zonder onafhankelijke security review** en **nog niet op hardware getest**. Alleen fictieve inhoud gebruiken.
13. **Geen forward secrecy:** lekt later een geheime sleutel, dan zijn eerder opgevangen berichten voor die ontvanger leesbaar.
13a. **NodeId is 64 bit** (eerste 8 bytes van een hash). Een aanvaller met veel rekenkracht (~2⁶⁴ pogingen) kan in theorie een sleutel maken met dezelfde NodeId. Voor een PoC aanvaardbaar; voor productie langer ID of volledige sleutelvergelijking.
13b. **Geen QR-verificatie van contacten:** sleutels worden bij een ontmoeting of via andere toestellen geleerd (vertrouwen bij eerste gebruik). Een kwaadwillend toestel kan zich niet als een ander voordoen, maar wie "Pietje" is, blijft voor de gebruiker een ID.
13c. Versturen kan alleen naar een toestel waarvan de sleutel bekend is (zelf ontmoet of via een ander toestel doorgegeven).
13d. **Update naar M3 = nieuw apparaat-ID** en oude berichten/wachtrij vervallen (formaat v2 is niet compatibel met v1). Alle toestellen moeten tegelijk bijwerken.
13e. Eigen verzonden/ontvangen teksten staan leesbaar in de app-opslag (alleen beschermd door de bestandsversleuteling van het toestel).
14. iOS-app compileert in CI en werkt op 2 iPhones (M1); de M3-versie is nog niet op een iPhone getest.
15. Android-app **niet op een echt toestel getest**.
16. Opslag als snapshotbestand (geen database); volstaat voor ≤ 500 berichten.
17. Geen limiet op het aantal inkomende verbindingen per tijdseenheid.
18. Ontvanger kiezen gaat via apparaat-ID's; nog geen namen of QR-contacten.
19. LoRa Lab en AI Lab zijn plaatsaanduidingen.
20. Testnetwerksleutel staat standaard op een vaste waarde (`FORDOS-TESTNET-2026`); niet geschikt buiten een gecontroleerde test.
