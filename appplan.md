# Plan: aplikacja na zrootowany Android, która bootuje LineageOS na iPadzie mini 4 (J97)

Cel: telefon z Androidem (root) + kabel OTG zastępuje komputer w roli "bootloadera" dla naszego
**tethered** iPada. Aplikacja ma robić dokładnie to, co [scripts/boot_system.sh](scripts/boot_system.sh):
z trybu DFU uruchomić `m1n1` trasą `ibss`, załadować jądro, DTB `apple,j97` i ramdysk z payloadu,
a potem poczekać aż Android na iPadzie wstanie (`adb` + `sys.boot_completed=1`).

Źródła: [redditpost.md](redditpost.md) (t3ra1n / s3ra1n-usb: jak zmusić Androida, żeby nie
przechwytywał urządzenia Apple na USB), [scripts/boot_system.sh](scripts/boot_system.sh),
wcześniejszy szkic [booter plan](/home/user/.gemini/antigravity-cli/brain/927683f7-da94-48a5-a80e-a6a1a67f32ee/j97_android_booter_plan.md)
(oparty na Pongo/palera1n — **przestarzały**, bo na iPadzie ta droga zawodzi, patrz niżej).

> Aplikacja działa wyłącznie na własnym iPadzie użytkownika i tylko go uruchamia. Nie instaluje
> niczego na iOS, nie dotyka partycji iOS i nie wykonuje flashowania bez osobnego, jawnego wyboru.

---

## 1. Co dokładnie robi `boot_system.sh` (kroki do odtworzenia)

| # | Krok skryptu | Szczegóły |
|---|---|---|
| 1 | Konfiguracja | `PAYLOAD` = `out/m1n1-boot-touch-watchdog-20261218.bin`, `USB_LOCATION=1-4`, katalog assetów `~/.cache/j97-boot-assets` |
| 2 | Weryfikacja payloadu | MD5 payloadu `d0213611…` — inny plik = twardy błąd (żeby nie wystartować z złym DTB) |
| 3 | Wycięcie assetów z payloadu | `kernel.gz` @`0x63a2d2` (12 898 664 B, md5 `f33626a6…`), `ramdisk.cpio.gz` @`0x128743a` (1 722 681 B, md5 `77e82e59…`), `dtb-j97.img` @`0x39e146` (36 556 B, md5 `3a43445d…`) |
| 4 | Kontrola DTB | nagłówek FDT + `compatible == "apple,j97"` (błędny DTB `apple,j71` dawał czarny ekran) |
| 5 | Czekanie na DFU | `orchard devices` na `USB_LOCATION`; jeśli tryb `recovery` → `orchard dfu enter --wait 180`; limit 180 s; instrukcja przycisków (Home+Power ~10 s, puścić Power, trzymać Home ~10 s) |
| 6 | Start | `orchard --location <loc> run --ibss --kernel kernel.gz --dtb dtb-j97.img --initramfs ramdisk.cpio.gz --bootargs "<BOOTARGS>" --timeout 180` |
| 7 | Tolerancja kodu wyjścia | `orchard` kończy się kodem **11** ("did not show up in linux mode in time"), bo ADB pojawia się, gdy urządzenie nie jest już w żadnym obserwowanym trybie USB — to może być sukces |
| 8 | Czekanie na ADB | do 60×2 s: `adb devices -l` zawiera `device:j97` |
| 9 | Czekanie na system | do 60×2 s: `adb shell getprop sys.boot_completed` == `1` (zwykle ~19 s po ADB) |

Pełne `BOOTARGS` są w skrypcie (m.in. `androidboot.hardware=j97`, `androidboot.selinux=permissive`,
`sysctl.kernel.modprobe=/vendor/bin/modprobe_kernel`) i muszą trafić do aplikacji 1:1 jako stała
konfiguracji (z możliwością nadpisania w ustawieniach zaawansowanych).

