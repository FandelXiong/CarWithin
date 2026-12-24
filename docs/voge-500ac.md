# 无极 500AC 适配说明（实验）

500AC 仪表使用 EasyConn / PXC 协议（仪表 mDNS 名称 `Gemini`，通道 `34803`，包名 `net.easyconn.carman.neutral`）。本档依据官方 App 的抓包独立实现，Android 与 iOS 均标为实验档。

## 支持范围

| 平台 | 连接方式 | 状态 |
| --- | --- | --- |
| Android | 手机热点（推荐，与官方 App 相同）：手机开个人热点，仪表加入后通过 mDNS 自动发现 | 待实车复测 |
| Android | 车机热点（备用）：手机加入 500AC 的 Wi-Fi 热点 | 旧版本曾实车出画 |
| iOS | 车机热点：iPhone 加入 500AC 的 Wi-Fi 热点 | 待实车验证 |

iOS 暂不支持「仪表加入 iPhone 个人热点」的方式。

## 使用步骤

### Android

1. 彻底退出无极官方 App，仪表停在投屏页面。
2. 在「当前输出」选择 **无极 → 无极 500AC（实验）**。
3. 在「输出设置 → 仪表连接」选择连接方式：
   - **手机热点（推荐）**：在系统设置打开个人热点，然后点「在手机热点上查找仪表」。仪表连上热点后会自动发现，最多等待 60 秒。
   - **车机热点（备用）**：先在系统 Wi-Fi 设置中连接 500AC 车机热点，再点「检测车机热点」。未收到 mDNS 时会尝试热点网关。
4. 连接后先点「动态测试图」确认仪表能出画，再投送 CarLife。

### iOS

1. 彻底退出无极官方 App，仪表停在投屏页面。
2. 在 iPhone「设置 → 无线局域网」加入 500AC 车机热点。
3. 选择 **无极 → 无极 500AC（实验）**，仪表 IP 留空自动查找（失败时使用热点网关 `.1`），然后启动本机 CarPlay。

## 协议要点

- 手机向仪表 `10930` 发送 `0x70000010`（`phoneType: Android`，`packageName: net.easyconn.carman.neutral`），仪表回 `0x70000011 {"status":true}` 后，反向连接手机的 `10922`（控制）、`10921`（媒体）、`10920`（视频）。
- `0x10000` / `0x20000` 的应答回显请求头中的会话编号。`0x10010` 要求 `channel == 34803` 且 `supportScreenMirroring == true`，回复 `0x10011` 包含 RSA 公钥和对 HUID 的签名。HUName 为空属正常。
- `0x103e0` SN 校验的结果 `0x201c0`（`client_set` 为空）发在数据控制连接（收到 `0x20000` 的那条 10922 连接）上。该连接建立后依次发送 `0x20020`、`0x20030`、`0x20050`、`0x205a0`，之后每秒重发 `0x20020`，隔次附带 `0x20030` 和 `0x205a0`。
- 应答 `0x10450` 对时、`0x104a0` / `0x104c0` 升级通知（只回空确认，不打开升级会话）。
- 媒体配置 `16` 的第 32 字节之后是仪表回显的 HUID 签名，必须与手机发出的一致。回 `17` 时只在仪表置位时追加扩展字节。
- 开流 `112` → `113` 后，前 3 次 `114` 拉帧回零长度，之后每次拉帧回一帧：4 字节小端长度 + Annex B H.264。
- 编码为 800×480、30 FPS、2.5 Mbps，H.264 High（Android `AVCProfileHigh`，iOS `kVTProfileLevel_H264_High_3_1`）。

## 代码位置

- Android：`android/app/src/main/java/com/example/carwithin/EasyConnConnection.java`（会话）、`EasyConnDiscovery.java`（mDNS）、`ProjectionService.kt`（手机热点 / 车机热点查找）、`StreamProfile.voge500ac()`。
- iOS：`App/PxcConnection.swift` 中的 `.voge500AC` 变体、`App/MotorcycleProfile.swift` 的 `voge500AC` 档位。
- 冒烟测试：`Tools/TailingProtocolSmoke.swift` 中的 `voge500ACSession()`（`Tools/test_tailing.sh`）。

## 反馈

测试后请导出诊断日志，并说明平台、连接方式、仪表固件版本，以及是否出画、能否持续导航。
