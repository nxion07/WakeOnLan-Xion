<p align="center">
  <img src="assets/logo.png" width="180" alt="WakeOnLan Xion Logo">
</p>

<h1 align="center">WakeOnLan</h1>

<p align="center">
  <b>by xion</b>
</p>

<p align="center">
  Remote PC Control • Wake-on-LAN • Biometric Unlock
</p>

<p align="center">
  <img

A self-hosted **Wake-on-LAN**, **Remote Power Control**, and **Mobile Biometric Fingerprint Unlock** suite for **Windows** and **Android** over local Wi-Fi.

## Features

- **Wake-on-LAN**: Send UDP Magic Packets (default port `9`) from your phone to wake your PC.
- **Remote Power Controls**: **Lock**, **Sleep**, **Reboot**, and **Shutdown** your PC over Wi-Fi (`UDP port 20388`) with optional confirmation prompts for Reboot/Shutdown.
- **Wi-Fi Auto-Discovery**: Automatically scan your local `/24` subnet (`TCP port 20388`) to detect your PC's hostname, IP, and MAC address.
- **Biometric Fingerprint PC Unlock**: Verify your fingerprint on Android (`BiometricPrompt`) to unlock your locked Windows Lock Screen using an HMAC-SHA256 challenge-response protocol, Windows DPAPI-encrypted credentials, and a native C++ Windows Credential Provider (`WakeUpOnLanCredProvider.dll`).
- **Auto-Updates**: Built-in update checker on both Windows and Android pointing to [GitHub Releases](https://github.com/nxion07/WakeOnLan-Xion/releases).

---

## Downloads

Grab the latest release files from **[Releases](https://github.com/nxion07/WakeOnLan-Xion/releases/latest)**:

- **Windows PC**: `WakeUpOnLan-xion.exe` (self-contained single-file executable)
- **Android Phone**: `WakeOnLan-Xion.apk`

---

## How to Use

### 1. Windows PC Setup

1. Run **`WakeUpOnLan-xion.exe`**.
2. Click **`Allow Port 20388 in Firewall`** and accept the UAC prompt so your phone can reach your PC over Wi-Fi (especially if your network profile is set to **Public**).
3. *(Optional)* Check **`Run at Windows startup`** so it launches automatically minimized to the system tray on boot.

### 2. Android App Setup

1. Install **`WakeOnLan-Xion.apk`** on your Android phone (connect to the same Wi-Fi network as your PC).
2. Tap **`+`** in the top-right corner and tap **`Scan Wi-Fi for WakeUpOnLan-xion`** (or type your PC's IP address and tap **`Auto-Fill`**), then tap **`Save`**.
3. **Wake your PC**: Tap the large center **Power** button or the **`▶`** button on your PC card.
   > **Note**: For Wake-on-LAN from a powered-off or sleeping state, ensure **Wake on LAN / Wake on PCIe** is enabled in your PC's BIOS/UEFI and in **Device Manager → Network Adapter → Power Management** (*"Allow this device to wake the computer"*).
4. **Lock / Sleep / Reboot / Shutdown**: Tap your PC card to open the action sheet and choose a command.

### 3. Biometric Fingerprint Unlock Setup (Optional)

To unlock a locked Windows PC using your phone's fingerprint:

1. On your Windows PC, open **WakeUpOnLan-xion** → **`Fingerprint Unlock Setup`**.
2. Enter your Windows account password and click **`Save Encrypted Credentials`** (stored locally using **Windows DPAPI** `LocalMachine` encryption).
3. Click **`Install / Register Windows Unlock Provider (Admin)`** and accept the UAC prompt. If `WakeUpOnLanCredProvider.dll` is not next to the `.exe`, the app will download it automatically from the latest GitHub Release, copy it to `System32`, and register the Credential Provider.
4. Click **`Copy`** next to the **Pairing Key**.
5. On your Android phone, tap your PC card → **`Pair for Fingerprint Unlock`** and paste the **Pairing Key**.
6. Lock your PC (`Win + L` or **Lock PC** in the app), then tap **`Unlock PC (Fingerprint)`** on your phone and scan your finger.

---

## Network Protocol

| Channel | Purpose | Payload |
| --- | --- | --- |
| **UDP `9`** (Broadcast) | Wake-on-LAN | Standard 102-byte Magic Packet (`6 × 0xFF` + `16 × MAC`) |
| **TCP `20388`** | Device Discovery (`Request: 0`) | Returns `DeviceName`, `MacAddress`, `IpAddress`, `SubnetMask` |
| **TCP `20388`** | Unlock Challenge (`Request: 1` / `2`) | 32-byte one-time `Nonce` + `HMAC-SHA256(PairingKey, Nonce\|MAC)` |
| **UDP `20388`** | Power Commands | `{"MacAddress":"...","Command":0..3}` (`0`=Shutdown, `1`=Reboot, `2`=Sleep, `3`=Lock) |

---

## Project Structure

- `app/` — Android Jetpack Compose app (`Kotlin`, `minSdk 24`, `targetSdk 36`)
- `windows-companion/` — Windows `.NET 10` WinForms tray & server app (`C#`)
- `windows-cred-provider/` — Native Windows Credential Provider COM DLL (`C++`)
- `.github/workflows/release.yml` — Automated CI/CD build for `.exe`, `.dll`, and `.apk` on `v*` tags

## Building from Source

```powershell
# Windows Companion (.NET 10 SDK)
dotnet publish windows-companion/WakeUpOnLan-xion.csproj -c Release -r win-x64 --self-contained true -p:PublishSingleFile=true -p:IncludeNativeLibrariesForSelfExtract=true -o windows-companion/release

# Android App (JDK 17+)
./gradlew assembleDebug
```