Trasa `--ibss` jest wybrana celowo: działa bez iPadOS i bez Pongo; trasa Pongo/`palera1n -lp`
zawiodła, gdy iPad był w iBoot Recovery (`05ac:1281`) lub nie startował Pongo (notes.md,
sekcja "boot diagnosis, successful ibss boot").

---

## 2. Najważniejsza decyzja architektoniczna: bez binarki `orchard`, tylko własna biblioteka zbudowana z kodu

Nie dołączamy gotowej binarki `orchard` (ani w wersji x86-64, ani aarch64, ani w chroot/proot).
Zamiast tego **adaptujemy/wykorzystujemy kod źródłowy** z repozytorium Orchard Linux (oraz ewentualnych
bibliotek pomocniczych, po sprawdzeniu ich licencji) i **kompilujemy własny moduł natywny** dla
`aarch64-linux-android` (`jniLibs/arm64-v8a/libj97boot.so`), który realizuje dokładnie tę samą
sekwencję co `orchard run --ibss`:

| Moduł w `libj97boot.so` | Rola (odpowiednik logiki w kodzie Orchard) |
|---|---|
| `usb_transport` | Bezpośredni dostęp do `/dev/bus/usb/BBB/DDD` (root) przez `libusb` / `usbdevfs`, wyszukiwanie urządzenia po `VID:PID` (`05ac:1227` DFU, `05ac:1281` Recovery) i śledzenie go po resecie USB |
| `asset_loader` | Rozpakowanie/weryfikacja payloadu (`kernel.gz`, `ramdisk.cpio.gz`, `dtb-j97.img`), sprawdzenie nagłówka FDT i `compatible == "apple,j97"` oraz spakowanie ich z `BOOTARGS` dla `m1n1` |
| `ibss_stage` | Logika z kodu Orchard odpowiedzialna za przygotowanie i wysłanie etapów startowych (`iBSS`, `iBEC`, device tree, trust cache, `m1n1`) oraz przekazanie sterowania do `m1n1` |
| `boot_status` | Raportowanie postępu każdego etapu (callback / JSON po stdout lub pipe do Kotlin) i tolerancja braku powrotu urządzenia w tryb Linux (odpowiednik kodu wyjścia `11` z `boot_system.sh`) |

Zalety tego podejścia:
- **Zero zewnętrznych binarek CLI** w APK — wszystko jest zbudowane z kodu w jednym projekcie (Rust/C + Android NDK) i linkowane pod Bionic (`arm64-v8a`), bez zależności od glibc.
- **Mniejszy rozmiar** — nie ciągniemy podsystemów Orchard, których nie potrzebujemy (`build`, `app`, `fw`, `resize`, `install`, `ssh-access`, `podman`).
- **Pełna kontrola nad USB i timeoutami** — integracja bezpośrednio z `UsbGuard` i łatwiejsza obsługa rozłączeń na Androidzie.

Pliki pomocnicze (odpowiednik danych z `~/.cache/orchard`, potrzebne dla etapu `ibss` / `m1n1`):
- przechowujemy w katalogu prywatnym aplikacji (`/data/data/<pkg>/files/boot-cache/`),
- użytkownik importuje je raz z komputera (opcja **"Importuj pliki startowe"**) albo aplikacja weryfikuje sumy SHA-256 i zgłasza, których brakuje.
- Po imporcie aplikacja działa całkowicie **offline**.

Pierwsze zadanie Etapu 0: pobrać kod źródłowy Orchard (sprawdzić licencję każdego wykorzystywanego
modułu), wyodrębnić wyłącznie ścieżkę `devices` / `dfu enter` / `run --ibss` oraz sprawdzić jej
kompilację cross dla `aarch64-linux-android` z Android NDK.

---

## 3. Problem USB na Androidzie (wnioski z redditpost.md)

Podczas sekwencji DFU iPad kilka razy się resetuje i zmienia PID. Android w tym czasie próbuje go
"przejąć":

