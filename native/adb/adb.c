/*
 * libadb.so - self-contained host-side ADB client for J97 Booter.
 *
 * Implements the small subset of the ADB command line used by the app:
 *   libadb.so [-L <socket>] [-s <serial>] devices [-l]
 *   libadb.so [-L <socket>] [-s <serial>] shell <command...>
 *   libadb.so [-L <socket>] kill-server
 *
 * It talks directly to the USB device through Linux usbfs (no adb server, no
 * TCP port 5037, no libusb, no glibc). ADB authentication uses the embedded
 * RSA-2048 key (adb_key.h): SHA-1/PKCS#1 v1.5 signatures and the Android
 * RSAPublicKey blob for AUTH RSAPUBLICKEY.
 *
 * SPDX-License-Identifier: GPL-2.0-or-later
 */
#define _GNU_SOURCE
#include "adb_key.h"
#include "rsa.h"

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

/* ADB wire protocol */
#define A_SYNC 0x434e5953U
#define A_CNXN 0x4e584e43U
#define A_AUTH 0x48545541U
#define A_OPEN 0x4e45504fU
#define A_OKAY 0x59414b4fU
#define A_CLSE 0x45534c43U
#define A_WRTE 0x45545257U
#define A_STLS 0x534c5453U

#define A_VERSION 0x01000000U
#define MAX_ADB_DATA 4096U

static int64_t now_ms(void) {
    struct timespec ts;
    clock_gettime(CLOCK_MONOTONIC, &ts);
    return (int64_t)ts.tv_sec * 1000 + ts.tv_nsec / 1000000;
}

static void sleep_ms(int ms) {
    struct timespec ts = { ms / 1000, (long)(ms % 1000) * 1000000L };
    while (nanosleep(&ts, &ts) < 0 && errno == EINTR) {}
}

static int read_trim(const char *path, char *buf, size_t cap) {
    int fd = open(path, O_RDONLY | O_CLOEXEC);
    if (fd < 0) return -1;
    ssize_t n = read(fd, buf, cap - 1);
    int saved = errno;
    close(fd);
    if (n < 0) { errno = saved; return -1; }
    buf[n] = '\0';
    while (n > 0 && (buf[n - 1] == '\n' || buf[n - 1] == '\r' ||
                     buf[n - 1] == ' ' || buf[n - 1] == '\t')) {
        buf[--n] = '\0';
    }
    return (int)n;
}

static void ensure_home_keys(void) {
    const char *home = getenv("HOME");
    if (!home || !*home) home = "/data/local/tmp";
    char dir[PATH_MAX], file[PATH_MAX];
    if (snprintf(dir, sizeof(dir), "%s/.android", home) >= (int)sizeof(dir))
        return;
    if (mkdir(dir, 0700) < 0 && errno != EEXIST) {
        /* Try creating HOME too if missing. */
        mkdir(home, 0700);
        if (mkdir(dir, 0700) < 0 && errno != EEXIST) return;
    }
    if (snprintf(file, sizeof(file), "%s/adbkey.pub", dir) >= (int)sizeof(file))
        return;
    int fd = open(file, O_WRONLY | O_CREAT | O_TRUNC | O_CLOEXEC, 0600);
    if (fd < 0) return;
    static const char comment[] = " j97booter@android\n";
    size_t b64len = strlen(ADB_KEY_B64);
    ssize_t w = write(fd, ADB_KEY_B64, b64len);
    if (w == (ssize_t)b64len)
        (void)!write(fd, comment, sizeof(comment) - 1);
    close(fd);
}

/* ---------- USB device discovery ---------- */

struct adb_dev {
    char location[64];
    char serial[128];
    char vid[8];
    char pid[8];
    unsigned busnum;
    unsigned devnum;
    int ifnum;
};

