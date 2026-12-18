# Specyfikacja implementacyjna: `J97 Booter` (aplikacja na zrootowany Android)

Ten dokument jest napisany jako **ścisła, jednoznaczna instrukcja krok po kroku** dla modelu AI
lub programisty. Każdy plik, stała, format danych, stan, timeout i kryterium odbioru jest podany
jawnie. **Nie zgaduj brakujących wartości — jeśli czegoś nie ma w tym dokumencie lub w repozytorium,
zatrzymaj się i zapytaj.**

Źródła referencyjne:
- [scripts/boot_system.sh](scripts/boot_system.sh) — jedyne źródło prawdy dla logiki bootowania
- [redditpost.md](redditpost.md) — architektura izolacji USB na zrootowanym Androidzie (`t3ra1n` / `s3ra1n-usb`)
- [notes.md](notes.md) — diagnoza, dlaczego używamy trasy `ibss`, a nie `palera1n`/`Pongo`

---

## 0. Twarde zakazy i wymagania (przeczytaj PRZED pisaniem kodu)

### ZAKAZY (nie wolno robić):
1. **NIE pakuj gotowej binarki `orchard`** (ani x86-64, ani aarch64, ani w chroot/proot).
2. **NIE używaj `palera1n -lp` ani `PongoOS`** — ta droga jest przestarzała i zawodzi na tym iPadzie.
3. **NIE uruchamiaj binarek z `/data/data/.../files/`** — na Androidzie 10+ obowiązuje W^X. Każda
   wykonywalna binarka natywna musi leżeć w `app/src/main/jniLibs/arm64-v8a/lib*.so` i w
   `AndroidManifest.xml` musi być `android:extractNativeLibs="true"`.
4. **NIE modyfikuj, NIE kasuj i NIE flashuj żadnych partycji iPada** (ani iOS, ani Android). Ta
   aplikacja ma **wyłącznie bootować** istniejący system.
5. **NIE używaj domyślnego portu ADB `5037`** — może kolidować z procesami na telefonie. Użyj
   `ADB_SERVER_SOCKET=tcp:127.0.0.1:5038`.
6. **NIE pomijaj weryfikacji MD5 payloadu i DTB `compatible == "apple,j97"`**. Zły DTB (np. `apple,j71`)
   daje czarny ekran.
7. **NIE używaj pętli `sleep 0.02` do pilnowania USB** — użyj `NETLINK_KOBJECT_UEVENT`.
8. **NIE zostawiaj telefonu z wyłączonym USB / ładowaniem** — `UsbGuard` musi przywracać stan USB
   zawsze (`finally`, handler `SIGTERM`/`SIGINT`, śmierć procesu rodzica przez `PR_SET_PDEATHSIG`).
9. **NIE zakładaj istnienia glibc ani `libudev` na Androidzie** — kod natywny kompilujemy pod
   **Android NDK / Bionic (`aarch64-linux-android`)**.

### WYMAGANIA:
1. **Język UI / logiki:** Kotlin + Jetpack Compose + Coroutines (`StateFlow`).
2. **Warstwa natywna:** C (lub Rust cross-kompilowany pod `aarch64-linux-android`) + Android NDK.
3. **Root:** wymagany (`Magisk`, `KernelSU` lub `APatch`), wywoływany przez `com.github.topjohnwu.libsu:core`.
4. **Docelowe ABI:** wyłącznie `arm64-v8a`.
5. **Minimalna wersja Androida:** `minSdk = 29` (Android 10), `targetSdk = 34` (Android 14).
6. **Kod Orchard:** wolno i należy wykorzystać **kod źródłowy** Orchard Linux (po sprawdzeniu licencji
   użytych plików) — wydzielić z niego wyłącznie logikę `devices`, `dfu enter` i `run --ibss` i
   skompilować ją do własnej binarki/biblioteki `libj97boot.so`.

---

## 1. Stałe referencyjne z `scripts/boot_system.sh` (skopiuj 1:1)