- USB HAL (`android.hardware.usb`) i `system_server.UsbHostManager` (inotify na `/dev/bus/usb`),
- po resecie urządzenie jest zajęte, zanim klient zdąży je otworzyć → sekwencja się wywala.

Rozwiązanie z t3ra1n (moduł Magisk `s3ra1n-usb`), które odtwarzamy w aplikacji jako **`UsbGuard`**
(binarka natywna uruchamiana przez `su`):

1. wymuszenie roli **host** na porcie (Type-C `data_role` / `*.dwc3/mode`; profile per SoC),
2. na czas operacji: zatrzymanie USB HAL (`init.svc.*usb*`) i `authorized_default=0` na root hubach,
3. autoryzacja tylko urządzeń Apple (`idVendor=05ac`) — nasłuch `NETLINK_KOBJECT_UEVENT`
   zamiast pętli co 20 ms z t3ra1n,
4. **fail-safe**: gdy aplikacja padnie / zostanie zabita / kabel wyjęty, daemon (`PR_SET_PDEATHSIG` +
   watchdog) przywraca `authorized_default=1`, rolę portu i usługi HAL — bez utraty ładowania i bez
   restartu telefonu (znane błędy t3ra1n: zepsute ładowanie po wielu próbach, 2 minuty "restore").

Ograniczenie: t3ra1n potwierdzono tylko na Qualcomm DWC3; MediaTek nieprzetestowany.
Aplikacja ma wykrywać kontroler i w razie nieznanego odmawiać z czytelnym komunikatem.

---

## 4. Architektura aplikacji

```
J97 Booter (Kotlin + Jetpack Compose)
├── ui/            Dashboard, asystent DFU, konsola logów, ustawienia
├── service/       BootForegroundService (PARTIAL_WAKE_LOCK, powiadomienie z postępem)
├── core/
│   ├── PayloadManager   import m1n1-boot.bin, weryfikacja MD5/SHA-256, wycięcie kernel/ramdisk/dtb
│   ├── DtbValidator     FDT magic + compatible == "apple,j97"
│   ├── BootOrchestrator maszyna stanów (pkt 5), timeouty, anulowanie
│   ├── BootEngineRunner uruchomienie własnego `libj97boot.so` przez su (bez binarki orchard), parsowanie zdarzeń postępu
│   ├── UsbGuardClient   start/stop libusbguard, heartbeat
│   ├── AdbProbe         wykrycie `device:j97` i `sys.boot_completed` (adb arm64 z jniLibs)
│   └── RootShell        libsu / su; wykrycie Magisk/KernelSU/APatch
└── jniLibs/arm64-v8a/ libj97boot.so (zbudowane z kodu Orchard), libusbguard.so, libadb.so
```

Dane na telefonie (`/data/data/<pkg>/files`): `payloads/<nazwa>/{payload.bin, kernel.gz, ramdisk.cpio.gz,
dtb-j97.img, meta.json}`, `boot-cache/` (jednorazowy import plików potrzebnych dla etapu `ibss` / `m1n1`), `logs/`.

`meta.json` przechowuje piny z pkt 1 (offsety, rozmiary, MD5) — **dla każdego nowego payloadu**
trzeba je zaktualizować; aplikacja ma tryb "wykryj sekcje" tylko jako podpowiedź, a uruchomienie
bez zgodnych pinów jest blokowane (tak jak w skrypcie).

---

## 5. Maszyna stanów `BootOrchestrator` (odpowiednik skryptu)

