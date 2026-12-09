# ADR-0008 — Locatie van FORDIS in deze repository
Status: vervangen — verhuisd (9-12-2026)

**Context.** De sessie is gestart in de repository `vastgoedbeheer` (ander project) op branch `claude/fordis-poc-feasibility-ytthaw`.
**Beslissing.** Alles staat in de map `fordis/`, los van het vastgoedproject, zodat niets in elkaar grijpt. Aanbeveling: een eigen (privé) repository `fordis-poc`; verhuizen kan met behoud van geschiedenis zodra de opdrachtgever dat wil.

**Uitvoering (9-12-2026).** Op verzoek van de opdrachtgever verhuisd naar de privérepository `fordis-poc` met behoud van de commitgeschiedenis (`git subtree split`). In `vastgoedbeheer` blijft alleen een verwijzing.