| Stała | Dokładna wartość |
|---|---|
| `TARGET_DEVICE` | `j97` (iPad mini 4 Cellular, `iPad5,2`, A8 / T7000) |
| `DEFAULT_PAYLOAD_NAME` | `m1n1-boot-touch-watchdog-20261218.bin` |
| `DEFAULT_PAYLOAD_MD5` | `d02136115c0d5237948677acedf7ec32` |
| `KERNEL_OFFSET` | `0x63a2d2` (6 529 746) |
| `KERNEL_SIZE` | `12898664` bajtów |
| `KERNEL_MD5` | `f33626a6ee0830b873f8f9ed3e422430` |
| `RAMDISK_OFFSET` | `0x128743a` (19 428 410) |
| `RAMDISK_SIZE` | `1722681` bajtów |
| `RAMDISK_MD5` | `77e82e59ae96f9e9452907257c637016` |
| `DTB_OFFSET` | `0x39e146` (3 793 222) |
| `DTB_SIZE` | `36556` bajtów (czytaj też `totalsize` z nagłówka FDT i sprawdź równość) |
| `DTB_MD5` | `3a43445dcf22d56b34a1e52d43e1ad66` |
| `DTB_EXPECTED_COMPATIBLE` | `apple,j97` |
| `USB_VID_APPLE` | `0x05ac` |
| `USB_PID_DFU` | `0x1227` |
| `USB_PID_RECOVERY` | `0x1281` |
| `USB_VID_GOOGLE_ADB` | `0x18d1` |
| `TIMEOUT_WAIT_DFU_SEC` | `180` |
| `TIMEOUT_IBSS_SEC` | `180` |
| `TIMEOUT_WAIT_ADB_SEC` | `120` (60 prób × 2 s) |
| `TIMEOUT_WAIT_BOOT_SEC` | `120` (60 prób × 2 s) |
| `MIN_HOST_BATTERY_PCT` | `25` |
| `ADB_SOCKET` | `tcp:127.0.0.1:5038` |
| `ADB_DEVICE_MARKER` | `device:j97` |
| `BOOT_COMPLETED_PROP` | `sys.boot_completed` |
| `TOLERATED_NO_LINUX_CODE` | `11` (urządzenie mogło już przejść w ADB) |

### Stała `DEFAULT_BOOTARGS` (dokładny jeden ciąg znaków, bez łamania linii):
```text
androidboot.init_fatal_reboot_target=recovery binder.devices=binder,hwbinder,vndbinder binder.impl=rust firmware_class.path=/vendor/firmware/ log_buf_len=4M loop.max_part=7 printk.devkmsg=on rw androidboot.boot_devices=any androidboot.fstab_suffix=normal androidboot.hardware=j97 androidboot.serialno=j97 androidboot.verifiedbootstate=orange androidboot.selinux=permissive androidboot.mount_firmware=false androidboot.mount_system=std_parts androidboot.mount_userdata=std_parts audit=0 panic=-1 console=tty0 sysctl.kernel.modprobe=/vendor/bin/modprobe_kernel
```

---

## 2. Struktura projektu (dokładny układ plików)

```text
j97-booter/
├── settings.gradle.kts
├── build.gradle.kts
├── app/
│   ├── build.gradle.kts
│   └── src/main/
│       ├── AndroidManifest.xml
│       ├── jniLibs/arm64-v8a/
│       │   ├── libj97boot.so         # własna binarka zbudowana z kodu Orchard (bez binarki orchard!)
│       │   ├── libusbguard.so        # daemon izolacji USB (C, NDK)
│       │   └── libadb.so             # adb host dla arm64-v8a
│       ├── java/com/j97/booter/
│       │   ├── J97BooterApp.kt       # kanał powiadomień
│       │   ├── MainActivity.kt       # host Compose
│       │   ├── model/
│       │   │   ├── BootState.kt      # enum/sealed class stanów + UiState
│       │   │   ├── PayloadMeta.kt    # model JSON dla meta.json
│       │   │   └── BootEvent.kt      # zdarzenia JSON z libj97boot i libusbguard
│       │   ├── core/
│       │   │   ├── Constants.kt      # wszystkie stałe z sekcji 1
│       │   │   ├── RootShell.kt      # wrapper na libsu
│       │   │   ├── HashUtils.kt      # strumieniowe MD5 i SHA-256
│       │   │   ├── DtbValidator.kt   # parser FDT w Kotlinie (sprawdzenie compatible)
│       │   │   ├── PayloadManager.kt # import, weryfikacja MD5, wycięcie 3 assetów
│       │   │   ├── BootCacheManager.kt # weryfikacja i import boot-cache/
│       │   │   ├── UsbGuardClient.kt # start/stop/heartbeat libusbguard.so
│       │   │   ├── J97BootRunner.kt  # uruchamia libj97boot.so przez su, czyta JSON lines
│       │   │   ├── AdbProbe.kt       # czeka na device:j97 i sys.boot_completed=1
│       │   │   └── BootOrchestrator.kt # maszyna stanów z sekcji 6
│       │   ├── service/
│       │   │   └── BootForegroundService.kt # PARTIAL_WAKE_LOCK + powiadomienie
│       │   └── ui/
│       │       ├── DashboardScreen.kt
│       │       ├── DfuAssistantDialog.kt
│       │       ├── ProgressScreen.kt
│       │       ├── LogConsoleSheet.kt
│       │       └── SettingsScreen.kt
├── native/
│   ├── CMakeLists.txt
│   ├── usbguard/
│   │   └── usbguard.c                # źródło libusbguard.so
│   └── j97boot/
│       ├── README.md                 # z jakiego commitu Orchard i jakiej licencji pochodzi kod
│       ├── Cargo.toml / CMakeLists.txt
│       └── src/                      # wydzielony kod Orchard: DFU, recovery->DFU, ibss, m1n1
└── tools/
    └── make_payload_meta.py          # skrypt na PC: generuje meta.json dla nowego payloadu
```

