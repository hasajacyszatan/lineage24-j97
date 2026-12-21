/*
 * libj97boot.so - Orchard-compatible Apple USB device discovery, DFU and
 * recovery helpers for J97 Booter.
 *
 * The USB / DFU / recovery wire logic is derived from OrchardLinux/tools
 * (GPL-2.0-or-later, commit 671b12fcabdbcb51b2aef3c84ed62e6c84af3f13):
 *   crates/usb/src/dfu.rs        (DFU transfer ordering, suffix/CRC, states)
 *   crates/usb/src/wire.rs       (control requests)
 *   crates/runtime/src/ibss.rs   (ibss stages and recovery protocol)
 *   crates/cli/src/commands/devices.rs, dfu.rs, run.rs
 * It is reimplemented in C for Bionic/NDK (no libudev, no glibc, no clap,
 * and no bundled orchard binary).  See README.md in this directory.
 *
 * SPDX-License-Identifier: GPL-2.0-or-later
 */
#define _GNU_SOURCE
#include <dirent.h>
#include <errno.h>
#include <fcntl.h>
#include <linux/usbdevice_fs.h>
#include <limits.h>
#include <stdbool.h>
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/ioctl.h>
#include <sys/stat.h>
#include <sys/types.h>
#include <time.h>
#include <unistd.h>

/* ---------- Orchard dfu.rs constants ---------- */
#define DFU_BLOCK 0x800
#define DFU_DNLOAD 1
#define DFU_UPLOAD 2
#define DFU_GETSTATUS 3
#define DFU_CLRSTATUS 4
#define DFU_GETSTATE 5
#define DFU_ABORT 6
#define DFU_IDLE 2
#define DFU_DOWNLOAD_BUSY 4
#define DFU_DOWNLOAD_IDLE 5
#define DFU_ERROR 10

static const uint8_t DFU_SUFFIX[12] = {
    0xff, 0xff, 0xff, 0xff, 0xac, 0x05, 0x00, 0x01, 0x55, 0x46, 0x44, 0x10
};

/* ---------- JSON helpers ---------- */
static void json_string(FILE *out, const char *s) {
    fputc('"', out);
    if (s) {
        for (const unsigned char *p = (const unsigned char *)s; *p; p++) {
            switch (*p) {
                case '"': fputs("\\\"", out); break;
                case '\\': fputs("\\\\", out); break;
                case '\n': fputs("\\n", out); break;
                case '\r': fputs("\\r", out); break;
                case '\t': fputs("\\t", out); break;
                default:
                    if (*p < 0x20) fprintf(out, "\\u%04x", *p);
                    else fputc(*p, out);
            }
        }
    }
    fputc('"', out);
}

static void emit_stage(const char *name, int progress, const char *msg) {
    fputs("{\"event\":\"stage\",\"name\":", stdout);
    json_string(stdout, name);
    fprintf(stdout, ",\"progress\":%d,\"msg\":", progress);
    json_string(stdout, msg);
    fputs("}\n", stdout);
    fflush(stdout);
}

static void emit_done(int code, const char *msg) {
    fprintf(stdout, "{\"event\":\"done\",\"code\":%d,\"msg\":", code);
    json_string(stdout, msg);
    fputs("}\n", stdout);
    fflush(stdout);
}

static void emit_error(int code, const char *msg) {
    fprintf(stdout, "{\"event\":\"error\",\"code\":%d,\"msg\":", code);
    json_string(stdout, msg);
    fputs("}\n", stdout);
    fflush(stdout);
}

static int64_t now_ms(void) {
    struct timespec ts;
    clock_gettime(CLOCK_MONOTONIC, &ts);
    return (int64_t)ts.tv_sec * 1000 + ts.tv_nsec / 1000000;
}

static void sleep_ms(int ms) {
    if (ms <= 0) return;
    struct timespec ts = { .tv_sec = ms / 1000, .tv_nsec = (long)(ms % 1000) * 1000000L };
    while (nanosleep(&ts, &ts) < 0 && errno == EINTR) {}
}

/* ---------- sysfs / device scanning ---------- */
struct usb_dev {
    char location[64];
    char mode[16];
    char vid[8];
    char pid[8];
    unsigned busnum;
    unsigned devnum;
    char serial[128];
    char product[128];
};

static int read_trim(const char *path, char *buf, size_t cap) {
    int fd = open(path, O_RDONLY | O_CLOEXEC);
    if (fd < 0) return -1;
    ssize_t n = read(fd, buf, cap - 1);
    int saved = errno;
    close(fd);
    if (n < 0) {
        errno = saved;
        return -1;
    }
    buf[n] = '\0';
    while (n > 0 && (buf[n - 1] == '\n' || buf[n - 1] == '\r' ||
                     buf[n - 1] == ' ' || buf[n - 1] == '\t')) {
        buf[--n] = '\0';
    }
    return (int)n;
}

static int classify_mode(const char *vid, const char *pid) {
    if (strcasecmp(vid, "05ac") == 0) {
        if (strcmp(pid, "1227") == 0) return 1; /* DFU */
        if (strcmp(pid, "1281") == 0) return 2; /* Recovery */
    }
    if (strcasecmp(vid, "18d1") == 0) return 3; /* ADB */
    return 0;
}

static const char *mode_name(int m) {
    switch (m) {
        case 1: return "dfu";
        case 2: return "recovery";
        case 3: return "adb";
        default: return "other";
    }
}