/* Parse config descriptor; find bulk IN/OUT endpoints for interface ifnum. */
static int parse_endpoints(int fd, int want_ifnum, uint8_t *ep_in, uint8_t *ep_out,
                           int *found_ifnum) {
    uint8_t buf[512];
    struct usbdevfs_ctrltransfer ctrl;
    memset(&ctrl, 0, sizeof(ctrl));
    ctrl.bRequestType = 0x80;
    ctrl.bRequest = 6; /* GET_DESCRIPTOR */
    ctrl.wValue = 0x0200;
    ctrl.wIndex = 0;
    ctrl.wLength = sizeof(buf);
    ctrl.timeout = 1500;
    ctrl.data = buf;
    int r = ioctl(fd, USBDEVFS_CONTROL, &ctrl);
    if (r < 9) return -1;
    int total = buf[2] | (buf[3] << 8);
    if (total > r) total = r;
    int cur_if = -1;
    bool match = false;
    bool have_in = false, have_out = false;
    for (int i = 0; i + 2 <= total;) {
        uint8_t len = buf[i];
        uint8_t type = buf[i + 1];
        if (len < 2 || i + len > total) break;
        if (type == 4 && len >= 9) { /* INTERFACE */
            cur_if = buf[i + 2];
            uint8_t cls = buf[i + 5], sub = buf[i + 6], proto = buf[i + 7];
            if (want_ifnum >= 0)
                match = (cur_if == want_ifnum);
            else
                match = (cls == 0xff && sub == 0x42 && proto == 0x01);
            if (match && found_ifnum) *found_ifnum = cur_if;
        } else if (type == 5 && len >= 7 && match) { /* ENDPOINT */
            uint8_t addr = buf[i + 2];
            uint8_t attr = buf[i + 3];
            if ((attr & 0x03) == 0x02) {
                if (addr & 0x80) {
                    if (!have_in) { *ep_in = addr; have_in = true; }
                } else {
                    if (!have_out) { *ep_out = addr; have_out = true; }
                }
            }
        }
        i += len;
    }
    if (found_ifnum && *found_ifnum < 0) return -1;
    return (have_in && have_out) ? 0 : -1;
}

static int dev_has_adb_interface(const char *dev_name) {
    DIR *d = opendir("/sys/bus/usb/devices");
    if (!d) return -1;
    struct dirent *de;
    size_t prefix_len = strlen(dev_name);
    int ifnum = -1;
    while ((de = readdir(d)) != NULL) {
        if (strncmp(de->d_name, dev_name, prefix_len) != 0) continue;
        if (de->d_name[prefix_len] != ':') continue;
        char path[PATH_MAX], buf[32];
        snprintf(path, sizeof(path),
                 "/sys/bus/usb/devices/%s/bInterfaceClass", de->d_name);
        if (read_trim(path, buf, sizeof(buf)) < 0) continue;
        if (strcasecmp(buf, "ff") != 0) continue;
        snprintf(path, sizeof(path),
                 "/sys/bus/usb/devices/%s/bInterfaceSubClass", de->d_name);
        if (read_trim(path, buf, sizeof(buf)) < 0) continue;
        if (strcasecmp(buf, "42") != 0) continue;
        snprintf(path, sizeof(path),
                 "/sys/bus/usb/devices/%s/bInterfaceProtocol", de->d_name);
        if (read_trim(path, buf, sizeof(buf)) < 0) continue;
        if (strcasecmp(buf, "01") != 0) continue;
        snprintf(path, sizeof(path),
                 "/sys/bus/usb/devices/%s/bInterfaceNumber", de->d_name);
        if (read_trim(path, buf, sizeof(buf)) >= 0) {
            ifnum = (int)strtol(buf, NULL, 16);
            break;
        }
        ifnum = 0;
        break;
    }
    closedir(d);
    return ifnum;
}

static int scan_adb_devices(struct adb_dev *out, int max) {
    DIR *d = opendir("/sys/bus/usb/devices");
    if (!d) return 0;
    int count = 0;
    struct dirent *de;
    while ((de = readdir(d)) != NULL && count < max) {
        const char *name = de->d_name;
        if (name[0] == '.') continue;
        if (!strchr(name, '-')) continue; /* not a USB device (root hub) */
        if (strchr(name, ':')) continue;  /* interface */
        char base[PATH_MAX], path[PATH_MAX], buf[32];
        snprintf(base, sizeof(base), "/sys/bus/usb/devices/%s", name);
        snprintf(path, sizeof(path), "%s/idVendor", base);
        if (read_trim(path, buf, sizeof(buf)) < 0) continue;
        char vid[8];
        snprintf(vid, sizeof(vid), "%s", buf);
        if (strcasecmp(vid, "18d1") != 0) continue;
        int ifnum = dev_has_adb_interface(name);
        if (ifnum < 0) continue;
        struct adb_dev *a = &out[count];
        memset(a, 0, sizeof(*a));
        snprintf(a->location, sizeof(a->location), "%s", name);
        snprintf(a->vid, sizeof(a->vid), "%s", vid);
        snprintf(path, sizeof(path), "%s/idProduct", base);
        if (read_trim(path, buf, sizeof(buf)) < 0) buf[0] = '\0';
        snprintf(a->pid, sizeof(a->pid), "%s", buf);
        snprintf(path, sizeof(path), "%s/busnum", base);
        a->busnum = (read_trim(path, buf, sizeof(buf)) >= 0)
                        ? (unsigned)strtoul(buf, NULL, 10) : 0;
        snprintf(path, sizeof(path), "%s/devnum", base);
        a->devnum = (read_trim(path, buf, sizeof(buf)) >= 0)
                        ? (unsigned)strtoul(buf, NULL, 10) : 0;
        snprintf(path, sizeof(path), "%s/serial", base);
        if (read_trim(path, a->serial, sizeof(a->serial)) < 0 ||
            !a->serial[0]) {
            snprintf(a->serial, sizeof(a->serial), "%s", name);
        }
        a->ifnum = ifnum;
        count++;
    }
    closedir(d);
    return count;
}