**Uwaga o nazwach `lib*.so`:** w Androidzie `libusbguard.so`, `libj97boot.so` i `libadb.so` to
zwykłe **pliki wykonywalne ELF arm64** spakowane w `jniLibs/arm64-v8a/`. Po instalacji Android
wypakuje je do `context.applicationInfo.nativeLibraryDir` z uprawnieniem wykonywania (`+x`).
Uruchamiasz je przez `su` pod pełną ścieżką `File(nativeLibDir, "libusbguard.so").absolutePath`.

---

## 3. Format plików w pamięci prywatnej aplikacji

Katalog bazowy: `val baseDir = context.filesDir` (`/data/data/com.j97.booter/files`).

```text
files/
├── payloads/
│   └── <id>/
│       ├── meta.json
│       ├── payload.bin
│       ├── kernel.gz
│       ├── ramdisk.cpio.gz
│       └── dtb-j97.img
├── boot-cache/                       # jednorazowo zaimportowane pliki dla etapu ibss/m1n1
│   ├── files/                        # odpowiednik danych (klucze/fragmenty z IPSW)
│   └── components/                   # odpowiednik m1n1 / helperów
├── logs/
│   └── boot-YYYYMMDD-HHMMSS.log
└── settings.json
```

### Dokładny schemat `meta.json` (JSON):
```json
{
  "schema_version": 1,
  "id": "m1n1-boot-touch-watchdog-20261218",
  "payload_filename": "m1n1-boot-touch-watchdog-20261218.bin",
  "payload_md5": "d02136115c0d5237948677acedf7ec32",
  "kernel": {
    "filename": "kernel.gz",
    "offset_hex": "0x63a2d2",
    "size": 12898664,
    "md5": "f33626a6ee0830b873f8f9ed3e422430"
  },
  "ramdisk": {
    "filename": "ramdisk.cpio.gz",
    "offset_hex": "0x128743a",
    "size": 1722681,
    "md5": "77e82e59ae96f9e9452907257c637016"
  },
  "dtb": {
    "filename": "dtb-j97.img",
    "offset_hex": "0x39e146",
    "size": 36556,
    "md5": "3a43445dcf22d56b34a1e52d43e1ad66",
    "compatible": "apple,j97"
  },
  "bootargs": "androidboot.init_fatal_reboot_target=recovery ..."
}
```

Zasada: `PayloadManager` **odmawia startu**, jeśli którykolwiek z poniższych warunków nie przejdzie:
1. `md5(payload.bin) == meta.payload_md5`
2. `md5(kernel.gz) == meta.kernel.md5` oraz `size(kernel.gz) == meta.kernel.size`
3. `md5(ramdisk.cpio.gz) == meta.ramdisk.md5` oraz `size(ramdisk.cpio.gz) == meta.ramdisk.size`
4. `md5(dtb-j97.img) == meta.dtb.md5` oraz `size(dtb-j97.img) == meta.dtb.size`
5. `DtbValidator.readCompatible(dtb-j97.img) == "apple,j97"`

---

## 4. Dokładne algorytmy dla każdego modułu

### 4.1 `DtbValidator.kt` (dokładne odwzorowanie parsera z `boot_system.sh`)

Wejście: `ByteArray dtb`. Wyjście: `String?` (wartość właściwości `compatible` węzła głównego).
Wszystkie liczby 32-bitowe są **big-endian (`uint32`)**.

1. Jeśli `dtb.size < 40`, zwróć `null`.
2. Odczytaj nagłówek FDT (10 × uint32 BE):
   - `magic = u32(0)` → musi być `0xd00dfeed`
   - `totalsize = u32(4)` → musi spełniać `totalsize > 0 && totalsize <= dtb.size`
   - `offStruct = u32(8)`
   - `offStrings = u32(12)`
   - `sizeStruct = u32(36)`
   - sprawdź: `offStruct + sizeStruct <= dtb.size` i `offStrings <= dtb.size`
