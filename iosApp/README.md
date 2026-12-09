# FORDIS iOS-testapp

> **Status:** broncode geschreven maar **nog niet gecompileerd** — daarvoor is een Mac met Xcode nodig.
> De gedeelde kern (Kotlin) is wél gebouwd en getest; de iOS-specifieke code (Swift en `shared/src/iosMain`) niet.

## Wat je nodig hebt
- Mac met Xcode 16 of nieuwer en JDK 17+ (`brew install openjdk@17`).
- XcodeGen (`brew install xcodegen`).
- Apple ID. Gratis: installeren op je eigen iPhone werkt, maar de app verloopt na 7 dagen.
  Apple Developer Program (€99/jaar) is nodig voor TestFlight en meer testers — **eerst toestemming vragen**.

## Bouwen
```bash
cd fordis/iosApp
xcodegen generate          # maakt Fordis.xcodeproj
open Fordis.xcodeproj      # kies je team onder Signing & Capabilities, sluit iPhone aan, Run
```
De pre-build-stap draait `./gradlew :shared:embedAndSignAppleFrameworkForXcode` en bouwt zo de Kotlin-kern (`FordisCore`).

## Achtergrond
`Info.plist` bevat `bluetooth-central` en `bluetooth-peripheral`. Zie `../KNOWN_LIMITATIONS.md` voor wat iOS
op de achtergrond wel en niet toestaat.
