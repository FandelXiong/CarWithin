# Dashboard Connection Steps & Road-Test Notes

**English** · [简体中文](README.md) · [Back to Project Home](../../README.en.md)

This guide summarizes connection steps, default IPs, and verification scope for built-in electric scooter and motorcycle dashboard presets in CarWithin (iOS). All dashboard outputs require **joining the dashboard’s Wi-Fi on the iPhone first** (and saving its credentials in Wi-Fi & Network or Wi-Fi Presets). Audio stays on the iPhone speaker or paired Bluetooth headset/helmet, and touch control stays on the iPhone (selected models such as ZEEHO AE6 Pro support handlebar button passthrough).

> Presets marked **Experimental** still await on-dashboard video verification or extended stability testing. You can also import external `.cwprofile` packages under Settings → Vehicle Presets; see the [vehicle preset specification](../vehicle-presets.md).

---

## Ninebot 4.3-inch, 5-inch, and 7-inch dashboards

- **Ninebot 5-inch** (default IP `192.168.1.1`, 848×480@30 H.264):
  - Join the dashboard Wi-Fi, select the matching preset, and choose **Ninebot 5-inch** under Current Output.
  - Vehicles supporting BLE auto-wake can be paired under Vehicle Pairing first for direct projection without the official app.
  - Without BLE pairing: **start local CarPlay in CarWithin first; if no picture appears, keep CarWithin running, enable navigation casting in the Ninebot app**, then close or switch away from the Ninebot app once video appears.
  - Verified on-vehicle including backgrounding, screen lock, and automatic recovery after returning to the vehicle (1.0.9+).
- **Ninebot 4.3-inch** (default IP `192.168.169.1`, 480×272 JPEG):
  - Supports BLE pairing and auto-wake (saved independently per dashboard size), sending frames only after valid dashboard heartbeats. Without BLE wake, start CarPlay first, then enable navigation casting in the Ninebot app and **keep it in the background**.
- **Ninebot 7-inch** (default IP `192.168.1.1`, 1024×600@25 KCP/H.264):
  - **Start local CarPlay in CarWithin first**, then enable navigation casting in the Ninebot app and **keep it running in the background**. Confirmed on one 7-inch unit.
- **Port conflict (`errno 48`)**: Never start Ninebot casting before CarWithin. If `bind …:5012 failed: Address already in use (errno 48)` appears, stop CarWithin, exit Ninebot navigation casting and any other casting apps, and retry in the order above.
- All three Ninebot presets support optional BMS battery card compositing.

---

## TAILG 4.3-inch and 7-inch dashboards

- **TAILG 4.3-inch (TL-DASH-V2)** (default IP `192.168.1.1`, 480×272 up to 20 FPS JPEG):
  1. Join the dashboard Wi-Fi on the iPhone and save the network in Wi-Fi & Network.
  2. Choose **Tailing 4.3-inch** under Current Output.
  3. Enable mirroring on the dashboard, close other casting apps, and start CarPlay in CarWithin.
  - Verified on-vehicle including keyframe decoder recovery after screen lock and dashboard auto-start.
- **TAILG 7-inch (Experimental)**: Added in 1.0.11; uses the same setup flow and awaits on-vehicle verification.

---

## ZEEHO dashboards

- **ZEEHO AE4 MAX2+ 6.2-inch**:
  - Uses the isolated original 1024×480@25 H.264 stack with automatic IP discovery by default. Start CarPlay in CarWithin first; if needed, open navigation casting in the ZEEHO app briefly to wake the display and swipe the ZEEHO app closed right after video appears. Verified on-vehicle including lock-screen updates.
- **ZEEHO AE6 Pro, AE4i Pro+, AE5i / AE5i Pro (6.2-inch)**:
  - Designed for 2048×968 high-density panels with automatic IP discovery. **AE6 Pro** supports handlebar key passthrough; AE4i Pro+ disconnect fix landed in 1.0.8 and AE5i Pro initial canvas fix in 1.0.11.
- **ZEEHO AE2 Pro 5-inch & SE+ 5/5.5-inch**:
  - Negotiates output dimensions reported by the dashboard, with single-unit video confirmation from contributors. SE+ offers `1600×770` or `800×480` canvases and experimental passthrough/60 FPS options ([scope details](../zeeho-seplus-experimental.md)).
- **ZEEHO AE3 / AE3i 5-inch (Experimental)**: Added in 1.0.11; awaiting extended road testing.

---

## CFMOTO dashboards

- **CFMOTO 5-inch and 6.2-inch**:
  - Join the dashboard Wi-Fi, close official CFMOTO casting, enable projection on the dashboard, and start CarPlay. Uses an independent PXC session (`10920/10921/10922` + probe `10930`); blank IP tries `.1` on the local subnet.