/* ---------- USB transport ---------- */

struct adb_conn {
    int fd;
    uint8_t ep_in;
    uint8_t ep_out;
    unsigned timeout_ms;
    struct adb_dev dev;
};

static int usb_bulk_io(int fd, uint8_t ep, void *data, size_t len,
                       unsigned timeout_ms, int expect_in) {
    size_t done = 0;
    uint8_t *p = (uint8_t *)data;
    while (done < len) {
        struct usbdevfs_bulktransfer bt;
        memset(&bt, 0, sizeof(bt));
        bt.ep = ep;
        bt.len = (unsigned int)(len - done);
        bt.timeout = timeout_ms;
        bt.data = p + done;
        int r = ioctl(fd, USBDEVFS_BULK, &bt);
        if (r < 0) {
            if (errno == EINTR) continue;
            return -1;
        }
        if (r == 0 && !expect_in) return -1;
        done += (size_t)r;
        if (r == 0) return -1;
    }
    return (int)done;
}

static int conn_open(struct adb_conn *c, const struct adb_dev *dev) {
    memset(c, 0, sizeof(*c));
    c->dev = *dev;
    c->timeout_ms = 5000;
    char path[64];
    snprintf(path, sizeof(path), "/dev/bus/usb/%03u/%03u",
             dev->busnum, dev->devnum);
    c->fd = open(path, O_RDWR | O_CLOEXEC);
    if (c->fd < 0) return -1;

    int ifnum = dev->ifnum;
    if (parse_endpoints(c->fd, ifnum, &c->ep_in, &c->ep_out,
                        &ifnum) != 0) {
        close(c->fd);
        c->fd = -1;
        return -1;
    }
    c->dev.ifnum = ifnum;
    unsigned int ifno = (unsigned int)ifnum;
    int tries = 0;
    while (ioctl(c->fd, USBDEVFS_CLAIMINTERFACE, &ifno) < 0) {
        if (errno == EBUSY && tries++ < 10) {
            sleep_ms(50);
            continue;
        }
        /* Some kernels/Android versions let control/bulk transfers work even
         * when the interface is claimed by the gadget side; keep going for
         * non-fatal errors (excluding ENODEV). */
        if (errno == ENODEV || errno == ENXIO) {
            close(c->fd);
            c->fd = -1;
            return -1;
        }
        break;
    }
    return 0;
}

static void conn_close(struct adb_conn *c) {
    if (c->fd >= 0) {
        unsigned int ifno = (unsigned int)c->dev.ifnum;
        ioctl(c->fd, USBDEVFS_RELEASEINTERFACE, &ifno);
        close(c->fd);
        c->fd = -1;
    }
}

struct adb_packet {
    uint32_t cmd, arg0, arg1, len, checksum, magic;
    uint8_t *data;
};

static void packet_free(struct adb_packet *p) {
    free(p->data);
    p->data = NULL;
}

static int conn_send(struct adb_conn *c, uint32_t cmd, uint32_t arg0,
                     uint32_t arg1, const void *data, uint32_t len) {
    if (len > 1024 * 1024) return -1;
    uint32_t checksum = 0;
    const uint8_t *d = (const uint8_t *)data;
    for (uint32_t i = 0; i < len; i++) checksum += d ? d[i] : 0;
    uint32_t hdr[6] = { cmd, arg0, arg1, len, checksum, cmd ^ 0xffffffffU };
    if (usb_bulk_io(c->fd, c->ep_out, hdr, sizeof(hdr), c->timeout_ms, 0) < 0)
        return -1;
    if (len) {
        if (usb_bulk_io(c->fd, c->ep_out, (void *)d, len, c->timeout_ms, 0) < 0)
            return -1;
    }
    return 0;
}

