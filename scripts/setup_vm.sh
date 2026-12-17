#!/usr/bin/env bash
set -euo pipefail

# J97 build VM layout:
#   /mnt/build   -> persistent pd-balanced disk (source tree, patches, ccache)
#   /mnt/scratch -> 2x local NVMe in RAID-0 (out/, host-tool build tree, swap)
# Local NVMe is wiped whenever the spot VM stops; /mnt/build survives.

export DEBIAN_FRONTEND=noninteractive

echo "[1/9] Updating apt and installing LineageOS 24 + kernel + m1n1 build dependencies..."
sudo apt-get update -y
sudo apt-get install -y \
  bc bison build-essential ccache curl flex g++-multilib gcc-multilib \
  git git-lfs gnupg gperf imagemagick lib32z1-dev libelf-dev \
  liblz4-tool libsdl1.2-dev libssl-dev libxml2 libxml2-utils lzop \
  pngcrush rsync schedtool squashfs-tools xsltproc zip zlib1g-dev \
  python-is-python3 python3-pip python3-venv protobuf-compiler \
  mdadm jq tmux unzip fontconfig openjdk-21-jdk libncurses6 libtinfo6 \
  clang lld llvm device-tree-compiler cpio zstd \
  dosfstools e2fsprogs mtools pkg-config python3-mako ninja-build \
  llvm-18-dev libclang-cpp18-dev libclang-18-dev libllvmspirvlib-18-dev glslang-tools

echo "[2/9] Mounting persistent source disk at /mnt/build..."
SRC_DISK=/dev/disk/by-id/google-src-disk
if [ ! -e "$SRC_DISK" ]; then
  echo "ERROR: persistent source disk (google-src-disk) is not attached!" >&2
  exit 1
fi
sudo mkdir -p /mnt/build
if ! sudo blkid "$SRC_DISK" >/dev/null 2>&1; then
  sudo mkfs.ext4 -F -m 0 -E lazy_itable_init=0,lazy_journal_init=0 -L j97-src "$SRC_DISK"
fi
SRC_UUID=$(sudo blkid -s UUID -o value "$SRC_DISK")
mountpoint -q /mnt/build || sudo mount "UUID=$SRC_UUID" /mnt/build
if ! grep -q "$SRC_UUID" /etc/fstab; then
  echo "UUID=$SRC_UUID /mnt/build ext4 defaults,noatime,nofail 0 2" | sudo tee -a /etc/fstab >/dev/null
fi

echo "[3/9] Creating 750 GB NVMe RAID-0 scratch at /mnt/scratch..."
sudo mkdir -p /mnt/scratch
if ! mountpoint -q /mnt/scratch; then
  NVME_DEVS=()
  for dev in /dev/nvme*n*; do
    [ -b "$dev" ] || continue
    if lsblk -no MOUNTPOINT "$dev" | grep -q '^/'; then
      continue
    fi
    NVME_DEVS+=("$dev")
  done
  echo "Detected scratch NVMe devices: ${NVME_DEVS[*]}"
  if [ "${#NVME_DEVS[@]}" -ge 2 ]; then
    sudo mdadm --create --verbose /dev/md0 --level=0 --raid-devices="${#NVME_DEVS[@]}" "${NVME_DEVS[@]}" --run --force
    sudo mkfs.ext4 -F -m 0 -E lazy_itable_init=0,lazy_journal_init=0 /dev/md0
    sudo mount -o noatime /dev/md0 /mnt/scratch
  elif [ "${#NVME_DEVS[@]}" -eq 1 ]; then
    sudo mkfs.ext4 -F -m 0 "${NVME_DEVS[0]}"
    sudo mount -o noatime "${NVME_DEVS[0]}" /mnt/scratch
  else
    echo "ERROR: No local NVMe SSDs detected!" >&2
    exit 1
  fi
fi

