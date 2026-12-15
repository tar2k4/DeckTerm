# DeckTerm

แอป terminal บน Android ที่เขียนเอง (ไม่ได้ fork Termux) รัน Linux rootfs ผ่าน proot

- Debian 13 (trixie), Ubuntu 24.04, Kali (NetHunter minimal)
- เปิดได้ 2 โหมดต่อ distro: `user@localhost` และ `root@localhost` (fake root ผ่าน proot ไม่ต้อง root เครื่อง)
- เทอร์มินัล = xterm.js ใน WebView + PTY ของตัวเอง (`app/src/main/cpp/pty.c`)
- แถวปุ่ม ESC / TAB / CTRL / ลูกศร / - / | ใต้คีย์บอร์ด
- มี foreground service: ปิดหน้าจอหรือสลับแอป shell ไม่ถูกฆ่า (ปิดทั้งหมดได้จากปุ่ม Exit all ในแจ้งเตือน)
- `sudo` ใช้ได้ในโหมด user (หลัง `apt install sudo` ในโหมด root)
- ตั้งค่า apt/dpkg ให้ทำงานใต้ proot ได้และเร็วขึ้นให้อัตโนมัติ

## ใช้งานครั้งแรก

1. เปิดแอป → Install distro ที่ต้องการ (ต้องมีที่ว่างราว 1.5 GB)
2. เข้าโหมด Root แล้วรัน `apt update && apt install -y sudo`
3. จากนั้นโหมด User ใช้ `sudo apt install ...` ได้

ถ้า shell ค้างหรือเด้งตอนเปิด ให้เปิด **Compatibility mode** บนหน้าแรก (ช้าลงแต่เข้ากับเคอร์เนลแปลกๆ ได้)

## โครงสร้าง

| ส่วน | ไฟล์ |
|---|---|
| PTY (JNI, C) | `app/src/main/cpp/pty.c` |
| คำสั่ง proot (user/root, hostname) | `Proot.kt` |
| ดาวน์โหลด (ลองหลายลิงก์) + แตก rootfs + ตั้งค่า | `Installer.kt`, `Distros.kt` |
| Shell session + service | `Session.kt`, `KeepAliveService.kt` |
| UI | `MainActivity.kt`, `TerminalActivity.kt`, `assets/terminal.html` |
| CI/Release | `.github/workflows/release.yml` |

## อัปโหลดขึ้น GitHub

```bash
git init && git add . && git commit -m "DeckTerm"
git branch -M main
git remote add origin git@github.com:<you>/DeckTerm.git
git push -u origin main
```

## ตั้งค่า signing (ทำครั้งเดียว ก่อน release ครั้งแรก)

```bash
gh auth login
./scripts/setup-signing.sh
```

สคริปต์สร้าง keystore แล้วตั้ง secrets `KEYSTORE_B64`, `KS_PASS`, `KEY_ALIAS` ให้เอง และเก็บสำรองไว้ที่ `~/deckterm-release/` (เก็บไฟล์นี้ไว้ให้ดี)
build ที่มาจาก tag จะ **ล้มเหลวทันที** ถ้ายังไม่ได้ตั้ง เพื่อไม่ให้ปล่อย APK ที่เซ็นด้วยคีย์สุ่ม

## ออก release (เวอร์ชันล่าสุดอัตโนมัติ)

```bash
git tag v1.0.0 && git push origin v1.0.0
```

workflow จะ build proot (arm64 runner) → ทดสอบว่าเป็น static → build APK → ตรวจว่าใน APK มี `libproot.so`, `libdeckpty.so`, xterm → สร้าง Release พร้อม `DeckTerm-v1.0.0-arm64.apk` ติดป้าย **Latest**
ลิงก์ถาวรเวอร์ชันล่าสุด: `https://github.com/<you>/DeckTerm/releases/latest`

กด Actions → Build & Release → Run workflow เองก็ได้ (ไม่ใส่เวอร์ชัน = `v0.1.<run number>`, เซ็นด้วย debug key ถ้ายังไม่ตั้ง secrets)

## proot

workflow build proot แบบ static จาก source บน `ubuntu-24.04-arm` (ฟรีสำหรับ repo สาธารณะ)
ถ้า job นี้พัง หรือ repo เป็น private ให้ตั้ง repository variable `PROOT_URL` ชี้ไปที่ไบนารี proot aarch64 แบบ static job build จะถูกข้ามและใช้ไฟล์นั้นแทน

build ในเครื่อง:

```bash
PROOT_BIN=/path/to/proot ./scripts/fetch-assets.sh
gradle :app:assembleRelease
```

## ข้อจำกัด

- `targetSdk = 28` โดยตั้งใจ: Android 10+ บล็อกการ exec ไฟล์ในโฟลเดอร์ข้อมูลแอปเมื่อ targetSdk ≥ 29 ซึ่ง proot ต้องใช้ จึงลง Google Play ไม่ได้ ใช้แจก APK จาก GitHub (Android 14+ ยังติดตั้ง APK แบบนี้ได้ตามปกติ)
- รองรับ arm64-v8a อย่างเดียว
- ลิงก์ rootfs อยู่ใน `Distros.kt` แต่ละ distro ลองหลายลิงก์ตามลำดับ และ Ubuntu/Debian หาไฟล์ล่าสุดจากหน้า index ให้เอง
- โค้ดชุดนี้ยังไม่เคย build หรือรันบนเครื่องจริง ถ้า CI หรือบนมือถือมีปัญหา ส่ง log มาแก้ต่อได้
# DeckTerm
# DeckTerm