static int scan_devices(struct usb_dev *out, int max) {
    DIR *dir = opendir("/sys/bus/usb/devices");
    if (!dir) return 0;
    int count = 0;
    struct dirent *de;
    while ((de = readdir(dir)) != NULL && count < max) {
        const char *name = de->d_name;
        if (name[0] == '.') continue;
        if (strchr(name, ':') != NULL) continue; /* interface, not device */
        if (strchr(name, '-') == NULL) continue; /* root hub usbN */
        char base[PATH_MAX], path[PATH_MAX + 32], buf[128];
        snprintf(base, sizeof(base), "/sys/bus/usb/devices/%s", name);
        snprintf(path, sizeof(path), "%s/idVendor", base);
        if (read_trim(path, buf, sizeof(buf)) < 0) continue;
        char vid[8];
        snprintf(vid, sizeof(vid), "%s", buf);
        snprintf(path, sizeof(path), "%s/idProduct", base);
        if (read_trim(path, buf, sizeof(buf)) < 0) continue;
        char pid[8];
        snprintf(pid, sizeof(pid), "%s", buf);

        int mode = classify_mode(vid, pid);
        if (mode == 0) continue;

        struct usb_dev *d = &out[count];
        memset(d, 0, sizeof(*d));
        snprintf(d->location, sizeof(d->location), "%s", name);
        snprintf(d->vid, sizeof(d->vid), "%s", vid);
        snprintf(d->pid, sizeof(d->pid), "%s", pid);
        snprintf(d->mode, sizeof(d->mode), "%s", mode_name(mode));
        unsigned v = 0;
        snprintf(path, sizeof(path), "%s/busnum", base);
        if (read_trim(path, buf, sizeof(buf)) >= 0) v = (unsigned)strtoul(buf, NULL, 10);
        d->busnum = v;
        snprintf(path, sizeof(path), "%s/devnum", base);
        if (read_trim(path, buf, sizeof(buf)) >= 0) v = (unsigned)strtoul(buf, NULL, 10);
        d->devnum = v;
        snprintf(path, sizeof(path), "%s/serial", base);
        if (read_trim(path, d->serial, sizeof(d->serial)) < 0) d->serial[0] = '\0';
        snprintf(path, sizeof(path), "%s/product", base);
        if (read_trim(path, d->product, sizeof(d->product)) < 0) d->product[0] = '\0';
        count++;
    }
    closedir(dir);
    return count;
}

static bool find_device(const char *location, const char *want_mode,
                        struct usb_dev *out) {
    struct usb_dev devs[16];
    int n = scan_devices(devs, 16);
    for (int i = 0; i < n; i++) {
        if (location && *location && strcmp(devs[i].location, location) != 0) continue;
        if (want_mode && strcmp(devs[i].mode, want_mode) != 0) continue;
        *out = devs[i];
        return true;
    }
    return false;
}

static int wait_for_device(const char *location, const char *mode,
                           int timeout_sec, struct usb_dev *out) {
    int64_t deadline = now_ms() + (int64_t)timeout_sec * 1000;
    do {
        if (find_device(location, mode, out)) return 0;
        if (now_ms() >= deadline) break;
        sleep_ms(250);
    } while (true);
    return -1;
}

/* ---------- USB raw usbfs ---------- */
static int usb_open(const struct usb_dev *d, int iface) {
    char path[64];
    snprintf(path, sizeof(path), "/dev/bus/usb/%03u/%03u", d->busnum, d->devnum);
    int fd = open(path, O_RDWR | O_CLOEXEC);
    if (fd < 0) return -1;
    if (iface >= 0) {
        unsigned int ifno = (unsigned int)iface;
        if (ioctl(fd, USBDEVFS_CLAIMINTERFACE, &ifno) < 0) {
            /* Some kernels allow control transfers without claiming, and EBUSY
             * may be transient. Keep going for control-only access. */
            fprintf(stderr, "[j97boot] claim interface %d on %s failed: %s\n",
                    iface, d->location, strerror(errno));
        }
    }
    return fd;
}

static void usb_close(int fd) {
    if (fd >= 0) close(fd);
}

static int ctrl_transfer(int fd, uint8_t bm_request_type, uint8_t request,
                         uint16_t value, uint16_t index, void *data,
                         uint16_t length, unsigned timeout_ms) {
    struct usbdevfs_ctrltransfer ctrl;
    memset(&ctrl, 0, sizeof(ctrl));
    ctrl.bRequestType = bm_request_type;
    ctrl.bRequest = request;
    ctrl.wValue = value;
    ctrl.wIndex = index;
    ctrl.wLength = length;
    ctrl.timeout = timeout_ms;
    ctrl.data = data;
    return ioctl(fd, USBDEVFS_CONTROL, &ctrl);
}

static int ctrl_out(int fd, uint8_t request, uint16_t value,
                    const void *data, uint16_t length, unsigned timeout_ms) {
    return ctrl_transfer(fd, 0x21, request, value, 0, (void *)data, length,
                         timeout_ms);
}

static int ctrl_in(int fd, uint8_t request, uint16_t value, void *data,
                   uint16_t length, unsigned timeout_ms) {
    return ctrl_transfer(fd, 0xA1, request, value, 0, data, length, timeout_ms);
}

static bool recovery_leaves_command(const char *cmd) {
    return strcmp(cmd, "go") == 0 || strcmp(cmd, "bootx") == 0 ||
           strcmp(cmd, "reboot") == 0 || strcmp(cmd, "memboot") == 0;
}

static int recovery_ctrl_out(int fd, uint8_t bm_request_type, uint8_t request,
                             const void *data, uint16_t length,
                             unsigned timeout_ms) {
    return ctrl_transfer(fd, bm_request_type, request, 0, 0, (void *)data,
                         length, timeout_ms);
}