3. Iteruj od `i = offStruct` dopóki `i + 8 <= offStruct + sizeStruct`:
   - `tag = u32(i); i += 4`
   - Jeśli `tag == 1` (`FDT_BEGIN_NODE`): znajdź bajt `0x00` od `i`; ustaw `i = align4(end + 1)` gdzie `align4(n) = (n + 3) and 3.inv()`.
   - Jeśli `tag == 2` (`FDT_END_NODE`): nic nie rób.
   - Jeśli `tag == 3` (`FDT_PROP`):
     - `len = u32(i); nameOff = u32(i + 4); i += 8`
     - `valStart = i; i = align4(i + len)`
     - odczytaj C-string nazwy z `offStrings + nameOff`
     - jeśli nazwa == `"compatible"`: zwróć pierwszy C-string z `dtb[valStart .. valStart + len)`
   - Jeśli `tag == 9` (`FDT_END`) lub inny: przerwij i zwróć `null`.

### 4.2 `libusbguard.so` (`native/usbguard/usbguard.c`)

Cel: rozwiązać problem opisany w `redditpost.md` — `system_server.UsbHostManager` (przez `inotify`
na `/dev/bus/usb`) i USB HAL przejmują iPada po resecie USB podczas przejść
`DFU (05ac:1227) ↔ Recovery (05ac:1281) ↔ m1n1 ↔ ADB (18d1:*)`.

#### Argumenty CLI:
`libusbguard.so --parent-pid <pid> --allow-vids 05ac,18d1 [--force-host auto|typec|dwc3|none]`

#### Komunikacja:
- Na **stdout** wypisuje pojedyncze linie JSON (każda zakończona `\n`, `fflush(stdout)` po każdej):
  - `{"event":"guard_ready","controller":"dwc3","path":"...","hal_stopped":["..."]}`
  - `{"event":"usb_authorized","dev":"1-1","vid":"05ac","pid":"1227"}`
  - `{"event":"guard_error","code":"...","msg":"..."}`
  - `{"event":"guard_restored","ok":true}`
- Na **stdin** czeka na komendę `STOP\n` lub EOF (zamknięcie pipe przez rodzica).

#### Dokładna sekwencja działania (nie zmieniaj kolejności):
1. **Zabezpieczenie przed crashami:**
   - `prctl(PR_SET_PDEATHSIG, SIGTERM)`
   - zarejestruj handler dla `SIGTERM`, `SIGINT`, `SIGHUP`, `SIGPIPE` ustawiający `volatile sig_atomic_t g_stop = 1`.
   - Jeśli `kill(parent_pid, 0) != 0` w pętli głównej, ustaw `g_stop = 1`.
2. **Zapisanie stanu oryginalnego (do tablicy w pamięci):**
   - dla każdego `/sys/bus/usb/devices/usb*/authorized_default` zapisz oryginalną wartość (`0`/`1`),
   - wykryj kontroler trybu host:
     1. `/sys/class/typec/port*/data_role` (zapisz aktualną rolę, np. `device`/`host`),
     2. `/sys/bus/platform/devices/*.dwc3/mode` (zapisz aktualny tryb),
     3. jeśli żadne nie istnieje i `--force-host auto`: loguj ostrzeżenie `controller=unknown` (nie wywalaj się od razu, spróbuj dalej jeśli kernel ma już tryb host z OTG).
   - wykryj aktywne usługi USB HAL: wykonaj `getprop` i znajdź wszystkie klucze pasujące do `init.svc.*usb*` których wartość to `running` (np. `vendor.usb-hal-1-3`, `vendor.usb-gadget-hal`), zapisz ich nazwy na liście `hal_list[]`.
3. **Uzbrojenie izolacji:**
   - zatrzymaj usługi z `hal_list[]` (`setprop ctl.stop <name>`),
   - zapisz `0` do każdego `/sys/bus/usb/devices/usb*/authorized_default`,
   - jeśli mamy ścieżkę `data_role` → zapisz `host`; jeśli `dwc3/mode` → zapisz `host`,
   - wypisz `{"event":"guard_ready", ...}`.
4. **Pętla `poll()` (timeout 250 ms) na 2 deskryptorach: `nl_fd` (`NETLINK_KOBJECT_UEVENT`) + `STDIN_FILENO`:**
   - w `nl_fd`: odbieraj komunikaty `ACTION=add` dla `SUBSYSTEM=usb` i `DEVTYPE=usb_device`.
   - z `DEVPATH` (np. `/devices/.../usb1/1-1`) odczytaj `/sys<DEVPATH>/idVendor` i `/sys<DEVPATH>/idProduct`.
   - jeśli `idVendor` znajduje się w `--allow-vids` (`05ac` lub `18d1`):
     - zapisz `1` do `/sys<DEVPATH>/authorized` (jeśli plik istnieje),
     - wypisz `{"event":"usb_authorized", ...}`.
   - na `STDIN_FILENO`: jeśli przyszło `STOP\n` lub `EOF` (`read() == 0`) → ustaw `g_stop = 1`.