- **CFMOTO 800MT-X (Experimental, portrait)**:
  - Force-quit the official CFMOTO app, open the MotoPlay QR screen on the dashboard, optionally scan the QR code in CarWithin to import Wi-Fi credentials, join the Wi-Fi (`192.168.49.1`), and start CarPlay (672×1104 portrait source canvas scaled to the negotiated dashboard size). See [800MT-X adaptation notes](../cfmoto-800mtx-adaptation.md).

---

## KOVE dashboards

- **KOVE 800X Hard** (592×800 portrait H.264, default `192.168.13.1`): Join dashboard Wi-Fi, start CarPlay, then press **ESC** on the dashboard to enter projection. Verified on-vehicle.
- **KOVE 625X** (640×480 Yunmo JPEG, default `192.168.4.1:8200`): Open dashboard connection screen, join Wi-Fi, and start CarPlay (no QR scan needed). Confirmed on one bike.
- **KOVE 450RR Isle of Man II (H.264)** (640×352 H.264, default `192.168.13.1`, ports `11111/11113`): Force-quit the official KOVE app, join dashboard Wi-Fi, open the connection screen, and start CarPlay. Verified on-vehicle with reconnect improvements in 1.0.10.
- **Other KOVE experimental presets** (450 Rally, 450R Gen 1, 800X Travel 23/24, 450RR HP, 650): ThinkerRide presets require scanning and selecting the dashboard BLE device first (hold UP on 450 Rally / 450R during connection).

---

## Honda, Cyclone, and other motorcycles

- **Honda NS150LA & NS150GX (2025)**: Join the `DIRECT-go-SDH-` dashboard hotspot, **force-quit the official Sundiro Honda app**, open the dashboard connection page, and start CarPlay (subnet `.1`). Both confirmed on-vehicle.
- **Honda NS125LA ABS 5-inch TFT** (default `192.168.13.1`): Only for 2025/2026 **ABS 5-inch TFT** models (CBS LCD lacks video). Join `DIRECT-LA-xxxxxx`, **force-quit the Sundiro Honda app** (which otherwise holds ports 10920–10922), and start CarPlay ([adaptation notes](../ns125la-adaptation.md)).
- **Wuyang Honda NWG150 (Experimental)**: Join `NWG150-` Wi-Fi, stop official casting, and start CarPlay (1024×600).
- **Wuyang Honda NWT150 Pro (2025, 7-inch, Experimental)**: Join the dashboard Wi-Fi, stop casting from the Wuyang Honda app, and start CarPlay with the dedicated preset (1024×608 source canvas).
- **Cyclone RT150E**: Join `ZS_xxxx` hotspot, keep the dashboard on the QR page for ~10s, force-quit the Cyclone app, and start CarPlay (480×720@24 portrait). Confirmed on-vehicle.

---

## ZXMOTO and Shouqu dashboards

- **ZXMOTO 820R & 500RR (25/26 Experimental)**: 820R uses EYLink TCP `11111/11113` on the `iteAP` hotspot (`192.168.43.1`) with contributor road testing ([protocol doc](../ZXMOTO-EYLINK-PROTOCOL.md)); 500RR presets remain experimental.
- **Shouqu 4.3-, 5- (H.264 / JPEG), and 6.2-inch (Experimental)**: Join `DIRECT-WJMT_` or `SQ_` Wi-Fi, open projection, and start CarPlay. 480×208 was confirmed on one unit; extended sessions await re-testing.

---

## Other motorcycle presets

- **QJMOTOR**: 2026 SRK 600RS (confirmed on-vehicle); SRT550 and SRK 450 / SVT 650 remain experimental.
- **Haojue UFR150 VVL (Experimental)**: 800×384 PXC H.264 ([adaptation notes](../ufr150vvl-adaptation.md)).
- **Voge**: 250RR (choose Apple mode on the dashboard connection screen; test pattern verified on-bike), DS800X, SR150C.
- **Voge 500AC (Experimental)**: quit the official Voge app, keep the dashboard on its projection screen, join the 500AC's own hotspot on the iPhone and start local CarPlay (leave the IP blank for discovery). iOS does not support the dashboard joining the iPhone's Personal Hotspot; Android also offers a phone-hotspot mode. See the [500AC notes](../voge-500ac.md).
- **Benelli**: 552X (2024 generic PXC plus 24 Test 2 / 25 / 26 EasyConn legacy presets at `192.168.0.1`; see [Benelli 552X notes](../benelli-552x.md)), TRK 502/702/702X.
- **Zontes & Moto Morini**: Zontes 150D (`192.168.13.1`), 368E, 368G, 703RR; Moto Morini X-Cape 1200 (`192.168.4.1`). Always quit official companion apps before connecting.