/* Read one packet with an overall deadline (monotonic ms). Returns 0 on
 * success, -1 on timeout/IO error. */
static int conn_recv(struct adb_conn *c, struct adb_packet *p, int64_t deadline) {
    memset(p, 0, sizeof(*p));
    uint32_t hdr[6];
    size_t got = 0;
    while (got < sizeof(hdr)) {
        int64_t left = deadline - now_ms();
        if (left <= 0) return -1;
        unsigned tmo = (unsigned)(left > 1000 ? 1000 : left);
        int r = ioctl(c->fd, USBDEVFS_BULK, &(struct usbdevfs_bulktransfer){
            .ep = c->ep_in,
            .len = (unsigned int)(sizeof(hdr) - got),
            .timeout = tmo,
            .data = (uint8_t *)hdr + got
        });
        if (r < 0) {
            if (errno == EINTR) continue;
            if (errno == ETIMEDOUT || errno == EAGAIN) {
                if (now_ms() >= deadline) return -1;
                continue;
            }
            return -1;
        }
        if (r == 0) return -1;
        got += (size_t)r;
    }
    p->cmd = hdr[0];
    p->arg0 = hdr[1];
    p->arg1 = hdr[2];
    p->len = hdr[3];
    p->checksum = hdr[4];
    p->magic = hdr[5];
    if (p->magic != (p->cmd ^ 0xffffffffU)) return -1;
    if (p->len > 8 * 1024 * 1024) return -1;
    if (p->len) {
        p->data = malloc(p->len + 1);
        if (!p->data) return -1;
        uint8_t *d = p->data;
        size_t need = p->len;
        got = 0;
        while (got < need) {
            int64_t left = deadline - now_ms();
            if (left <= 0) { packet_free(p); return -1; }
            unsigned tmo = (unsigned)(left > 2000 ? 2000 : left);
            int r = ioctl(c->fd, USBDEVFS_BULK, &(struct usbdevfs_bulktransfer){
                .ep = c->ep_in,
                .len = (unsigned int)(need - got),
                .timeout = tmo,
                .data = d + got
            });
            if (r < 0) {
                if (errno == EINTR) continue;
                if (errno == ETIMEDOUT || errno == EAGAIN) continue;
                packet_free(p);
                return -1;
            }
            if (r == 0) { packet_free(p); return -1; }
            got += (size_t)r;
        }
        p->data[p->len] = '\0';
        uint32_t sum = 0;
        for (uint32_t i = 0; i < p->len; i++) sum += p->data[i];
        if (sum != p->checksum) {
            packet_free(p);
            return -1;
        }
    } else {
        p->data = NULL;
    }
    return 0;
}

/* ---------- ADB connection / authentication ---------- */

enum auth_result {
    AUTH_OK = 0,
    AUTH_UNAUTHORIZED = 1,
    AUTH_OFFLINE = 2
};

