# ADR-0001 — Kotlin Multiplatform-kern, native Bluetooth en UI
Status: aangenomen (9-12-2026)

**Context.** Peripheral-rol, achtergrondmodi en state restoration vereisen de native API's (Core Bluetooth, Android BLE). Het protocol moet op beide platformen bit-voor-bit gelijk zijn.
**Beslissing.** Protocol, store-and-forward en diagnostiek in een gedeelde Kotlin Multiplatform-module (`shared`), als JVM/Android-bibliotheek en als iOS-framework (`FordisCore`). Bluetooth en UI per platform native (Compose / SwiftUI).
**Alternatieven.** Flutter / React Native: plugins voor peripheral-rol en restoration onvolledig, alsnog native code nodig. Volledig native ×2: twee protocolimplementaties die uit elkaar kunnen lopen.
**Gevolgen.** + kern testbaar op elke computer (34 tests). + één bron van waarheid. − iOS-bouw vereist Mac + Gradle; − Kotlin↔Swift-brug via façade (`IosBridge.kt`).
