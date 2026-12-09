# iOS bouwen zonder Mac: cloudbouw → TestFlight

De iOS-app wordt op een macOS-server van GitHub gebouwd en ondertekend en daarna naar TestFlight gestuurd.
Jij installeert hem via de TestFlight-app op je iPhones. Alles hieronder kan in een webbrowser (bij voorkeur op een computer).

> **Plak nooit sleutels in de chat met Claude.** Ze horen alleen in GitHub-secrets.

## Eenmalig (± 20 minuten)

### 1. Team-ID opzoeken
developer.apple.com → **Account** → **Membership details** → noteer de **Team ID** (10 tekens).

### 2. Bundle-ID registreren
developer.apple.com → **Certificates, Identifiers & Profiles** → **Identifiers** → **+** → *App IDs* → *App* →
- Description: `FORDOS PoC`
- Bundle ID (Explicit): `nl.fordos.poc` — als die al bezet is, kies bijv. `nl.<jouwbedrijf>.fordospoc` en zet die in stap 5 als variabele `BUNDLE_ID`.
- Geen extra *capabilities* nodig (Bluetooth op de achtergrond vereist er geen).

### 3. App aanmaken in App Store Connect
appstoreconnect.apple.com → **Apps** → **+** → *Nieuwe app* → platform iOS, naam bijv. `FORDOS PoC` (moet uniek zijn in de App Store; voeg zo nodig iets toe),
primaire taal Nederlands, bundle-ID uit stap 2, SKU `fordos`. De app wordt **niet** gepubliceerd; alleen TestFlight.

### 4. API-sleutel maken
App Store Connect → **Gebruikers en toegang** → **Integraties** → **App Store Connect API** → *Teamsleutels* → **+**
- Naam `fordos-ci`, toegang **Admin** (nodig om in de cloud certificaten en profielen aan te maken).
- Download het `.p8`-bestand (kan maar één keer!) en noteer **Key ID** en **Issuer ID**.
- Na de PoC kun je deze sleutel intrekken.

### 5. Secrets in GitHub zetten
GitHub → repository `fordos` → **Settings** → **Secrets and variables** → **Actions** → *New repository secret*:

| Naam | Waarde |
|---|---|
| `APPLE_TEAM_ID` | Team ID uit stap 1 |
| `ASC_KEY_ID` | Key ID uit stap 4 |
| `ASC_ISSUER_ID` | Issuer ID uit stap 4 |
| `ASC_KEY_P8` | volledige inhoud van het `.p8`-bestand (open met Kladblok/TextEdit, inclusief `-----BEGIN PRIVATE KEY-----` en `-----END …`) |

Alleen als je in stap 2 een andere bundle-ID koos: tabblad *Variables* → `BUNDLE_ID` = jouw bundle-ID.

## Elke nieuwe testversie
1. GitHub → **Actions** → **testflight** → **Run workflow** (of vraag Claude dit te doen).
2. Na ± 15–25 minuten staat de build in App Store Connect → **TestFlight** (Apple verwerkt hem nog ± 5–15 min).
3. Eerste keer: TestFlight → *Interne tests* → groep aanmaken → jezelf (en andere teamleden) toevoegen.
   Gebruiken je 3 iPhones verschillende Apple ID's? Voeg die toe als gebruiker in App Store Connect (rol *Developer* of *Marketing* volstaat) of gebruik *externe tests* (vereist een korte beta-review door Apple).
4. Installeer de app **TestFlight** uit de App Store op elke iPhone en installeer FORDOS PoC daarin.

## Kosten en grenzen
- Je Apple Developer-account dekt TestFlight; geen extra kosten.
- GitHub Actions: in een privérepository op een gratis account zijn er 2 000 minuten per maand, waarbij macOS-minuten **10× tellen** → circa 200 macOS-minuten ≈ 8–12 iOS-builds per maand
  (plus de compilatiecontrole bij elke push). Als dat krap wordt: de iOS-compilatiecontrole alleen handmatig laten draaien, of GitHub Pro / Xcode Cloud overwegen.
- Builds in TestFlight verlopen na 90 dagen.

## Exportregels (encryptie)
De app verklaart nu `ITSAppUsesNonExemptEncryption = NO`: versie M1 gebruikt alleen HMAC/SHA-256 voor authenticatie.
Bij Milestone 3 (end-to-end-versleuteling) wordt deze verklaring opnieuw beoordeeld en aan jou voorgelegd.

## Lessen uit de eerste upload (9-12-2026)
- Apple accepteert alleen uploads gebouwd met **Xcode 26 of nieuwer** (vanaf april 2027: Xcode 27). De workflow kiest automatisch de nieuwste Xcode op de runner.
- Het versienummer mag alleen cijfers bevatten (`0.1.0`, niet `0.1.0-m1`).
- De app moet eerst in App Store Connect bestaan (stap 3); de workflow controleert dat vooraf.