```mermaid
stateDiagram-v2
    [*] --> Preflight
    Preflight --> NeedAssets: brak/niezgodny payload lub pliki boot-cache
    Preflight --> ArmGuard: root OK, payload OK, bateria >= 25 %
    ArmGuard --> WaitDfu: UsbGuard aktywny, port w trybie host
    WaitDfu --> EnterDfu: tryb recovery (05ac:1281)
    EnterDfu --> WaitDfu: przejście recovery -> DFU (limit 180 s)
    WaitDfu --> RunIbss: tryb dfu na wybranej lokalizacji USB
    WaitDfu --> Failed: timeout 180 s
    RunIbss --> WaitAdb: libj97boot kończy etap ibss (sukces lub odpowiednik kodu 11)
    RunIbss --> Failed: inny błąd i brak ADB po 120 s
    WaitAdb --> WaitBoot: adb devices zawiera device:j97 (<=120 s)
    WaitBoot --> Done: sys.boot_completed == 1 (<=120 s)
    WaitBoot --> Failed: timeout
    Done --> [*]
    Failed --> RestoreUsb
    Done --> RestoreUsb
    RestoreUsb --> [*]
```

Szczegóły kroków:

- **Preflight:** root (`su -c id`), kontroler USB rozpoznany, wolne miejsce, MD5 payloadu i
  pociętych assetów, DTB `apple,j97`, obecność plików w `boot-cache/`, poziom baterii telefonu
  (iPad pobiera prąd przez OTG) i stan ładowania.
- **WaitDfu:** asystent DFU z odliczaniem i wibracją (Home+Power ~10 s → puścić Power → Home ~10 s);
  timer przerywany w chwili pojawienia się DFU na magistrali; lokalizacja USB wykrywana automatycznie
  (`1-4` ze skryptu to tylko wartość domyślna z PC).
- **RunIbss:** własny `libj97boot.so` wykonuje logikę równoważną `run --ibss --kernel … --dtb … --initramfs … --bootargs … --timeout 180`.
  Zdarzenia (`ibss: Preparing m1n1 → … → Starting m1n1`) pokazywane na żywo jako pasek postępu.
- **Kod 11 ≠ błąd:** jeśli po przekazaniu sterowania do `m1n1` urządzenie zniknie z trybów DFU/m1n1/Linux,
  nie przerywamy, tylko przechodzimy do `WaitAdb`.
- **WaitAdb/WaitBoot:** ADB hosta uruchamiamy po stronie telefonu (`libadb.so` z własnym
  `ADB_SERVER_SOCKET`, port inny niż domyślny, żeby nie kolidować z `adbd` telefonu).
- **RestoreUsb:** zawsze, także przy błędzie/anulowaniu — przywrócenie stosu USB telefonu
  (patrz `UsbGuard`).

---

## 6. Ekrany

1. **Dashboard:** status na żywo (`Brak iPada` / `DFU` / `Recovery` / `m1n1` / `ADB j97`),
   aktywny payload (nazwa, data, MD5 OK/BŁĄD), root OK, bateria; duży przycisk **"Uruchom Androida"**.
2. **Asystent DFU:** modal z krokami i odliczaniem.
3. **Postęp:** etapy ibss + `WaitAdb`/`WaitBoot` + stoper (typowo ~25–45 s od DFU do ADB, ~19 s do
   `boot_completed`).
4. **Logi:** strumień z `libj97boot`, `usbguard`, `adb`; "Kopiuj/Eksportuj"; zapis do `logs/`.
5. **Ustawienia:** import payloadu i plików `boot-cache/`, `BOOTARGS` (domyślne z pkt 1),
   lokalizacja USB (auto/ręcznie), timeouty, profil kontrolera USB.

---

## 7. Poza zakresem pierwszej wersji (opcjonalnie później)

- **Recovery** (`m1n1-recovery.bin`) i **instalacja przez `fastbootd`** (`system.img`, `vendor.img`) —
  analogicznie do `boot_recovery.sh`/[INSTRUKCJA.md](INSTRUKCJA.md); dodać dopiero po stabilnym
  "Uruchom Androida". Instalacja `userdata`/`metadata` wymaga podwójnego potwierdzenia.