static int usb_bulk_out(int fd, uint8_t ep, const void *data, size_t length,
                        unsigned timeout_ms, uint8_t *ep_out_used) {
    struct usbdevfs_bulktransfer bt;
    memset(&bt, 0, sizeof(bt));
    uint8_t used_ep = ep_out_used ? *ep_out_used : ep;
    if (used_ep == 0) used_ep = 0x04;
    bt.ep = used_ep;
    bt.len = (unsigned int)length;
    bt.timeout = timeout_ms;
    bt.data = (void *)data;
    int r = ioctl(fd, USBDEVFS_BULK, &bt);
    if (r < 0 && errno == ENODEV) return -ENODEV;
    return r;
}

static void usb_reset(int fd) {
    ioctl(fd, USBDEVFS_RESET, 0);
}

/* Find the bulk OUT endpoint of interface 0 from the config descriptor. */
static uint8_t find_bulk_out(int fd) {
    uint8_t buf[512];
    int n = ctrl_transfer(fd, 0x80, 6, 0x0200, 0, buf, sizeof(buf), 1000);
    if (n < 9) return 0x04;
    int total = buf[2] | (buf[3] << 8);
    if (total > n) total = n;
    int i = 0;
    uint8_t fallback = 0;
    while (i + 2 <= total) {
        uint8_t len = buf[i];
        uint8_t type = buf[i + 1];
        if (len < 2 || i + len > total) break;
        if (type == 5 && len >= 7) { /* endpoint */
            uint8_t addr = buf[i + 2];
            uint8_t attr = buf[i + 3];
            if ((addr & 0x80) == 0 && (attr & 0x03) == 0x02) {
                if (!fallback) fallback = addr;
            }
        }
        i += len;
    }
    return fallback ? fallback : 0x04;
}

/* ---------- DFU protocol (dfu.rs ordering) ---------- */
static uint32_t crc32_raw_update(uint32_t crc, const uint8_t *data, size_t len) {
    for (size_t i = 0; i < len; i++) {
        crc ^= data[i];
        for (int k = 0; k < 8; k++) {
            crc = (crc & 1) ? (0xedb88320U ^ (crc >> 1)) : (crc >> 1);
        }
    }
    return crc;
}

struct dfu_status {
    uint8_t status;
    uint8_t state;
    uint32_t poll_timeout_ms;
};

static const char *dfu_state_name(uint8_t state) {
    switch (state) {
        case 0: return "appIDLE";
        case 1: return "appDETACH";
        case 2: return "dfuIDLE";
        case 3: return "dfuDNLOAD-SYNC";
        case 4: return "dfuDNBUSY";
        case 5: return "dfuDNLOAD-IDLE";
        case 6: return "dfuMANIFEST-SYNC";
        case 7: return "dfuMANIFEST";
        case 8: return "dfuMANIFEST-WAIT-RESET";
        case 9: return "dfuUPLOAD-IDLE";
        case 10: return "dfuERROR";
        default: return "unknown";
    }
}

static int dfu_get_status(int fd, struct dfu_status *st, unsigned timeout_ms) {
    uint8_t reply[6] = {0};
    int r = ctrl_in(fd, DFU_GETSTATUS, 0, reply, sizeof(reply), timeout_ms);
    if (r < 0) {
        fprintf(stderr, "[j97boot] dfu GETSTATUS failed: %s\n", strerror(errno));
        return -1;
    }
    if (r < 6) {
        fprintf(stderr, "[j97boot] dfu GETSTATUS returned %d bytes\n", r);
        return -1;
    }
    st->status = reply[0];
    st->poll_timeout_ms = (uint32_t)reply[1] | ((uint32_t)reply[2] << 8) |
                          ((uint32_t)reply[3] << 16);
    st->state = reply[4];
    return 0;
}

static int dfu_good_status(int fd, struct dfu_status *st, unsigned timeout_ms) {
    if (dfu_get_status(fd, st, timeout_ms) < 0) return -1;
    if (st->status != 0 || st->state == DFU_ERROR) {
        fprintf(stderr, "[j97boot] dfu bad status %u in state %u (%s)\n",
                st->status, st->state, dfu_state_name(st->state));
        return -2;
    }
    return 0;
}

static int dfu_download(int fd, uint16_t number, const uint8_t *data,
                        size_t len, int64_t deadline) {
    unsigned timeout = 5000;
    int r = ctrl_out(fd, DFU_DNLOAD, number, data, (uint16_t)len, timeout);
    if (r < 0) {
        fprintf(stderr, "[j97boot] dfu DNLOAD %u (%zu B) failed: %s\n",
                number, len, strerror(errno));
        return -1;
    }
    for (;;) {
        struct dfu_status st;
        int left = (int)(deadline - now_ms());
        if (left <= 0) {
            fprintf(stderr, "[j97boot] dfu DNLOAD %u timed out\n", number);
            return -2;
        }
        if (dfu_good_status(fd, &st, (unsigned)(left > 5000 ? 5000 : left)) < 0)
            return -1;
        if (st.state == DFU_DOWNLOAD_IDLE) return 0;
        if (st.state == DFU_DOWNLOAD_BUSY) {
            uint32_t wait = st.poll_timeout_ms;
            if (wait < 10) wait = 10;
            if (wait > 1000) wait = 1000;
            int64_t dl = deadline - now_ms();
            if (dl > 0 && (int64_t)wait > dl) wait = (uint32_t)dl;
            sleep_ms((int)wait);
            continue;
        }
        fprintf(stderr, "[j97boot] dfu DNLOAD %u ended in state %u (%s)\n",
                number, st.state, dfu_state_name(st.state));
        return -3;
    }
}

