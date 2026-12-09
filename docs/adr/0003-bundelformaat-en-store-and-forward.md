# ADR-0003 — Bundelformaat en store-and-forward-regels
Status: aangenomen

**Beslissing.** Compacte binaire bundel (31-byte kop) naar het model van RFC 9171 (bundel, levensduur, hops), maar niet RFC 9171 zelf (CBOR-overhead en complexiteit te groot voor LoRa/korte ontmoetingen). ID = afgekapte SHA-256 over de onveranderlijke bundel; hop-aantal apart.
Epidemische verspreiding met grenzen: max. 6 relais per bericht ("spray"), hoplimiet, TTL ≤ 7 dagen, opslaglimiet met prioriteitsverdringing, spam-limiet per afzender, relais wist kopie bij bevestiging.
**Gevolgen.** Zelfde bundel over BLE en LoRa; aflevering alleen "bevestigd" na eind-tot-eind-receipt; parameters in `MeshConfig` voor experimenten.
