# ADR-0007 — Lokale AI-runtimes en modellen
Status: voorgesteld (M6)

**Beslissing.** Android: LiteRT-LM + Gemma 4 E2B (Apache-2.0). iOS: Apple Foundation Models waar beschikbaar, plus LiteRT-LM (Swift) of llama.cpp met hetzelfde of een vergelijkbaar model voor eerlijke vergelijking en oudere toestellen. Ter vergelijking Qwen3 0,6B/1,7B via llama.cpp.
Berekeningen en veiligheidsregels deterministisch; RAG met SQLite FTS5; AI-module zonder netwerkcode; communicatie volledig onafhankelijk van AI.