static int dfu_blocks(int fd, const uint8_t *image, size_t image_len,
                      int64_t deadline) {
    if (image_len == 0) return -3;
    size_t blocks = (image_len + DFU_BLOCK - 1) / DFU_BLOCK;
    if (blocks > 65535) return -3;
    uint16_t closing = (uint16_t)blocks;
    uint32_t crc = 0xffffffffU;
    crc = crc32_raw_update(crc, image, image_len);
    crc = crc32_raw_update(crc, DFU_SUFFIX, sizeof(DFU_SUFFIX));
    uint8_t suffix[16];
    memcpy(suffix, DFU_SUFFIX, 12);
    suffix[12] = (uint8_t)(crc & 0xff);
    suffix[13] = (uint8_t)((crc >> 8) & 0xff);
    suffix[14] = (uint8_t)((crc >> 16) & 0xff);
    suffix[15] = (uint8_t)((crc >> 24) & 0xff);

    for (size_t i = 0; i < blocks; i++) {
        size_t off = i * DFU_BLOCK;
        size_t chunk = image_len - off;
        if (chunk > DFU_BLOCK) chunk = DFU_BLOCK;
        uint16_t number = (uint16_t)i;
        if (number + 1 < closing) {
            if (dfu_download(fd, number, image + off, chunk, deadline) != 0)
                return -1;
        } else if (chunk + sizeof(suffix) <= DFU_BLOCK) {
            uint8_t last[DFU_BLOCK];
            memcpy(last, image + off, chunk);
            memcpy(last + chunk, suffix, sizeof(suffix));
            if (dfu_download(fd, number, last, chunk + sizeof(suffix), deadline) != 0)
                return -1;
        } else {
            if (dfu_download(fd, number, image + off, chunk, deadline) != 0)
                return -1;
            if (dfu_download(fd, number, suffix, sizeof(suffix), deadline) != 0)
                return -1;
        }
    }
    return closing;
}

static int dfu_send_image(int fd, const uint8_t *image, size_t image_len,
                          int timeout_ms, bool do_reset) {
    int64_t deadline = now_ms() + timeout_ms;
    uint8_t state = 0;
    int r = ctrl_in(fd, DFU_GETSTATE, 0, &state, 1, 5000);
    if (r < 0) {
        fprintf(stderr, "[j97boot] dfu GETSTATE failed: %s\n", strerror(errno));
        return -1;
    }
    if (r < 1) {
        fprintf(stderr, "[j97boot] dfu GETSTATE returned %d bytes\n", r);
        return -1;
    }
    if (state != DFU_IDLE) {
        fprintf(stderr, "[j97boot] dfu state %u (%s), not idle\n",
                state, dfu_state_name(state));
        return -3;
    }
    int closing = dfu_blocks(fd, image, image_len, deadline);
    if (closing < 0) {
        fprintf(stderr, "[j97boot] dfu blocks upload failed\n");
        return -1;
    }
    /* close(): empty DNLOAD numbered closing, then two good status reads */
    if (ctrl_out(fd, DFU_DNLOAD, (uint16_t)closing, NULL, 0, 5000) < 0) {
        fprintf(stderr, "[j97boot] dfu closing DNLOAD %d failed: %s\n",
                closing, strerror(errno));
        return -1;
    }
    struct dfu_status st;
    if (dfu_good_status(fd, &st, 5000) != 0) return -1;
    if (dfu_good_status(fd, &st, 5000) != 0) return -1;
    if (do_reset) usb_reset(fd);
    return 0;
}

/* ---------- recovery protocol (libirecovery-compatible) ---------- */
/* Orchard recovery.rs: `go`, `bootx`, `reboot` and `memboot` only act as
 * vendor request 1 (not 0) and may leave the device before answering. */
static int recovery_command(int fd, const char *cmd, int timeout_ms) {
    size_t len = strlen(cmd);
    if (len >= 0x100) return -1;
    char buf[0x100 + 1];
    memcpy(buf, cmd, len);
    buf[len] = '\0';
    bool leaves = recovery_leaves_command(cmd);
    uint8_t request = leaves ? 1 : 0;
    int r = recovery_ctrl_out(fd, 0x40, request, buf, (uint16_t)(len + 1),
                              (unsigned)timeout_ms);
    if (r < 0) {
        int saved = errno;
        if (leaves && (saved == ENODEV || saved == EPIPE ||
                       saved == ETIMEDOUT || saved == EIO ||
                       saved == ESHUTDOWN))
            return 0;
        fprintf(stderr, "[j97boot] recovery command '%s' failed: %s\n",
                cmd, strerror(saved));
        errno = saved;
        return -1;
    }
    return 0;
}

static int recovery_send(int fd, const uint8_t *data, size_t len,
                         uint8_t ep_out, int timeout_ms) {
    /* Vendor interface request before the bulk transfer (0x41 out). */
    if (recovery_ctrl_out(fd, 0x41, 0, NULL, 0, 5000) < 0) return -1;
    const size_t packet = 0x8000;
    size_t off = 0;
    while (off < len) {
        size_t chunk = len - off;
        if (chunk > packet) chunk = packet;
        int r = usb_bulk_out(fd, ep_out, data + off, chunk,
                             (unsigned)timeout_ms, &ep_out);
        if (r < 0 || (size_t)r != chunk) return -1;
        off += chunk;
    }
    if (len % 512 == 0) {
        /* ZLP */
        usb_bulk_out(fd, ep_out, data, 0, (unsigned)timeout_ms, &ep_out);
    }
    return 0;
}