5. **Blok `restore()` (wykonywany ZAWSZE przed `return`):**
   - przywróć wszystkie zapisane wartości `authorized_default` (domyślnie `1`),
   - przywróć oryginalny `data_role` / `dwc3/mode`,
   - uruchom wszystkie zatrzymane usługi z `hal_list[]` (`setprop ctl.start <name>`),
   - wypisz `{"event":"guard_restored","ok":true}` i wyjdź z kodem `0`.

**Uwaga:** Jeśli na danym telefonie `authorized_default` nie istnieje, zapisz ostrzeżenie w `guard_ready`
i polegaj na zatrzymanym USB HAL + natychmiastowej autoryzacji w `uevent`.

### 4.3 `libj97boot.so` (wydzielony kod Orchard, BEZ binarki `orchard`)

Cel: wykonać na Androidzie (`arm64-v8a`, Bionic) dokładnie to samo co:
1. `orchard devices`
2. `orchard --location <loc> dfu enter --wait 180`
3. `orchard --location <loc> run --ibss --kernel <k> --dtb <d> --initramfs <r> --bootargs "<args>" --timeout 180`

#### Co wyciąć z kodu źródłowego Orchard:
- **BRAĆ:** wykrywanie urządzeń USB Apple (`05ac:1227`, `05ac:1281`), przejście `recovery -> dfu`,
  przygotowanie i wysyłanie łańcucha `ibss` (`iBSS`, `iBEC`, device tree, trust cache, `m1n1`),
  przekazanie `kernel.gz` + `dtb-j97.img` + `ramdisk.cpio.gz` + `bootargs`, obsługę cache'u `boot-cache/`.
- **NIE BRAĆ:** CLI `clap` dla nieużywanych komend (`build`, `install`, `resize`, `fw`, `app`, `ssh-access`,
  `update`, `doctor`, `setup`, `podman`), zależności od `libudev` / `systemd` / `usbmuxd` / `glibc`.
- **Zamienić na Androida:** odkrywanie urządzeń USB robić przez skanowanie `/dev/bus/usb` (lub `libusb`
  z backendem `linux_usbfs` bez `libudev`: `--disable-udev`).

#### Kontrakt CLI dla `libj97boot.so`:
```text
# Tryb 1: lista urządzeń
libj97boot.so devices --json
# Wyjście:
# {"devices":[{"location":"1-1","mode":"dfu","vid":"05ac","pid":"1227"}]}

# Tryb 2: wejście z recovery do DFU
libj97boot.so dfu-enter --location <loc> --wait 180 --cache <boot-cache-dir>

# Tryb 3: uruchomienie m1n1 trasą ibss (odpowiednik boot_system.sh)
libj97boot.so run-ibss \
  --location <loc> \
  --cache <boot-cache-dir> \
  --kernel <kernel.gz> \
  --dtb <dtb-j97.img> \
  --initramfs <ramdisk.cpio.gz> \
  --bootargs "<BOOTARGS>" \
  --timeout 180
```

#### Protokół zdarzeń na stdout (JSON Lines, jedna linia = jedno zdarzenie):
```json
{"event":"stage","name":"preparing_m1n1","progress":10,"msg":"Preparing m1n1"}
{"event":"stage","name":"preparing_iboot","progress":20,"msg":"Preparing the patched iBoot"}
{"event":"stage","name":"entering_bootrom","progress":35,"msg":"Entering the boot ROM"}
{"event":"stage","name":"sending_ibss","progress":50,"msg":"Sending the patched iBSS"}
{"event":"stage","name":"waiting_ibss","progress":58,"msg":"Waiting for the iBSS"}
{"event":"stage","name":"sending_ibec","progress":68,"msg":"Sending the patched iBEC"}
{"event":"stage","name":"waiting_iboot","progress":76,"msg":"Waiting for the patched iBoot"}
{"event":"stage","name":"sending_dt","progress":84,"msg":"Sending the device tree"}
{"event":"stage","name":"sending_trustcache","progress":88,"msg":"Sending the trust cache"}
{"event":"stage","name":"sending_m1n1","progress":93,"msg":"Sending m1n1"}
{"event":"stage","name":"starting_m1n1","progress":98,"msg":"Starting m1n1"}
{"event":"done","code":0,"msg":"m1n1 started"}
```
- **Kody wyjścia `libj97boot.so`:**
  - `0` = pełny sukces
  - `11` = `m1n1` został wysłany i uruchomiony, ale urządzenie nie wróciło w obserwowany tryb Linux (w naszym przypadku **to normalne**, bo pojawia się ADB → przejdź do `WaitAdb`!)
  - inny kod != `0` i != `11` = błąd (wypisz `{"event":"error","code":X,"msg":"..."}`).

