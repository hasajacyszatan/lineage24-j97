
#!/usr/bin/env bash

set -Eeuo pipefail

VERSION="0.173.0"
CODEX_HOME="${CODEX_HOME:-$HOME/.codex}"
BIN_DIR="${CODEX_INSTALL_DIR:-$HOME/.local/bin}"

log()  { printf '\033[1;32m[INFO]\033[0m %s\n' "$*"; }
warn() { printf '\033[1;33m[WARN]\033[0m %s\n' "$*" >&2; }
die()  { printf '\033[1;31m[ERROR]\033[0m %s\n' "$*" >&2; exit 1; }

trap 'die "Błąd w linii $LINENO. Instalacja przerwana."' ERR

# --------------------------------------------------
# 1. Sprawdzenie wymagań
# --------------------------------------------------

[[ "$EUID" -ne 0 ]] || die "Uruchom skrypt jako zwykły użytkownik, bez sudo."
[[ -n "$HOME" ]] || die "Zmienna HOME jest pusta."

for cmd in curl tar realpath mktemp; do
    command -v "$cmd" >/dev/null 2>&1 ||
        die "Brakuje wymaganej komendy: $cmd"
done

CODEX_HOME="$(realpath -m "$CODEX_HOME")"
BIN_DIR="$(realpath -m "$BIN_DIR")"

STANDALONE_ROOT="$CODEX_HOME/packages/standalone"
PACKAGES_DIR="$CODEX_HOME/packages"

# Nie pozwalaj usuwać danych przez dowiązania
# prowadzące poza katalog Codex.

PACKAGES_REAL="$(realpath -m "$PACKAGES_DIR")"

case "$PACKAGES_REAL" in
    "$CODEX_HOME"/*) ;;
    *) die "Katalog packages wskazuje poza CODEX_HOME. Przerywam." ;;
esac

if [[ -L "$STANDALONE_ROOT" ]]; then
    die "Katalog standalone jest dowiązaniem symbolicznym. Przerywam."
fi

BIN_PATH="$BIN_DIR/codex"

log "Docelowa wersja: $VERSION"
log "CODEX_HOME: $CODEX_HOME"
log "Katalog binarny: $BIN_DIR"

# --------------------------------------------------
# 2. Zatrzymanie działających procesów
# --------------------------------------------------

if pgrep -u "$UID" -x codex >/dev/null 2>&1; then
    warn "Wykryto działający proces Codex."
    warn "Zamknij aktywne sesje Codex i uruchom skrypt ponownie."
    exit 1
fi

# --------------------------------------------------
# 3. Bezpieczne usunięcie starego standalone
# --------------------------------------------------

if [[ -L "$BIN_PATH" ]]; then

    RESOLVED_BIN="$(realpath -m "$BIN_PATH")"

    case "$RESOLVED_BIN" in
        "$STANDALONE_ROOT"/*)
            log "Usuwanie dowiązania starej instalacji..."
            rm -- "$BIN_PATH"
            ;;
        *)
            die "codex wskazuje na inną instalację: $RESOLVED_BIN"
            ;;
    esac

elif [[ -e "$BIN_PATH" ]]; then

    die "$BIN_PATH nie jest dowiązaniem standalone. Nie usuwam obcego pliku."

else
    log "Nie znaleziono dowiązania binarnego."
fi

if [[ -d "$STANDALONE_ROOT" ]]; then
    log "Usuwanie poprzednich pakietów standalone..."
    rm -rf -- "$STANDALONE_ROOT"
fi

hash -r

# --------------------------------------------------
# 4. Pobranie oficjalnego instalatora
# --------------------------------------------------

TMP_DIR="$(mktemp -d)"
trap 'rm -rf -- "$TMP_DIR"' EXIT

INSTALLER="$TMP_DIR/install.sh"

log "Pobieranie oficjalnego instalatora OpenAI..."

curl --fail --silent --show-error --location \
    --retry 4 \
    --retry-delay 2 \
    --connect-timeout 15 \
    --max-time 120 \
    https://chatgpt.com/codex/install.sh \
    -o "$INSTALLER"

[[ -s "$INSTALLER" ]] || die "Pobrany instalator jest pusty."

log "Instalator pobrany poprawnie."

# --------------------------------------------------
# 5. Instalacja konkretnej wersji
# --------------------------------------------------

log "Instalowanie Codex CLI $VERSION..."

CODEX_RELEASE="$VERSION" \
CODEX_NON_INTERACTIVE=true \
CODEX_HOME="$CODEX_HOME" \
CODEX_INSTALL_DIR="$BIN_DIR" \
sh "$INSTALLER" --release "$VERSION"

# --------------------------------------------------
# 6. Weryfikacja instalacji
# --------------------------------------------------

[[ -x "$BIN_PATH" ]] ||
    die "Nie znaleziono wykonywalnego pliku $BIN_PATH"

INSTALLED_VERSION="$("$BIN_PATH" --version 2>&1)"

log "Zainstalowana wersja: $INSTALLED_VERSION"

if [[ "$INSTALLED_VERSION" != *"$VERSION"* ]]; then
    die "Wersja nie zgadza się z oczekiwaną $VERSION"
fi

# --------------------------------------------------
# 7. Kontrola PATH
# --------------------------------------------------

export PATH="$BIN_DIR:$PATH"
hash -r

ACTIVE_BIN="$(command -v codex)"

if [[ "$ACTIVE_BIN" != "$BIN_PATH" ]]; then
    die "Powłoka uruchamia inną instalację: $ACTIVE_BIN"
fi

# --------------------------------------------------
# 8. Zakończenie
# --------------------------------------------------

log "=========================================="
log "Codex CLI zainstalowany poprawnie!"
log "Wersja: $INSTALLED_VERSION"
log "Lokalizacja: $BIN_PATH"
log "=========================================="

log "Konfiguracja użytkownika została zachowana."
log "Uruchom: codex"