/* ---------- file helpers ---------- */
static uint8_t *read_file(const char *path, size_t *size_out) {
    FILE *f = fopen(path, "rb");
    if (!f) return NULL;
    if (fseek(f, 0, SEEK_END) != 0) { fclose(f); return NULL; }
    long sz = ftell(f);
    if (sz < 0) { fclose(f); return NULL; }
    if (fseek(f, 0, SEEK_SET) != 0) { fclose(f); return NULL; }
    uint8_t *buf = malloc((size_t)sz ? (size_t)sz : 1);
    if (!buf) { fclose(f); return NULL; }
    size_t got = fread(buf, 1, (size_t)sz, f);
    fclose(f);
    if (got != (size_t)sz) { free(buf); return NULL; }
    *size_out = (size_t)sz;
    return buf;
}

static bool file_exists(const char *path) {
    struct stat st;
    return stat(path, &st) == 0 && S_ISREG(st.st_mode);
}

static bool find_named_recursive(const char *dir, const char *const *names,
                                 int name_count, char *out, size_t out_cap,
                                 int depth) {
    if (depth < 0) return false;
    DIR *d = opendir(dir);
    if (!d) return false;
    struct dirent *de;
    bool found = false;
    while (!found && (de = readdir(d)) != NULL) {
        if (strcmp(de->d_name, ".") == 0 || strcmp(de->d_name, "..") == 0)
            continue;
        char path[PATH_MAX];
        if (snprintf(path, sizeof(path), "%s/%s", dir, de->d_name) >= (int)sizeof(path))
            continue;
        struct stat st;
        if (lstat(path, &st) != 0) continue;
        if (S_ISDIR(st.st_mode)) {
            if (find_named_recursive(path, names, name_count, out, out_cap, depth - 1)) {
                found = true;
                break;
            }
        } else if (S_ISREG(st.st_mode)) {
            for (int i = 0; i < name_count; i++) {
                if (strcmp(de->d_name, names[i]) == 0) {
                    snprintf(out, out_cap, "%s", path);
                    found = true;
                    break;
                }
            }
        }
    }
    closedir(d);
    return found;
}

static bool find_asset(const char *cache, const char *const *names,
                       int name_count, char *out, size_t out_cap) {
    for (int i = 0; i < name_count; i++) {
        char p[PATH_MAX];
        snprintf(p, sizeof(p), "%s/ibss/%s", cache, names[i]);
        if (file_exists(p)) { snprintf(out, out_cap, "%s", p); return true; }
        snprintf(p, sizeof(p), "%s/%s", cache, names[i]);
        if (file_exists(p)) { snprintf(out, out_cap, "%s", p); return true; }
    }
    for (int i = 0; i < name_count; i++) {
        /* find by basename */
        char only[128];
        snprintf(only, sizeof(only), "%s", names[i]);
        char *slash = strrchr(only, '/');
        const char *base = slash ? slash + 1 : only;
        const char *single[1] = { base };
        if (find_named_recursive(cache, single, 1, out, out_cap, 5)) return true;
    }
    return false;
}

/* ---------- command: devices --json ---------- */
static int cmd_devices(void) {
    struct usb_dev devs[32];
    int n = scan_devices(devs, 32);
    fputs("{\"devices\":[", stdout);
    for (int i = 0; i < n; i++) {
        if (i) fputc(',', stdout);
        fputs("{\"location\":", stdout);
        json_string(stdout, devs[i].location);
        fputs(",\"mode\":", stdout);
        json_string(stdout, devs[i].mode);
        fputs(",\"vid\":", stdout);
        json_string(stdout, devs[i].vid);
        fputs(",\"pid\":", stdout);
        json_string(stdout, devs[i].pid);
        if (devs[i].serial[0]) {
            fputs(",\"serial\":", stdout);
            json_string(stdout, devs[i].serial);
        }
        fputc('}', stdout);
    }
    fputs("]}\n", stdout);
    fflush(stdout);
    return 0;
}

/* ---------- command: dfu-enter ---------- */
enum dfu_poll_result {
    DFU_POLL_TIMEOUT = 0,
    DFU_POLL_DFU = 1,
    DFU_POLL_RECOVERY = 2,
};

/*
 * Manual recovery -> DFU entry. The boot ROM samples the buttons at
 * power-on, so the 10 s Home+Power hardware reset is what puts the iPad
 * into DFU. A host-side recovery `reboot` was tried before and the iPad
 * came back in Recovery instead, so no iBoot command is sent here.
 *
 * Steps:
 *   1. get ready (3 s, hands off)
 *   2. hold Home+Power until the iPad drops off USB (~10 s hardware reset,
 *      plus a 3 s grace window)
 *   3. release Power, keep holding Home up to 12 s: DFU shows ~6 s after
 *      Power release
 *   4. release Home and wait up to 30 s for a late DFU / Recovery
 * Recovery returning means the attempt missed; retry up to 3 times.
 */