### 4.4 `AdbProbe.kt`

Używa `<nativeLibDir>/libadb.so` uruchamianego przez `su` z env:
`ADB_SERVER_SOCKET=tcp:127.0.0.1:5038` (i `HOME=<filesDir>/adb-home`, żeby miał gdzie zapisać klucze `adbkey`).

1. **`waitForAdb(timeoutSec = 120)`:**
   - co `2000 ms` uruchom: `libadb.so -L tcp:127.0.0.1:5038 devices -l`
   - sprawdź, czy którakolwiek linia zawiera `device:j97` **oraz** stan `device` (nie `offline`, nie `unauthorized`).
   - jeśli tak → zwróć `true` i zapisz serial (np. `<ADB_SERIAL>`).
2. **`waitForBootCompleted(serial, timeoutSec = 120)`:**
   - co `2000 ms` uruchom: `libadb.so -L tcp:127.0.0.1:5038 -s <serial> shell getprop sys.boot_completed`
   - usuń `\r` i białe znaki (`trim()`); jeśli wynik == `"1"` → zwróć `true`.
3. Na końcu sesji zatrzymaj własny serwer ADB: `libadb.so -L tcp:127.0.0.1:5038 kill-server` (w `finally`).

### 4.5 `PayloadManager.kt`

1. `importPayload(payloadUri, metaUri)`:
   - skopiuj `payload.bin` i `meta.json` do tymczasowego katalogu `files/payloads/.tmp/`,
   - sparsuj `meta.json`, policz `md5(payload.bin)` strumieniowo (bufor 64 KB — nie ładuj całego pliku 21 MB+ do RAM jako jeden `ByteArray`),
   - jeśli `md5` != `meta.payload_md5` → usuń `.tmp/` i rzuć błąd `PayloadMd5Mismatch`,
   - wytnij 3 wycinki przez `RandomAccessFile`:
     - `kernel.gz` z `(offset, size)` → sprawdź `md5`
     - `ramdisk.cpio.gz` z `(offset, size)` → sprawdź `md5`
     - `dtb-j97.img` z `(offset, size)` → sprawdź `md5` i `DtbValidator.readCompatible() == "apple,j97"`
   - atomowo przenieś `.tmp/` → `files/payloads/<id>/`.
2. `verifyInstalled(id)`: ponownie sprawdza istnienie, rozmiary, MD5 wszystkich 4 plików i `compatible == "apple,j97"`.

---

## 5. Maszyna stanów `BootOrchestrator.kt`

```text
IDLE
  └─[start()]→ PREFLIGHT
PREFLIGHT
  ├─ błąd (brak roota / bateria < 25% / zły payload / brak boot-cache) → FAILED
  └─ OK → ARM_USB_GUARD
ARM_USB_GUARD
  ├─ start libusbguard.so, czekaj max 10 s na event="guard_ready"
  ├─ błąd → RESTORE_USB → FAILED
  └─ OK → WAIT_DFU
WAIT_DFU (timeout 180 s, co 2 s: libj97boot.so devices --json)
  ├─ znaleziono mode=="recovery" → ENTER_DFU
  ├─ znaleziono mode=="dfu" → RUN_IBSS (zapamiętaj location!)
  ├─ timeout / cancel → RESTORE_USB → FAILED / CANCELLED
ENTER_DFU
  ├─ libj97boot.so dfu-enter --location <loc> --wait 180 --cache <dir>
  ├─ sukces → wróć do WAIT_DFU (sprawdź mode=="dfu")
  └─ błąd → RESTORE_USB → FAILED
RUN_IBSS (timeout 180 s)
  ├─ libj97boot.so run-ibss --location <loc> --cache <dir> --kernel ... --dtb ... --initramfs ... --bootargs ... --timeout 180
  ├─ kod wyjścia == 0 lub 11 → WAIT_ADB
  └─ inny kod wyjścia → sprawdź jeszcze WAIT_ADB przez 120 s (na wypadek opóźnionego przejścia),
     jeśli brak ADB → RESTORE_USB → FAILED
WAIT_ADB (timeout 120 s)
  ├─ znaleziono device:j97 → WAIT_BOOT_COMPLETED
  └─ timeout / cancel → RESTORE_USB → FAILED / CANCELLED
WAIT_BOOT_COMPLETED (timeout 120 s)
  ├─ sys.boot_completed == "1" → RESTORE_USB → DONE
  └─ timeout / cancel → RESTORE_USB → FAILED / CANCELLED
RESTORE_USB (ZAWSZE wykonywane w bloku finally!)
  ├─ wyślij "STOP\n" do stdin libusbguard.so, czekaj max 10 s na event="guard_restored"
  ├─ jeśli nadal żyje → SIGTERM, po 2 s SIGKILL
  └─ zatrzymaj własny serwer ADB (port 5038)
```