echo "[4/9] Creating 64 GB swapfile on NVMe scratch..."
if ! swapon --show | grep -q '/mnt/scratch/swapfile'; then
  sudo fallocate -l 64G /mnt/scratch/swapfile
  sudo chmod 600 /mnt/scratch/swapfile
  sudo mkswap /mnt/scratch/swapfile
  sudo swapon /mnt/scratch/swapfile
fi

echo "[5/9] Creating build directories and out/ bind mount..."
sudo mkdir -p /mnt/build/{ccache,lineage,logs,kernel,out-j97,patches-j97} \
              /mnt/scratch/{lineage-out,mesa-host-tools}
if [ -d /mnt/build/lineage ]; then
  sudo mkdir -p /mnt/build/lineage/out
  mountpoint -q /mnt/build/lineage/out || sudo mount --bind /mnt/scratch/lineage-out /mnt/build/lineage/out
fi
sudo chown -R "$USER:$USER" /mnt/build /mnt/scratch

echo "[6/9] Installing repo tool and configuring git & ccache..."
sudo curl -fsSL https://storage.googleapis.com/git-repo-downloads/repo -o /usr/local/bin/repo
sudo chmod a+rx /usr/local/bin/repo

git config --global user.name "LineageOS Builder"
git config --global user.email "builder@localhost"
git config --global color.ui false
git lfs install

mkdir -p /mnt/build/ccache
export CCACHE_DIR=/mnt/build/ccache
ccache -M 30G

echo "[7/9] Installing Meson (>= 1.4, Ubuntu 24.04 ships 1.3)..."
if ! meson --version 2>/dev/null | awk '{exit !($1 >= 1.4)}'; then
  python3 -m pip install --break-system-packages --quiet "meson>=1.4,<1.8"
  sudo ln -sf "$HOME/.local/bin/meson" /usr/local/bin/meson
fi
meson --version

echo "[8/10] Installing boot-time scratch setup service..."
if [ -f "$(dirname "$0")/setup_scratch.sh" ]; then
  sudo install -m 0755 "$(dirname "$0")/setup_scratch.sh" /usr/local/sbin/j97-scratch.sh
  sudo tee /etc/systemd/system/j97-scratch.service >/dev/null <<'EOF'
[Unit]
Description=J97 ephemeral scratch (NVMe RAID0, out bind mount, swap)
After=local-fs.target mnt-build.mount
RequiresMountsFor=/mnt/build
Before=multi-user.target

[Service]
Type=oneshot
ExecStart=/usr/local/sbin/j97-scratch.sh
RemainAfterExit=yes

[Install]
WantedBy=multi-user.target
EOF
  sudo systemctl daemon-reload
  sudo systemctl enable j97-scratch.service >/dev/null
fi

echo "[9/10] Installing idle auto-stop timer (poweroff after 1h without activity)..."
if [ -f "$(dirname "$0")/autostop.sh" ]; then
  sudo install -m 0755 "$(dirname "$0")/autostop.sh" /usr/local/sbin/j97-autostop.sh
  sudo tee /etc/systemd/system/j97-autostop.service >/dev/null <<'EOF'
[Unit]
Description=Stop the j97 build VM after an hour without activity
After=network-online.target

[Service]
Type=oneshot
ExecStart=/usr/local/sbin/j97-autostop.sh
EOF
  sudo tee /etc/systemd/system/j97-autostop.timer >/dev/null <<'EOF'
[Unit]
Description=Periodically check whether the j97 build VM is still in use

[Timer]
OnBootSec=15min
OnUnitActiveSec=5min
AccuracySec=1min
Unit=j97-autostop.service

[Install]
WantedBy=timers.target
EOF
  sudo systemctl daemon-reload
  sudo systemctl enable --now j97-autostop.timer >/dev/null
  # Do not count the current setup run as an hour of idleness.
  sudo mkdir -p /var/lib/j97-autostop
  date +%s | sudo tee /var/lib/j97-autostop/last-activity >/dev/null
fi

echo "[10/10] Verification:"
df -h / /mnt/build /mnt/scratch
free -h
nproc
echo "VM setup completed successfully."