static int cmd_dfu_enter(const char *location, int wait_sec, const char *cache) {
    (void)cache;
    if (!location || !*location) {
        emit_error(2, "--location is required");
        return 2;
    }
    const int64_t deadline = now_ms() + (int64_t)(wait_sec > 0 ? wait_sec : 180) * 1000;
    const int max_attempts = 3;
    const int ready_ms = 3000;
    const int hold_ms = 10000;
    const int hold_grace_ms = 3000;
    const int let_go_ms = 12000;
    const int waiting_ms = 30000;
    int attempts = 0;
    struct usb_dev rec, d;

    for (;;) {
        if (find_device(location, "dfu", &d)) {
            emit_stage("enter_dfu", 100, "DFU mode detected");
            emit_done(0, "DFU mode");
            return 0;
        }
        if (now_ms() >= deadline) {
            fprintf(stderr, "[j97boot] dfu-enter timeout before attempt %d\n",
                    attempts + 1);
            break;
        }
        if (!find_device(location, "recovery", &rec)) {
            emit_stage("dfu_wait", 10, "Czekam na iPada w Recovery");
            sleep_ms(200);
            continue;
        }
        if (attempts >= max_attempts) {
            fprintf(stderr, "[j97boot] dfu-enter gave up after %d attempts (Recovery still present)\n",
                    attempts);
            break;
        }
        attempts++;
        fprintf(stderr, "[j97boot] manual DFU attempt %d/%d: recovery at %s\n",
                attempts, max_attempts, rec.location);

        /* 1. Get ready: hands over the buttons, not pressing yet. */
        emit_stage("dfu_ready", 10, "Przygotuj się — nie naciskaj jeszcze przycisków");
        int64_t phase_until = now_ms() + ready_ms;
        bool got_dfu = false;
        while (now_ms() < phase_until) {
            if (find_device(location, "dfu", &d)) { got_dfu = true; break; }
            sleep_ms(100);
        }
        if (got_dfu) break;

        /* 2. Hold Home+Power until the hardware reset drops the iPad off USB. */
        emit_stage("dfu_hold", 14, "Trzymaj Home + Power, aż ekran zgaśnie");
        int64_t hold_start = now_ms();
        int64_t hold_until = hold_start + hold_ms + hold_grace_ms;
        bool saw_reset = false;
        while (now_ms() < hold_until) {
            if (find_device(location, "dfu", &d)) { got_dfu = true; break; }
            if (!find_device(location, "recovery", &rec)) {
                saw_reset = true;
                fprintf(stderr, "[j97boot] iPad reset detected after %lld ms of hold\n",
                        (long long)(now_ms() - hold_start));
                break;
            }
            sleep_ms(100);
        }
        if (got_dfu) break;
        if (!saw_reset) {
            fprintf(stderr, "[j97boot] no reset after %d ms of hold (buttons not held long enough?)\n",
                    hold_ms + hold_grace_ms);
            if (now_ms() >= deadline) break;
            emit_stage("dfu_retry", 10, "Nie wykryto restartu — puść przyciski, zaraz powtórzymy");
            sleep_ms(2000);
            continue;
        }

        /* 3. Release Power, keep holding Home: DFU shows ~6 s after release. */
        emit_stage("dfu_let_go", 16, "Puść Power, dalej trzymaj Home — czekam na DFU");
        int r = DFU_POLL_TIMEOUT;
        int64_t until = now_ms() + let_go_ms;
        while (now_ms() < until) {
            if (find_device(location, "dfu", &d)) { r = DFU_POLL_DFU; break; }
            if (find_device(location, "recovery", &rec)) { r = DFU_POLL_RECOVERY; break; }
            sleep_ms(100);
        }
        if (r == DFU_POLL_TIMEOUT) {
            /* 4. Release Home too and wait for either mode to come back. */
            emit_stage("dfu_waiting", 18, "Puść Home i nie dotykaj przycisków — czekam na DFU");
            int64_t wait_until = now_ms() + waiting_ms;
            while (now_ms() < wait_until) {
                if (find_device(location, "dfu", &d)) { r = DFU_POLL_DFU; break; }
                if (find_device(location, "recovery", &rec)) { r = DFU_POLL_RECOVERY; break; }
                sleep_ms(150);
            }
        }
        if (r == DFU_POLL_DFU) break;
        if (now_ms() >= deadline) break;
        if (r == DFU_POLL_RECOVERY) {
            fprintf(stderr, "[j97boot] Recovery returned instead of DFU\n");
            emit_stage("dfu_retry", 10, "iPad wrócił do Recovery — puść przyciski, powtarzam sekwencję");
        } else {
            fprintf(stderr, "[j97boot] neither DFU nor Recovery appeared\n");
            emit_stage("dfu_retry", 10, "Nie wykryto DFU — powtarzam sekwencję");
        }
        sleep_ms(2000);
    }

    if (find_device(location, "dfu", &d)) {
        emit_stage("enter_dfu", 100, "DFU mode detected");
        emit_done(0, "DFU mode");
        return 0;
    }
    if (find_device(location, "recovery", &rec) ||
        wait_for_device(location, "recovery", 2, &rec) == 0) {
        emit_error(1, "Device stayed in recovery mode; the DFU button sequence did not take");
    } else {
        emit_error(1, "No DFU device appeared at the requested USB location");
    }
    return 1;
}

