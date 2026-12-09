# ADR-0006 — LoRa via Meshtastic Client API
Status: voorgesteld (M4); licentiebesluit open

**Beslissing.** Bestaande Meshtastic-hardware en -firmware ongewijzigd; telefoon koppelt via de gedocumenteerde BLE Client API (ToRadio/FromRadio/FromNum); FORDOS-bundels als payload op PRIVATE_APP; eigen privékanaal. Store-and-forward voor offline ontvangers blijft op de telefoons.
**Licentie.** Meshtastic-protobufs zijn GPL-3.0. Voor de PoC (niet verspreid buiten testers) acceptabel. Voor een gesloten commercieel product: opties (a) LoRa-adapter als aparte GPL-app/-module, (b) MeshCore (MIT, te verifiëren), (c) juridisch advies over implementatie op basis van documentatie, (d) eigen firmware.
