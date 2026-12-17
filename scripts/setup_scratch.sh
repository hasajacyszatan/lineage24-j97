#!/usr/bin/env bash
# Recreates the ephemeral scratch area after a spot VM stop:
#   - NVMe RAID-0 at /mnt/scratch
#   - /mnt/build/lineage/out bind-mounted onto scratch
#   - 64 GB swapfile on scratch
# Runs from j97-scratch.service at boot; safe to run by hand (idempotent).
set -euo pipefail

mkdir -p /mnt/scratch

if ! mountpoint -q /mnt/scratch; then
  devs=()
  for d in /dev/nvme*n*; do
    [ -b "$d" ] || continue
    if lsblk -no MOUNTPOINT "$d" | grep -q '^/'; then
      continue
    fi
    devs+=("$d")
  done
  if [ "${#devs[@]}" -ge 2 ]; then
    mdadm --create /dev/md0 --level=0 --raid-devices="${#devs[@]}" "${devs[@]}" --run --force || true
    blkid /dev/md0 >/dev/null 2>&1 || mkfs.ext4 -F -m 0 /dev/md0
    mount -o noatime /dev/md0 /mnt/scratch
  elif [ "${#devs[@]}" -eq 1 ]; then
    blkid "${devs[0]}" >/dev/null 2>&1 || mkfs.ext4 -F -m 0 "${devs[0]}"
    mount -o noatime "${devs[0]}" /mnt/scratch
  else
    echo "j97-scratch: no local NVMe devices found" >&2
    exit 1
  fi
fi

mkdir -p /mnt/scratch/lineage-out /mnt/scratch/mesa-host-tools

if [ -d /mnt/build/lineage ]; then
  mkdir -p /mnt/build/lineage/out
  mountpoint -q /mnt/build/lineage/out || mount --bind /mnt/scratch/lineage-out /mnt/build/lineage/out
fi

if ! swapon --show | grep -q '/mnt/scratch/swapfile'; then
  [ -f /mnt/scratch/swapfile ] || fallocate -l 64G /mnt/scratch/swapfile
  chmod 600 /mnt/scratch/swapfile
  mkswap /mnt/scratch/swapfile
  swapon /mnt/scratch/swapfile
fi

chown <USER>:<USER> /mnt/scratch 2>/dev/null || true
