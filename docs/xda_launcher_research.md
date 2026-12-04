# XDA SL8541E — launcher & install claims (read-only)

Source: subagent `ses_dcd2914a8ffeW3IzJg5bx1jt20` (2026-12-01). Thread: https://xdaforums.com/t/generic-sl8541e-sc8541e-information-about-generic-chinese-smartwatches-with-the-spreadtrum-unisoc-soc.4654255/

## Coverage
- Pages fetched directly: 1,7,36. Local tool-output caches inspected. **Not exhaustive (36 pages declared; 403/timeouts possible).**

## Launchers mentioned

| Launcher | Evidence | Version | Pros/cons | SL8541E/8.1/round compatibility | Label |
|---|---|---|---|---|---|
| **Universal Launcher (New Gen)** | #125 fallback after DwNewLauncher3 failure; #139 attachments + clockskin folder | 3.2.2 (attachment name) | Pros: clockskin/fallback workaround. Cons: stability/sensors not detailed | Used in the thread on SL8541E watches; not explicitly confirmed for 8.1/round | [Thread observation] |
| **ClockSkinCoco / Clockskin Transfer** | #139 together with Universal Launcher | 3.6.1 / 1.4 | Clockskin watchfaces; depends on launcher | Not specified | [Thread observation] |
| **DwNewLauncher3** (stock) | #21/#22/#23/#24/#26/#40/#125; priv-app/system | not explicit | Pros: smooth stock UI (#125). Cons: install often fails, priv-app, possible root | SL8541E/8.1 provenance but cross-device not confirmed; failures | [Thread observation] |
| **cronolauncher** (X8 Ultra) | #20 | not explicit | Security not verified, priv-app | Android 10 source; 8.1/SL8541E compatibility not declared | [Thread observation] |
| **Lawnchair** | fragmentary cache | not explicit | Pros: “surprisingly well”. Cons: “body sensors dont work for me” | thread context; details unclear | [Partial cache observation] |
| **Smart Launcher** | fragmentary cache H18/Vwar Core 3 | not explicit | Pros: customizing/widgets | not generalizable | [Partial cache observation] |

## Installation methods cited (claims, not instructions)

| Cited method | Reported outcome | Label |
|---|---|---|
| Extract/copy APK to the watch and open with package installer | Suggestion; no confirmed success | [Thread observation] |
| Rename 7z->apk / extract | Failed for user | [Thread observation] |
| Install shared APK | “invalid package” / “app not installed” | [Thread observation] |
| ADB install (#40) | Error (screenshot not readable in cache) | [Thread observation, detail blocked] |
| Install launcher extracted from priv-app (#125) | Failed; fallback to Universal Launcher | [Thread observation] |
| Universal Launcher + clockskin folder | Suggestion | [Thread observation] |

## Applicability to H20/M99

| H20/M99 constraint | Impact |
|---|---|
| ADB disabled | ADB methods blocked [INFERENCE] |
| Port 5555 closed | Network ADB closed [INFERENCE] |
| 2-pin cable charging only | No USB/data ADB [INFERENCE] |
| SSH `u0_a103` limited permissions | Applicability not determinable; system/priv-app permissions probably insufficient [UNKNOWN/cautious INFERENCE] |
| User build / ro.secure=1 / SELinux enforcing | Replacing priv-app/system launcher hindered [INFERENCE] |

## Cautious recommendation
- Best signal from the thread: **Universal Launcher New Gen 3.2.2** + ClockSkin (claim). Not confirmed on H20/M99.
- **No confirmed installation path applicable** to the current H20/M99 state. Need to verify an available installable channel (without ADB/root/data cable) and Home/default permissions under SELinux enforcing.