---

## 6. Ekrany UI (Jetpack Compose)

1. **`DashboardScreen`**:
   - Pasek statusu: Root (`OK` / `BRAK`), Bateria (`XX%`, blokada < 25%), Aktywny payload (`OK` / `BRAK` / `BŁĄD MD5`), `boot-cache` (`OK` / `BRAK`), Wykryte urządzenie (`Brak` / `DFU` / `Recovery` / `ADB j97`).
   - Przycisk główny **`Uruchom Androida`** — aktywny TYLKO gdy: `rootOk && batteryPct >= 25 && payloadOk && cacheOk && state == IDLE`.
   - Przyciski drugorzędne: `Importuj payload`, `Importuj boot-cache`, `Ustawienia`, `Logi`.
2. **`DfuAssistantDialog`** (pokazywany w stanie `WAIT_DFU` gdy nie wykryto urządzenia):
   - Krok 1 (10 s): „Przytrzymaj **Home + Power**” (wibracja na start).
   - Krok 2 (10 s): „Puść **Power**, dalej trzymaj **Home**” (podwójna wibracja przy zmianie).
   - Natychmiastowe zamknięcie dialogu, gdy `devices --json` wykryje `dfu`.
3. **`ProgressScreen`**:
   - Pasek postępu 0–100% + nazwa bieżącego etapu (`state` / `event.msg`) + stoper + przycisk **`Anuluj`**.
4. **`LogConsoleSheet`** (rozwijany):
   - Ostatnie 500 linii logu w czcionce monospace + przyciski `Kopiuj` i `Zapisz plik`.
5. **`SettingsScreen`**:
   - Pole edycji `BOOTARGS` (przycisk `Przywróć domyślne` wkleja `DEFAULT_BOOTARGS` z sekcji 1).
   - Wybór `USB force-host` (`auto` / `typec` / `dwc3` / `none`).
   - Timeouty (`wait_dfu`, `ibss`, `wait_adb`, `wait_boot`).

---

## 7. Atomowa checklista implementacji (wykonuj dokładnie w tej kolejności)

### Krok 1 — Skrypt pomocniczy na PC: `tools/make_payload_meta.py`
- **Cel:** z dowolnego pliku `m1n1-boot*.bin` wygenerować `meta.json` (sprawdzający `magic == 0xd00dfeed` i `compatible == "apple,j97"`).
- **Weryfikacja:** uruchomić na `out/m1n1-boot-touch-watchdog-20261218.bin` i potwierdzić, że MD5 zgadzają się z sekcją 1.

### Krok 2 — Wydzielenie kodu Orchard → `libj97boot.so` (bez binarki `orchard`)
- **Cel:** pobrać źródła Orchard Linux (zapisać commit hash i licencję w `native/j97boot/README.md`), usunąć zależności `libudev`/`glibc`/nieużywane podkomendy i skompilować ścieżkę `devices` / `dfu-enter` / `run-ibss` pod `aarch64-linux-android` (NDK).
- **Weryfikacja:** `file libj97boot.so` pokazuje `ELF 64-bit LSB ... ARM aarch64 ... Android`; brak odwołań do `libc.so.6` / `libudev.so` (`readelf -d libj97boot.so`).

### Krok 3 — Daemon `libusbguard.so`
- **Cel:** napisać `native/usbguard/usbguard.c` dokładnie wg sekcji 4.2 i skompilować przez CMake + Android NDK (`arm64-v8a`).
- **Weryfikacja:** na zrootowanym telefonie uruchomić przez `su`: po wpisaniu `STOP` na stdin ma wypisać `guard_ready` → `guard_restored`, a `adb`/ładowanie telefonu ma działać dalej.

### Krok 4 — Test CLI na telefonie (ZANIM napiszesz UI)
- **Cel:** wgrać `libj97boot.so`, `libusbguard.so`, `libadb.so`, `boot-cache/` i wycięte assety na telefon (do `/data/local/tmp/j97-test/` tylko na czas testu CLI).
- **Weryfikacja:** ręczny skrypt powtarza sekwencję: `usbguard` → `dfu` → `run-ibss` → `adb devices` (`device:j97`) → `sys.boot_completed=1`, a potem `STOP` do `usbguard`. Powtórzyć **5 razy pod rząd** bez restartu telefonu.