/* ---------- command: run-ibss ---------- */
static int cmd_run_ibss(const char *location, const char *cache,
                        const char *kernel, const char *dtb,
                        const char *initramfs, const char *bootargs,
                        int timeout_sec) {
    if (!location || !*location) {
        emit_error(2, "--location is required");
        return 2;
    }
    if (!cache || !*cache) {
        emit_error(2, "--cache is required");
        return 2;
    }
    if (!file_exists(kernel) || !file_exists(dtb) || !file_exists(initramfs)) {
        emit_error(2, "kernel, dtb or initramfs asset is missing");
        return 2;
    }
    if (!bootargs || !*bootargs) {
        emit_error(2, "--bootargs is required");
        return 2;
    }

    struct usb_dev dev;
    if (!find_device(location, "dfu", &dev)) {
        emit_error(3, "Device is not in DFU mode at the requested location");
        return 3;
    }

    emit_stage("preparing_m1n1", 10, "Preparing m1n1");
    emit_stage("preparing_iboot", 20, "Preparing the patched iBoot");

    const char *ibss_names[] = {"ibss.img4", "ibss.raw", "ibss.bin"};
    char ibss_path[PATH_MAX];
    if (!find_asset(cache, ibss_names, 3, ibss_path, sizeof(ibss_path))) {
        emit_error(4, "Prepared ibss image not found in boot-cache/ibss (expected ibss.img4 or ibss.raw)");
        return 4;
    }
    const char *ibec_names[] = {"ibec.img4", "ibec.raw", "ibec.bin"};
    char ibec_path[PATH_MAX];
    bool have_ibec = find_asset(cache, ibec_names, 3, ibec_path, sizeof(ibec_path));
    const char *tc_names[] = {"trustcache", "trustcache.img4", "trust_cache"};
    char tc_path[PATH_MAX];
    bool have_tc = find_asset(cache, tc_names, 3, tc_path, sizeof(tc_path));
    const char *kernel_names[] = {"kernelcache", "restore", "m1n1.macho", "m1n1-restore", "linux"};
    char restore_path[PATH_MAX];
    if (!find_asset(cache, kernel_names, 5, restore_path, sizeof(restore_path))) {
        emit_error(4, "Prepared restore kernel/m1n1 not found in boot-cache/ibss (expected kernelcache or restore)");
        return 4;
    }

    size_t ibss_len = 0, restore_len = 0, tc_len = 0, ibec_len = 0;
    uint8_t *ibss = read_file(ibss_path, &ibss_len);
    uint8_t *restore = read_file(restore_path, &restore_len);
    uint8_t *tc = have_tc ? read_file(tc_path, &tc_len) : NULL;
    uint8_t *ibec = have_ibec ? read_file(ibec_path, &ibec_len) : NULL;
    if (!ibss || !restore || (have_tc && !tc) || (have_ibec && !ibec)) {
        emit_error(4, "Failed to read prepared ibss/cache assets");
        free(ibss); free(restore); free(tc); free(ibec);
        return 4;
    }

    int timeout_ms = timeout_sec > 0 ? timeout_sec * 1000 : 180000;
    int fd = usb_open(&dev, 0);
    if (fd < 0) {
        char msg[256];
        snprintf(msg, sizeof(msg), "Cannot open DFU USB device %s: %s",
                 dev.location, strerror(errno));
        emit_error(5, msg);
        free(ibss); free(restore); free(tc); free(ibec);
        return 5;
    }

    emit_stage("entering_bootrom", 35, "Entering the boot ROM");
    emit_stage("sending_ibss", 50, "Sending the patched iBSS");
    if (dfu_send_image(fd, ibss, ibss_len, timeout_ms, true) != 0) {
        emit_error(6, "DFU upload of ibss failed (is the boot ROM pwned by gaster?)");
        usb_close(fd);
        free(ibss); free(restore); free(tc); free(ibec);
        return 6;
    }
    struct usb_dev old_dfu = dev;
    usb_close(fd);

    if (have_ibec) {
        emit_stage("waiting_ibss", 58, "Waiting for the iBSS");
        /* Orchard waits for a new attachment (wait_again), not for the old
         * device still sitting in the same DFU session. A boot ROM that
         * rejected/never ran the iBSS keeps the same devnum. */
        int64_t until = now_ms() + 30000;
        bool reappeared = false;
        for (;;) {
            struct usb_dev cur;
            if (find_device(location, "dfu", &cur) &&
                (cur.busnum != old_dfu.busnum || cur.devnum != old_dfu.devnum)) {
                dev = cur;
                reappeared = true;
                break;
            }
            if (now_ms() >= until) break;
            sleep_ms(100);
        }
        if (!reappeared) {
            emit_error(7, "The iBSS did not re-appear in DFU mode");
            free(ibss); free(restore); free(tc); free(ibec);
            return 7;
        }
        emit_stage("sending_ibec", 68, "Sending the patched iBEC");
        fd = usb_open(&dev, 0);
        if (fd < 0 || dfu_send_image(fd, ibec, ibec_len, timeout_ms, true) != 0) {
            emit_error(7, "DFU upload of ibec failed");
            usb_close(fd);
            free(ibss); free(restore); free(tc); free(ibec);
            return 7;
        }
        usb_close(fd);
    }

    emit_stage("waiting_iboot", 76, "Waiting for the patched iBoot");
    if (wait_for_device(location, "recovery", 60, &dev) != 0) {
        emit_error(8, "The patched iBoot did not appear in recovery mode");
        free(ibss); free(restore); free(tc); free(ibec);
        return 8;
    }
    fd = usb_open(&dev, 0);
    if (fd < 0) {
        emit_error(8, "Cannot open recovery device");
        free(ibss); free(restore); free(tc); free(ibec);
        return 8;
    }
    uint8_t ep_out = find_bulk_out(fd);

    /* Device tree: prefer cache devicetree if present, else supplied DTB. */
    const char *dt_names[] = {"devicetree", "devicetree.img4", "dtb"};
    char dt_path[PATH_MAX];
    size_t dt_len = 0;
    uint8_t *dt_data = NULL;
    if (find_asset(cache, dt_names, 3, dt_path, sizeof(dt_path))) {
        dt_data = read_file(dt_path, &dt_len);
    }
    if (!dt_data) dt_data = read_file(dtb, &dt_len);
    if (!dt_data) {
        emit_error(8, "Failed to load device tree");
        usb_close(fd); free(ibss); free(restore); free(tc); free(ibec);
        return 8;
    }
    emit_stage("sending_dt", 84, "Sending the device tree");
    if (recovery_send(fd, dt_data, dt_len, ep_out, 60000) != 0) {
        emit_error(8, "Recovery upload of device tree failed");
        free(dt_data); usb_close(fd); free(ibss); free(restore); free(tc); free(ibec);
        return 8;
    }
    free(dt_data);
    if (recovery_command(fd, "devicetree", 10000) != 0) {
        emit_error(8, "Recovery command devicetree failed");
        usb_close(fd); free(ibss); free(restore); free(tc); free(ibec);
        return 8;
    }

    if (have_tc) {
        emit_stage("sending_trustcache", 88, "Sending the trust cache");
        if (recovery_send(fd, tc, tc_len, ep_out, 60000) != 0 ||
            recovery_command(fd, "firmware", 10000) != 0) {
            emit_error(9, "Recovery upload of trust cache failed");
            free(tc); usb_close(fd); free(ibss); free(restore); free(ibec);
            return 9;
        }
    }

    /* Optional extra firmware payloads: boot-cache/ibss/firmware*. */
    char ibss_dir[PATH_MAX];
    snprintf(ibss_dir, sizeof(ibss_dir), "%s/ibss", cache);
    DIR *fwdir = opendir(ibss_dir);
    if (fwdir) {
        struct dirent *de;
        while ((de = readdir(fwdir)) != NULL) {
            if (strncmp(de->d_name, "firmware", 8) != 0) continue;
            char fp[PATH_MAX];
            snprintf(fp, sizeof(fp), "%s/%s", ibss_dir, de->d_name);
            if (!file_exists(fp)) continue;
            size_t flen = 0;
            uint8_t *fbuf = read_file(fp, &flen);
            if (fbuf) {
                if (recovery_send(fd, fbuf, flen, ep_out, 60000) == 0)
                    recovery_command(fd, "firmware", 10000);
                free(fbuf);
            }
        }
        closedir(fwdir);
    }

    emit_stage("sending_m1n1", 93, "Sending m1n1");
    if (recovery_send(fd, restore, restore_len, ep_out, 120000) != 0) {
        emit_error(10, "Recovery upload of restore kernel/m1n1 failed");
        usb_close(fd); free(ibss); free(restore); free(tc); free(ibec);
        return 10;
    }
    emit_stage("starting_m1n1", 98, "Starting m1n1");
    recovery_command(fd, "bootx", 10000);
    usb_close(fd);
    free(ibss); free(restore); free(tc); free(ibec);

    /* m1n1 was sent and bootx requested.  Watch briefly for ADB; otherwise
     * exit 11 (normal: device may already be showing up as ADB). */
    int64_t observe_until = now_ms() + 15000;
    while (now_ms() < observe_until) {
        struct usb_dev probe;
        if (find_device(location, "adb", &probe)) {
            emit_done(0, "m1n1 started; ADB device detected");
            return 0;
        }
        sleep_ms(500);
    }
    emit_done(11, "m1n1 started; device did not show a USB mode in time");
    return 11;
}

