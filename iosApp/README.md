# FORDOS iOS-testapp

> **Status:** broncode geschreven maar **nog niet gecompileerd**; dat gebeurt nu in de cloud (zie hieronder).
> De gedeelde kern (Kotlin) is wél gebouwd en getest; de iOS-specifieke code (Swift en `shared/src/iosMain`) niet.

## Zonder Mac (aanbevolen voor dit project)
Zie [../docs/IOS_CLOUD_BUILD.md](../docs/IOS_CLOUD_BUILD.md): de app wordt in de cloud (GitHub Actions, macOS) gebouwd en via TestFlight geïnstalleerd.
Bij elke push controleert de workflow `ci` bovendien of de iOS-code compileert.

## Met een Mac (optioneel)
- Mac met Xcode 16 of nieuwer en JDK 17+ (`brew install openjdk@17`).
- XcodeGen (`brew install xcodegen`).
- Apple ID. Gratis: installeren op je eigen iPhone werkt, maar de app verloopt na 7 dagen.
  Apple Developer Program (€99/jaar) is nodig voor TestFlight en meer testers — **eerst toestemming vragen**.

## Bouwen
```bash
cd fordos/iosApp
xcodegen generate          # maakt Fordos.xcodeproj
open Fordos.xcodeproj      # kies je team onder Signing & Capabilities, sluit iPhone aan, Run
```
De pre-build-stap draait `./gradlew :shared:embedAndSignAppleFrameworkForXcode` en bouwt zo de Kotlin-kern (`FordosCore`).

## Achtergrond
`Info.plist` bevat `bluetooth-central` en `bluetooth-peripheral`. Zie `../KNOWN_LIMITATIONS.md` voor wat iOS
op de achtergrond wel en niet toestaat.
