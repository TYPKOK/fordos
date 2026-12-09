# Voorstel lokale AI-modellen en runtimes (Milestone 6)

> Geen van de onderstaande prestaties is door ons gemeten. Getallen uit bronnen worden in Testgroep H geverifieerd.

## 1. Runtimes
| Runtime | Licentie | Android | iOS | Opmerking |
|---|---|---|---|---|
| **Google LiteRT-LM** | Apache-2.0 | ✅ Kotlin-API stabiel; CPU/GPU/NPU | ✅ Swift-API (open source sinds mei 2026; was "early preview") | Google meldt ±52 tok/s (Android GPU) en ±56 tok/s (iOS Metal) voor Gemma 4 E2B op topmodellen [bron: Google Developers Blog, mei 2026] |
| **llama.cpp** | MIT | ✅ (NDK) | ✅ (Metal) | Breedste modelkeuze (GGUF), bewezen; integratie via C-API |
| **Apple Foundation Models** | Apple SDK | — | ✅ iOS 26+, alleen Apple Intelligence-toestellen | Geen modelbestand nodig, gratis inferentie, offline; Nederlandse ondersteuning en toestellijst te verifiëren |

## 2. Modellen (commercieel bruikbaar)
| Model | Parameters | Licentie | Rol in de test |
|---|---|---|---|
| **Gemma 4 E2B** | ~2B effectief | Apache-2.0 | **Hoofdkandidaat** beide platformen (LiteRT-LM) |
| Gemma 4 E4B | ~4B effectief | Apache-2.0 | Bovengrens kwaliteit op toestellen met ≥ 8 GB RAM |
| **Qwen3-1.7B** (Q4/Q8 GGUF) | 1,7B | Apache-2.0 | Vergelijking via llama.cpp; meertalig |
| Qwen3-0.6B | 0,6B | Apache-2.0 | Oudere/lichte toestellen |
| Apple on-device model | ~3B (Apple) | Apple-voorwaarden | iPhone 15 Pro en nieuwer |

Quantisatie: start met int4 (LiteRT-LM) en Q4_K_M / Q8_0 (GGUF); vergelijk kwaliteit vs. geheugen.

## 3. Meetpunten (Testgroep H)
Modelgrootte op schijf · piekgeheugen · laadtijd · tijd tot eerste token · tokens/s · **Nederlandse kwaliteit** (vaste set van 50 vragen, handmatig gescoord op juistheid, taal, bronvermelding) ·
accuverbruik per 10 antwoorden · temperatuur (iOS thermal state / Android thermal status) · stabiliteit (100 vragen achter elkaar) · ondersteunde toestellen.

## 4. Ontwerpregels
- **Deterministisch rekenen**: water per persoon, dagen voorraad, energiebudget enz. in geteste functies; het model formuleert alleen het antwoord rond de berekende waarden.
- **Veiligheidsregels vast**: noodnummers en officiële instructies komen uit de kennisbank, nooit uit het model; de AI genereert of verspreidt geen noodoproepen of officiële waarschuwingen.
- **RAG**: SQLite FTS5 (BM25) over een kleine, gecontroleerde kennisbank met bron, versie en datum per document; antwoorden tonen geraadpleegde documenten; bij geen treffer: "kan niet betrouwbaar worden vastgesteld".
- **Lokaal-indicator**: AI-scherm toont runtime, model en "geen netwerk gebruikt"; de AI-module heeft geen netwerktoegang in code (geen HTTP-client in de module).
- **Koppeling met berichten**: AI maakt alleen een concept; verzenden altijd via de normale berichtenknop met expliciete bevestiging.

## 5. Parameters die jij moet aanleveren of goedkeuren
De rekenregels (bijv. liters drinkwater per persoon per dag, aantal dagen voorraad) moeten uit een betrouwbare bron komen (bijv. de Nederlandse overheidscampagne "Denk vooruit").
Ik verzin deze waarden niet; ze worden configureerbaar met bronvermelding.