### Krok 5 — Szkielet projektu Android + `core/`
- **Cel:** utworzyć projekt Gradle (Kotlin, Compose, `minSdk 29`, `abiFilters += "arm64-v8a"`, `extractNativeLibs = true`, `libsu`), spakować `libj97boot.so`, `libusbguard.so`, `libadb.so` do `jniLibs/arm64-v8a/`, zaimplementować `Constants.kt`, `HashUtils.kt`, `DtbValidator.kt`, `PayloadManager.kt`, `BootCacheManager.kt`, `RootShell.kt`.
- **Weryfikacja:** testy jednostkowe JUnit dla `DtbValidator` (akceptuje `apple,j97`, odrzuca `apple,j71` i śmieci) oraz `HashUtils`/`PayloadManager` (odrzuca zmieniony bajt payloadu).

### Krok 6 — `UsbGuardClient`, `J97BootRunner`, `AdbProbe`, `BootOrchestrator`, `BootForegroundService`
- **Cel:** połączyć procesy natywne z maszyną stanów z sekcji 5 oraz `PARTIAL_WAKE_LOCK` + powiadomieniem foreground.
- **Weryfikacja:** anulowanie w trakcie `WAIT_DFU` oraz `kill -9` na procesie aplikacji **zawsze** wywołuje `restore()` w `libusbguard.so` i przywraca ładowanie telefonu.

### Krok 7 — UI Compose (sekcja 6) + test końcowy
- **Cel:** zbudować 5 ekranów z sekcji 6.
- **Weryfikacja:** instalacja APK, import payloadu + `boot-cache`, kliknięcie `Uruchom Androida`, wprowadzenie iPada w DFU → sukces (`sys.boot_completed=1`), działające ładowanie telefonu po zakończeniu.

---

## 8. Tabela częstych błędów (ściąga do debugowania)

| Objaw | Przyczyna | Rozwiązanie |
|---|---|---|
| `Permission denied` przy uruchomieniu `lib*.so` | Plik leży w `filesDir/` (W^X) albo `extractNativeLibs="false"` | Przenieść do `jniLibs/arm64-v8a/` i ustawić `android:extractNativeLibs="true"` |
| `library "libc.so.6" not found` | Binarka skompilowana pod glibc zamiast Bionic | Przekompilować z toolchainem Android NDK (`aarch64-linux-android`) |
| `usb_claim_interface` zwraca `-EBUSY` | Android `UsbHostManager` przechwycił urządzenie | Sprawdzić, czy `libusbguard.so` wypisał `guard_ready` **przed** podpięciem OTG i czy `authorized_default=0` zostało zapisane |
| Telefon przestał się ładować po teście | `libusbguard.so` nie wykonał `restore()` | Zrestartować usługi `init.svc.*usb*` i zapisać `1` do `usb*/authorized_default`; sprawdzić `PR_SET_PDEATHSIG` |
| `libj97boot.so` kończy się kodem `11` | Urządzenie już przeszło z DFU/m1n1 w ADB | **To nie błąd** — przejść do `WAIT_ADB` |
| Czarny ekran po starcie `m1n1` | Zły DTB (np. `apple,j71` zamiast `apple,j97`) | Sprawdzić `DtbValidator` i piny MD5 w `meta.json` |
| `adb` koliduje z `adbd` telefonu | Użyty domyślny port `5037` | Wymusić `ADB_SERVER_SOCKET=tcp:127.0.0.1:5038` we wszystkich wywołaniach |
| Nie widać urządzenia w `devices` | Kabel OTG podpięty przed uruchomieniem `UsbGuard` | Podpinać kabel dopiero w stanie `WAIT_DFU` |

---

## 9. Definicja ukończenia (wszystkie punkty muszą być spełnione)

1. W APK **nie ma** gotowej binarki `orchard` (jest tylko własny `libj97boot.so` zbudowany z kodu pod Bionic/NDK).
2. Aplikacja odmawia uruchomienia przy błędnym MD5 payloadu/assetów lub DTB != `apple,j97`.
3. Na zrootowanym telefonie z OTG jedno kliknięcie po ręcznym wejściu iPada w DFU kończy się `device:j97` i `sys.boot_completed=1`.
4. Po sukcesie, błędzie, anulowaniu i `kill -9` aplikacji ładowanie oraz USB telefonu działają bez restartu.
5. `boot-system` nie modyfikuje żadnej partycji iPada.
