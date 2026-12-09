# ADR-0002 — Eigen GATT-protocol, geen Bluetooth SIG Mesh; Bitchat als referentie
Status: aangenomen

**Context.** Opdracht vraagt onderscheid tussen formeel Bluetooth Mesh en een eigen peer-to-peer/store-and-forward-netwerk.
**Beslissing.** Eigen GATT-service met aparte characteristics (protocolinfo, handshake, inventaris, data, bevestiging, status) en een sessie per ontmoeting.
**Waarom niet Bluetooth SIG Mesh.** Bedoeld voor beheerde apparaatnetwerken (provisioning, netwerk-/applicatiesleutels centraal uitgedeeld), korte berichten (tot enkele honderden bytes gesegmenteerd), *managed flooding* zonder bewaren voor offline ontvangers (alleen Friend-nodes voor low-power nodes), en telefoons kunnen alleen via GATT-proxy meedoen.
**Waarom niet Bitchat forken.** Publiek domein en technisch relevant (dual-role BLE, Noise), maar gericht op chat met flooding, zonder de gevraagde afleverstatussen/bevestigingen, en zonder externe security review. We gebruiken het als referentie voor BLE-gedrag; hergebruik van losse onderdelen blijft juridisch mogelijk.
**Gevolgen.** Volledige controle over limieten, statussen en meting; zelf verantwoordelijk voor interoperabiliteit (vastgelegd in PROTOCOL_SPECIFICATION.md).
