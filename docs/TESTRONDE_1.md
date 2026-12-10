# Testronde 1 — drie iPhones (checklist voor de mobiel)

Voorbereiding (alle drie de toestellen):
- App bijgewerkt (TestFlight; versie staat op het Dashboard vanaf build 14).
- Dashboard → **Start Mesh Test Mode**. **Doorgeefstation (relais) toestaan** aan.
- Alleen fictieve teksten ("test 1", "proef B-C" …).
- Na elke test: noteer **gelukt ja/nee + ongeveer hoeveel seconden**. Bij twijfel: logboek van alle betrokken toestellen exporteren (More → Diagnose → Exporteer JSON).

## Test 1 — Doorgeven via een tussenstation (A → B → C)
Doel: A bereikt C **zonder** directe verbinding, via B.
1. Leg A en C even bij elkaar en stuur één bericht A→C (zodat A het ID van C kent). Leg B daarbij weg (andere kamer) of zet daar de testmodus even uit.
2. Breng C **buiten bereik** van A: andere verdieping of ander huis, ±30–50 m met muren ertussen. Controle: stuur A→C; het bericht moet op A blijven staan als *Lokaal opgeslagen*.
3. Zet B (testmodus aan) naast A. Wacht tot het bericht op A verandert in **Overgedragen aan relais**. ⚠️ Dat is nog géén aflevering.
4. Loop met B naar C. Op C moet het bericht verschijnen onder **Ontvangen**.
5. Loop met B terug naar A. Op A moet de status **Ontvangen door eindontvanger** worden (de ontvangstbevestiging is via B teruggereisd).

## Test 2 — Bewaren en later doorgeven, met herstart van B
Als test 1, maar sluit bij stap 4 eerst de app op B (omhoog vegen), wacht 2 minuten, open de app weer en loop dan pas naar C.
Verwachting: het bericht is na de herstart nog op B aanwezig en komt bij C aan.

## Test 3 — Achtergrond (de grootste onzekerheid)
A en B naast elkaar. Steeds **A stuurt naar B**, en wacht maximaal 2 minuten:
| # | Toestand B | Toestand A | Resultaat |
|---|---|---|---|
| 3a | app open | app open | |
| 3b | andere app open (FORDOS op achtergrond) | app open | |
| 3c | scherm vergrendeld | app open | |
| 3d | app open | scherm vergrendeld | |
| 3e | scherm vergrendeld | scherm vergrendeld | |
Verwachting op basis van Apple-documentatie: 3a werkt; 3b–3d waarschijnlijk, maar trager; **3e werkt waarschijnlijk niet** (twee iPhones die allebei op de achtergrond staan, vinden elkaar slecht). Dat is precies wat we willen meten.

## Niet in deze ronde
Android, LoRa, versleuteling van berichtinhoud (komt in M3).