static enum auth_result adb_connect_auth(struct adb_conn *c, int timeout_ms,
                                         const char **banner_serial) {
    (void)banner_serial;
    int64_t deadline = now_ms() + timeout_ms;
    static const char banner[] = "host::features=shell_v2,cmd;\0";
    if (conn_send(c, A_CNXN, A_VERSION, MAX_ADB_DATA,
                  banner, (uint32_t)(sizeof(banner) - 1)) < 0)
        return AUTH_OFFLINE;

    bool sent_sig = false;
    bool sent_pub = false;
    bool saw_auth = false;
    struct adb_packet p;
    for (;;) {
        if (conn_recv(c, &p, deadline) != 0) {
            return saw_auth ? AUTH_UNAUTHORIZED : AUTH_OFFLINE;
        }
        if (p.cmd == A_CNXN) {
            uint32_t maxdata = p.arg1;
            if (maxdata >= 1024 && maxdata < MAX_ADB_DATA) c->timeout_ms = 5000;
            packet_free(&p);
            return AUTH_OK;
        }
        if (p.cmd == A_AUTH) {
            saw_auth = true;
            if (p.arg0 == 1 && p.len == 20) {
                if (!sent_sig) {
                    uint8_t sig[256];
                    rsa_sign_adb_token(p.data, sig);
                    if (conn_send(c, A_AUTH, 2, 0, sig, sizeof(sig)) < 0) {
                        packet_free(&p);
                        return AUTH_UNAUTHORIZED;
                    }
                    sent_sig = true;
                } else if (!sent_pub) {
                    static const char comment[] = " j97booter@android";
                    size_t b64len = strlen(ADB_KEY_B64);
                    size_t plen = b64len + sizeof(comment) - 1 + 1;
                    char *pub = malloc(plen);
                    if (!pub) { packet_free(&p); return AUTH_UNAUTHORIZED; }
                    memcpy(pub, ADB_KEY_B64, b64len);
                    memcpy(pub + b64len, comment, sizeof(comment) - 1);
                    pub[plen - 1] = '\0';
                    int r = conn_send(c, A_AUTH, 3, 0, pub, (uint32_t)plen);
                    free(pub);
                    if (r < 0) { packet_free(&p); return AUTH_UNAUTHORIZED; }
                    sent_pub = true;
                }
            } else if (p.arg0 == 1 && p.len && !sent_sig) {
                /* Token length other than 20 is unexpected; still mark. */
            }
            packet_free(&p);
            continue;
        }
        if (p.cmd == A_STLS) {
            packet_free(&p);
            continue;
        }
        packet_free(&p);
        /* Ignore stray packets while authenticating. */
    }
}

/* Open service stream via OPEN; returns remote_id >= 0 or -1. */
static int adb_open_stream(struct adb_conn *c, uint32_t local_id,
                           const char *service, int64_t deadline) {
    size_t slen = strlen(service) + 1;
    if (conn_send(c, A_OPEN, local_id, 0, service, (uint32_t)slen) < 0)
        return -1;
    struct adb_packet p;
    for (;;) {
        if (conn_recv(c, &p, deadline) != 0) return -1;
        if (p.cmd == A_OKAY && p.arg1 == local_id) {
            int remote = (int)p.arg0;
            packet_free(&p);
            return remote;
        }
        if (p.cmd == A_CLSE && p.arg1 == local_id) {
            packet_free(&p);
            return -1;
        }
        packet_free(&p);
    }
}

static int adb_shell_exec(struct adb_conn *c, const char *command,
                          int timeout_ms) {
    int64_t deadline = now_ms() + timeout_ms;
    char *service = malloc(strlen(command) + 16);
    if (!service) return -1;
    sprintf(service, "shell:%s", command);
    uint32_t local = 1;
    int remote = adb_open_stream(c, local, service, deadline);
    free(service);
    if (remote < 0) return -1;

    bool got_any = false;
    for (;;) {
        struct adb_packet p;
        if (conn_recv(c, &p, deadline) != 0) {
            /* Send CLSE best effort. */
            conn_send(c, A_CLSE, local, (uint32_t)remote, NULL, 0);
            return got_any ? 0 : -1;
        }
        if (p.cmd == A_WRTE && p.arg0 == (uint32_t)remote &&
            p.arg1 == local) {
            if (p.len) {
                (void)!write(STDOUT_FILENO, p.data, p.len);
                got_any = true;
            }
            conn_send(c, A_OKAY, local, (uint32_t)remote, NULL, 0);
            packet_free(&p);
            continue;
        }
        if (p.cmd == A_CLSE && p.arg0 == (uint32_t)remote &&
            p.arg1 == local) {
            conn_send(c, A_CLSE, local, (uint32_t)remote, NULL, 0);
            packet_free(&p);
            return 0;
        }
        if (p.cmd == A_OKAY && p.arg0 == (uint32_t)remote &&
            p.arg1 == local) {
            packet_free(&p);
            continue;
        }
        packet_free(&p);
    }
}

/* ---------- CLI ---------- */

struct cli_opts {
    const char *serial;
    bool long_listing;
    const char *command;
    int cmd_index;
};

