# ADR-0005 — Cryptografie
Status: **geïmplementeerd** (10-12-2026), open voor security review. Afwijking: Android/JVM gebruikt Bouncy Castle i.p.v. Tink (zie SECURITY_MODEL §3).

**Beslissing.** (1) Deelname: PSK + HMAC-SHA256 challenge-response (gebouwd). (2) Berichten: HPKE (RFC 9180) X25519/HKDF-SHA256/ChaCha20-Poly1305 met bundelkop als AAD; Ed25519-handtekening binnen de ciphertext; sealed sender. (3) Bevestigingen met commitment H(r). Bibliotheken: CryptoKit (iOS 17+ voor HPKE), Tink (Android).
**Open alternatief.** P-256 volledig in Secure Enclave/StrongBox (hardware-gebonden sleutels), met HPKE DHKEM(P-256). Voordeel: sleutels niet exporteerbaar. Nadeel: HPKE-ontsleuteling met hardware-sleutel vereist eigen samenstelling van de KEM-stap via platform-ECDH — meer risico op fouten.
**Bekend tekort.** Geen forward secrecy voor opgeslagen berichten.