/* ---------- CLI ---------- */
static const char *arg_value(int argc, char **argv, const char *name) {
    for (int i = 1; i + 1 < argc; i++) {
        if (strcmp(argv[i], name) == 0) return argv[i + 1];
    }
    return NULL;
}

static bool has_arg(int argc, char **argv, const char *name) {
    for (int i = 1; i < argc; i++) {
        if (strcmp(argv[i], name) == 0) return true;
    }
    return false;
}

int main(int argc, char **argv) {
    if (argc < 2) {
        emit_error(2, "usage: libj97boot.so devices --json | dfu-enter ... | run-ibss ...");
        return 2;
    }
    if (strcmp(argv[1], "devices") == 0) {
        if (has_arg(argc, argv, "--json")) return cmd_devices();
        emit_error(2, "devices requires --json");
        return 2;
    }
    if (strcmp(argv[1], "dfu-enter") == 0) {
        const char *loc = arg_value(argc, argv, "--location");
        const char *wait = arg_value(argc, argv, "--wait");
        const char *cache = arg_value(argc, argv, "--cache");
        int wait_sec = wait ? atoi(wait) : 180;
        return cmd_dfu_enter(loc, wait_sec > 0 ? wait_sec : 180, cache);
    }
    if (strcmp(argv[1], "run-ibss") == 0) {
        const char *loc = arg_value(argc, argv, "--location");
        const char *cache = arg_value(argc, argv, "--cache");
        const char *kernel = arg_value(argc, argv, "--kernel");
        const char *dtb = arg_value(argc, argv, "--dtb");
        const char *initramfs = arg_value(argc, argv, "--initramfs");
        const char *bootargs = arg_value(argc, argv, "--bootargs");
        const char *timeout = arg_value(argc, argv, "--timeout");
        int timeout_sec = timeout ? atoi(timeout) : 180;
        return cmd_run_ibss(loc, cache, kernel, dtb, initramfs, bootargs,
                            timeout_sec > 0 ? timeout_sec : 180);
    }
    emit_error(2, "unknown subcommand");
    return 2;
}