- Pobieranie payloadów z sieci (na razie tylko import lokalny).
- Tryb bez roota: sam `adb`/`fastbootd` przez `UsbManager`; **DFU/ibss bez roota nie jest planowane**
  (potrzebny dostęp do surowego USB niezależnie od HAL).

---

## 8. Etapy

| Etap | Zakres | Kryterium odbioru |
|---|---|---|
| **0. Rozpoznanie kodu** | Przejrzeć kod źródłowy Orchard (sprawdzić licencję), wydzielić ścieżkę `devices` / `dfu enter` / `run --ibss` i zbudować ją jako `libj97boot.so` dla `aarch64-linux-android` z NDK (bez gotowej binarki `orchard`) | Kompilacja `libj97boot.so` kończy się czysto; test CLI na telefonie (`su`) wykrywa iPada w DFU |
| **1. Rdzeń natywny** | `libusbguard` (uevent + watchdog), dokończenie `libj97boot.so` i pakowanie `libadb.so`, skrypt testowy odtwarzający `boot_system.sh` | Skrypt na telefonie powtarza 5 bootów z rzędu (`DFU → ADB j97 → boot_completed=1`), ładowanie telefonu działa po każdym |
| **2. Aplikacja** | Kotlin/Compose, `PayloadManager` z pinami MD5, `BootOrchestrator`, serwis, asystent DFU, logi | Jednoklikowy start Androida z APK; poprawny restore USB po anulowaniu i po crashu aplikacji |
| **3. Odporność** | Profile kontrolerów (Qualcomm DWC3, potem inne), obsługa kodu 11, retry DFU, czytelne błędy | Stabilne 20 prób bez restartu telefonu |
| **4. Opcje dodatkowe** | Recovery + fastboot install (pkt 7) | Aktualizacja `system.img`/`vendor.img` z ZIP-a i auto-boot |

---

## 9. Ryzyka i pytania otwarte

1. **Zależności kodu Orchard przy cross-kompilacji na Androida (Bionic / NDK):** część kodu może
   zakładać glibc, `udev` albo zewnętrzne narzędzia CLI — trzeba je zastąpić prostym skanowaniem
   `/dev/bus/usb` + `NETLINK_KOBJECT_UEVENT` i wbudować logikę w `libj97boot.so` (sprawdzić też licencję).
2. **SoC telefonu-hosta i menedżer roota** (Magisk/KernelSU/APatch) — decyduje o profilu sysfs.
   Znana, potwierdzona konfiguracja t3ra1n: Snapdragon 820 + AOSP 13 GSI + Magisk.
3. **Timing DFU/reset USB** na kontrolerach innych niż DWC3 — nieprzetestowane.
4. **Rozmiar importowanych plików `boot-cache/`** i zgodność wersji ze schematem `m1n1` — piny wersji w `meta.json`.
5. **Zasilanie:** iPad po OTG obciąża baterię telefonu; powyżej niskiego poziomu baterii blokujemy start.
6. **Payload się zmienia** po każdym buildzie: piny offsetów/MD5 trzeba odświeżać (skrypt
   pomocniczy na PC generujący `meta.json` z `m1n1-boot*.bin`).
7. **Konsekwencje błędu:** zawieszony iPad wymaga ręcznego DFU (przyciski) — aplikacja nie może
   tego zautomatyzować, więc komunikaty i timeouty muszą to jasno mówić.

---

## 10. Definicja ukończenia

- Z zainstalowanego APK, na zrootowanym telefonie z OTG, jedno kliknięcie po ręcznym wejściu iPada w
  DFU kończy się `adb devices` = `<ADB_SERIAL> … device:j97` i `sys.boot_completed=1`.
- Po sukcesie, błędzie, anulowaniu i zabiciu aplikacji USB oraz ładowanie telefonu działają bez restartu.
- Aplikacja odmawia startu przy niezgodnym payloadzie/DTB.