static int cmd_devices(const struct cli_opts *o) {
    struct adb_dev devs[16];
    int n = scan_adb_devices(devs, 16);
    int transport_id = 0;
    if (o->long_listing) fputs("List of devices attached\n", stdout);
    for (int i = 0; i < n; i++) {
        if (o->serial && strcmp(o->serial, devs[i].serial) != 0) continue;
        transport_id++;
        struct adb_conn c;
        enum auth_result st = AUTH_OFFLINE;
        if (conn_open(&c, &devs[i]) == 0) {
            st = adb_connect_auth(&c, 1500, NULL);
            if (st == AUTH_OK) {
                /* Clean session close is not defined at transport level. */
            }
            conn_close(&c);
        }
        const char *state = (st == AUTH_OK) ? "device"
                          : (st == AUTH_UNAUTHORIZED) ? "unauthorized"
                          : "offline";
        if (o->long_listing) {
            if (st == AUTH_OK) {
                printf("%s\tdevice usb:%s product:lineage_j97 "
                       "model:iPad_mini_4 device:j97 transport_id:%d\n",
                       devs[i].serial, devs[i].location, transport_id);
            } else {
                printf("%s\t%s usb:%s transport_id:%d\n",
                       devs[i].serial, state, devs[i].location, transport_id);
            }
        } else {
            printf("%s\t%s\n", devs[i].serial, state);
        }
        fflush(stdout);
    }
    return 0;
}

static int cmd_shell(const struct cli_opts *o, int argc, char **argv) {
    if (o->cmd_index + 1 >= argc) {
        fputs("adb: shell requires a command\n", stderr);
        return 1;
    }
    size_t total = 0;
    for (int i = o->cmd_index + 1; i < argc; i++)
        total += strlen(argv[i]) + 1;
    char *cmd = malloc(total + 1);
    if (!cmd) return 1;
    cmd[0] = '\0';
    for (int i = o->cmd_index + 1; i < argc; i++) {
        if (i > o->cmd_index + 1) strcat(cmd, " ");
        strcat(cmd, argv[i]);
    }

    struct adb_dev devs[16];
    int n = scan_adb_devices(devs, 16);
    int rc = 1;
    for (int i = 0; i < n && rc != 0; i++) {
        if (o->serial && strcmp(o->serial, devs[i].serial) != 0) continue;
        struct adb_conn c;
        if (conn_open(&c, &devs[i]) != 0) continue;
        enum auth_result st = adb_connect_auth(&c, 3000, NULL);
        if (st == AUTH_OK) {
            rc = adb_shell_exec(&c, cmd, 15000);
        } else {
            fprintf(stderr, "adb: device %s is %s\n", devs[i].serial,
                    st == AUTH_UNAUTHORIZED ? "unauthorized" : "offline");
        }
        conn_close(&c);
    }
    if (rc != 0) {
        if (o->serial)
            fprintf(stderr, "adb: device '%s' not found\n", o->serial);
        else if (n == 0)
            fprintf(stderr, "adb: no devices/emulators found\n");
    }
    free(cmd);
    return rc == 0 ? 0 : 1;
}

int main(int argc, char **argv) {
    ensure_home_keys();

    struct cli_opts o;
    memset(&o, 0, sizeof(o));
    int i = 1;
    for (; i < argc; i++) {
        const char *a = argv[i];
        if (strcmp(a, "-L") == 0 || strcmp(a, "-H") == 0 ||
            strcmp(a, "-P") == 0) {
            if (i + 1 < argc) i++;
        } else if (strcmp(a, "-s") == 0) {
            if (i + 1 < argc) o.serial = argv[++i];
        } else if (strcmp(a, "-l") == 0) {
            o.long_listing = true;
        } else if (strcmp(a, "-d") == 0 || strcmp(a, "-e") == 0) {
            /* accepted and ignored */
        } else if (a[0] == '-') {
            /* ignore unknown option */
        } else {
            o.command = a;
            o.cmd_index = i;
            break;
        }
    }
    if (!o.command) {
        fputs("libadb.so: usage: [-L tcp:127.0.0.1:5038] [-s SERIAL] "
              "devices [-l] | shell <cmd> | kill-server\n", stderr);
        return 1;
    }
    if (strcmp(o.command, "devices") == 0) {
        for (int j = o.cmd_index + 1; j < argc; j++) {
            if (strcmp(argv[j], "-l") == 0) o.long_listing = true;
        }
        return cmd_devices(&o);
    }
    if (strcmp(o.command, "shell") == 0) return cmd_shell(&o, argc, argv);
    if (strcmp(o.command, "kill-server") == 0 ||
        strcmp(o.command, "start-server") == 0) {
        return 0;
    }
    if (strcmp(o.command, "version") == 0) {
        puts("Android Debug Bridge version 1.0.41 (libadb j97-booter)");
        return 0;
    }
    fprintf(stderr, "libadb.so: unsupported command '%s'\n", o.command);
    return 1;
}
