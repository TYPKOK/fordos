# ADR-0004 — Bloom-filter voor inventarisvergelijking
Status: aangenomen

**Context.** Bij korte ontmoetingen telt elke rondgang. Een lijst van ID's kost 16 bytes per bericht en een extra vraag-antwoordronde.
**Beslissing.** Elk apparaat stuurt één Bloom-filter (1% vals-positief, ±1,2 byte per bekend ID, nieuwe seed per sessie). De ander stuurt direct wat niet in het filter staat.
**Correctie (9-12-2026, gevonden door CI).** Bundels waarvan de peer zelf de bestemming is, worden altijd aangeboden, ongeacht het filter; anders kon een vals positief een directe aflevering of bevestiging tegenhouden.

**Afweging.** Een vals positief betekent dat een bericht in díe ontmoeting wordt overgeslagen; door de wisselende seed niet structureel. Alternatieven (ID-lijsten, IBLT/set-reconciliatie) kunnen later voor grote voorraden.
