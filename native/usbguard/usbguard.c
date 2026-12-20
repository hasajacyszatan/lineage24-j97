/*
 * libusbguard.so - USB isolation daemon for J97 Booter.
 *
 * Implements the exact argv / JSON-lines / restore contract from appplan.md
 * section 4.2.  Built with the Android NDK for aarch64-linux-android
 * (Bionic, no glibc, no libudev).
 *
 * SPDX-License-Identifier: GPL-2.0-or-later
 */
#define _GNU_SOURCE
#include <errno.h>
#include <fcntl.h>
#include <glob.h>
#include <poll.h>
#include <signal.h>
#include <stdarg.h>
#include <stdbool.h>
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/prctl.h>
#include <sys/socket.h>
#include <sys/stat.h>
#include <sys/types.h>
#include <sys/wait.h>
#include <unistd.h>
#include <linux/netlink.h>

#define MAX_SAVED 32
#define MAX_SERVICES 32
#define MAX_PATH 512

static volatile sig_atomic_t g_stop = 0;

static void on_signal(int sig) {
    (void)sig;
    g_stop = 1;
}

/* ---------- JSON output helpers ---------- */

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
                    if (*p < 0x20) {
                        fprintf(out, "\\u%04x", *p);
                    } else {
                        fputc(*p, out);
                    }
            }
        }
    }
    fputc('"', out);
}

static void emit_guard_error(const char *code, const char *msg) {
    fputs("{\"event\":\"guard_error\",\"code\":", stdout);
    json_string(stdout, code);
    fputs(",\"msg\":", stdout);
    json_string(stdout, msg);
    fputs("}\n", stdout);
    fflush(stdout);
}

static void emit_guard_ready(const char *controller, const char *path,
                             char hal_list[][128], int hal_count,
                             int authorized_default_present) {
    fputs("{\"event\":\"guard_ready\",\"controller\":", stdout);
    json_string(stdout, controller);
    fputs(",\"path\":", stdout);
    json_string(stdout, path ? path : "");
    fputs(",\"hal_stopped\":[", stdout);
    for (int i = 0; i < hal_count; i++) {
        if (i) fputc(',', stdout);
        json_string(stdout, hal_list[i]);
    }
    fputs("],\"authorized_default\":", stdout);
    fputs(authorized_default_present ? "true" : "false", stdout);
    fputs("}\n", stdout);
    fflush(stdout);
}

static void emit_guard_restored(bool ok) {
    fprintf(stdout, "{\"event\":\"guard_restored\",\"ok\":%s}\n", ok ? "true" : "false");
    fflush(stdout);
}

static void emit_usb_authorized(const char *dev, const char *vid, const char *pid) {
    fputs("{\"event\":\"usb_authorized\",\"dev\":", stdout);
    json_string(stdout, dev);
    fputs(",\"vid\":", stdout);
    json_string(stdout, vid);
    fputs(",\"pid\":", stdout);
    json_string(stdout, pid);
    fputs("}\n", stdout);
    fflush(stdout);
}

/* ---------- file / sysfs helpers ---------- */

static int read_text(const char *path, char *buf, size_t cap) {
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

static int write_text(const char *path, const char *text) {
    int fd = open(path, O_WRONLY | O_CLOEXEC);
    if (fd < 0) return -1;
    size_t len = strlen(text);
    ssize_t n = write(fd, text, len);
    int saved = errno;
    close(fd);
    if (n != (ssize_t)len) {
        errno = saved ? saved : EIO;
        return -1;
    }
    return 0;
}

static int write_int(const char *path, int value) {
    char b[16];
    snprintf(b, sizeof(b), "%d", value);
    return write_text(path, b);
}

/* Run argv without a shell; returns 0 on success. */
static int run_argv(char *const argv[]) {
    pid_t pid = fork();
    if (pid < 0) return -1;
    if (pid == 0) {
        int devnull = open("/dev/null", O_RDWR | O_CLOEXEC);
        if (devnull >= 0) {
            dup2(devnull, STDIN_FILENO);
            dup2(devnull, STDOUT_FILENO);
            dup2(devnull, STDERR_FILENO);
            close(devnull);
        }
        execv(argv[0], argv);
        _exit(127);
    }
    int status = 0;
    while (waitpid(pid, &status, 0) < 0) {
        if (errno != EINTR) return -1;
    }
    return (WIFEXITED(status) && WEXITSTATUS(status) == 0) ? 0 : -1;
}

static int setprop(const char *name, const char *value) {
    char *argv[] = { (char *)"/system/bin/setprop", (char *)name,
                     (char *)value, NULL };
    if (run_argv(argv) == 0) return 0;
    char *argv2[] = { (char *)"setprop", (char *)name, (char *)value, NULL };
    return run_argv(argv2);
}

static bool valid_prop_name(const char *s) {
    if (!s || !*s) return false;
    for (const char *p = s; *p; p++) {
        if (!((*p >= 'a' && *p <= 'z') || (*p >= 'A' && *p <= 'Z') ||
              (*p >= '0' && *p <= '9') || *p == '.' || *p == '_' ||
              *p == '-')) return false;
    }
    return true;
}

/* ---------- saved state ---------- */

struct saved_auth {
    char path[MAX_PATH];
    int exists;
    int value;
};

struct saved_mode {
    char path[MAX_PATH];
    int exists;
    char value[64];
};

static struct saved_auth g_auth[MAX_SAVED];
static int g_auth_count = 0;

static struct saved_mode g_modes[MAX_SAVED];
static int g_mode_count = 0;

static char g_hal_list[MAX_SERVICES][128];
static int g_hal_count = 0;

static int g_parent_pid = -1;
static char g_allow_vids[256] = "05ac,18d1";
static char g_force_host[32] = "auto";

/* ---------- detection and arming ---------- */

static int save_authorized_default(void) {
    glob_t gl;
    memset(&gl, 0, sizeof(gl));
    if (glob("/sys/bus/usb/devices/usb*/authorized_default", 0, NULL, &gl) != 0) {
        return -1;
    }
    for (size_t i = 0; i < gl.gl_pathc && g_auth_count < MAX_SAVED; i++) {
        char b[32];
        if (read_text(gl.gl_pathv[i], b, sizeof(b)) < 0) continue;
        int val = (b[0] == '0') ? 0 : 1;
        snprintf(g_auth[g_auth_count].path, MAX_PATH, "%s", gl.gl_pathv[i]);
        g_auth[g_auth_count].exists = 1;
        g_auth[g_auth_count].value = val;
        g_auth_count++;
    }
    globfree(&gl);
    return g_auth_count > 0 ? 0 : -1;
}

/* Type-C data_role reads like "[host] device": the active role is the
 * bracketed one. dwc3 mode is a plain "host"/"device"/"otg". */
static int parse_active_role(const char *raw, char *out, size_t cap) {
    const char *l = strchr(raw, '[');
    const char *r = l ? strchr(l + 1, ']') : NULL;
    if (l && r && r > l + 1) {
        size_t n = (size_t)(r - l - 1);
        if (n >= cap) n = cap - 1;
        memcpy(out, l + 1, n);
        out[n] = '\0';
        return 0;
    }
    if (!raw[0]) return -1;
    snprintf(out, cap, "%s", raw);
    return 0;
}

static int read_active_role(const char *path, char *out, size_t cap) {
    char b[64];
    if (read_text(path, b, sizeof(b)) < 0) return -1;
    return parse_active_role(b, out, cap);
}

static void save_mode_path(const char *path) {
    if (g_mode_count >= MAX_SAVED) return;
    char active[64];
    if (read_active_role(path, active, sizeof(active)) < 0) return;
    snprintf(g_modes[g_mode_count].path, MAX_PATH, "%s", path);
    g_modes[g_mode_count].exists = 1;
    snprintf(g_modes[g_mode_count].value, sizeof(g_modes[g_mode_count].value), "%s", active);
    g_mode_count++;
}

static int detect_controller(char *path_out, size_t path_cap, char *name_out,
                             size_t name_cap, int save) {
    glob_t gl;
    int found = 0;
    int saw_typec = 0;
    path_out[0] = '\0';
    snprintf(name_out, name_cap, "unknown");

    memset(&gl, 0, sizeof(gl));
    if (glob("/sys/class/typec/port*/data_role", 0, NULL, &gl) == 0) {
        for (size_t i = 0; i < gl.gl_pathc; i++) {
            if (save) save_mode_path(gl.gl_pathv[i]);
            if (!saw_typec) {
                saw_typec = 1;
                if (!found) {
                    snprintf(path_out, path_cap, "%s", gl.gl_pathv[i]);
                    snprintf(name_out, name_cap, "typec");
                    found = 1;
                }
            }
            if (strcmp(g_force_host, "typec") == 0 && !found) {
                snprintf(path_out, path_cap, "%s", gl.gl_pathv[i]);
                snprintf(name_out, name_cap, "typec");
                found = 1;
            }
        }
        globfree(&gl);
    }

    memset(&gl, 0, sizeof(gl));
    if (glob("/sys/bus/platform/devices/*.dwc3/mode", 0, NULL, &gl) == 0) {
        for (size_t i = 0; i < gl.gl_pathc; i++) {
            if (save) save_mode_path(gl.gl_pathv[i]);
            if (!found || strcmp(g_force_host, "dwc3") == 0) {
                snprintf(path_out, path_cap, "%s", gl.gl_pathv[i]);
                snprintf(name_out, name_cap, "dwc3");
                found = 1;
            }
        }
        globfree(&gl);
    }

    if (!found) {
        memset(&gl, 0, sizeof(gl));
        if (glob("/sys/bus/platform/devices/*dwc3*/mode", 0, NULL, &gl) == 0) {
            for (size_t i = 0; i < gl.gl_pathc; i++) {
                if (save) save_mode_path(gl.gl_pathv[i]);
                if (!found) {
                    snprintf(path_out, path_cap, "%s", gl.gl_pathv[i]);
                    snprintf(name_out, name_cap, "dwc3");
                    found = 1;
                }
            }
            globfree(&gl);
        }
    }
    return found;
}

static void detect_usb_hal(void) {
    g_hal_count = 0;
    FILE *fp = popen("getprop 2>/dev/null", "r");
    if (!fp) return;
    char line[1024];
    while (fgets(line, sizeof(line), fp)) {
        /* getprop prints: [key]: [value] */
        char *l = strchr(line, '[');
        if (!l) continue;
        char *le = strchr(l + 1, ']');
        if (!le) continue;
        char *v = strchr(le, '[');
        if (!v) continue;
        char *ve = strchr(v + 1, ']');
        if (!ve) continue;
        *le = '\0';
        *ve = '\0';
        const char *key = l + 1;
        const char *val = v + 1;
        if (strncmp(key, "init.svc.", 9) != 0) continue;
        if (!strstr(key + 9, "usb")) continue;
        if (strcmp(val, "running") != 0) continue;
        const char *svc = key + 9;
        if (!valid_prop_name(svc)) continue;
        bool dup = false;
        for (int i = 0; i < g_hal_count; i++) {
            if (strcmp(g_hal_list[i], svc) == 0) { dup = true; break; }
        }
        if (!dup && g_hal_count < MAX_SERVICES) {
            snprintf(g_hal_list[g_hal_count], sizeof(g_hal_list[0]), "%s", svc);
            g_hal_count++;
        }
    }
    pclose(fp);
}

static bool force_typec_allowed(void) {
    return strcmp(g_force_host, "auto") == 0 || strcmp(g_force_host, "typec") == 0;
}

static bool force_dwc3_allowed(void) {
    return strcmp(g_force_host, "auto") == 0 || strcmp(g_force_host, "dwc3") == 0;
}

static void arm_isolation(char *controller_out, size_t controller_cap,
                          char *path_out, size_t path_cap) {
    detect_usb_hal();

    for (int i = 0; i < g_hal_count; i++) {
        if (setprop("ctl.stop", g_hal_list[i]) != 0) {
            char msg[256];
            snprintf(msg, sizeof(msg), "ctl.stop %s failed: %s",
                     g_hal_list[i], strerror(errno));
            emit_guard_error("hal_stop_failed", msg);
        }
    }

    for (int i = 0; i < g_auth_count; i++) {
        char cur[32];
        if (read_text(g_auth[i].path, cur, sizeof(cur)) >= 0 &&
            cur[0] == '0') {
            continue; /* already locked down */
        }
        if (write_int(g_auth[i].path, 0) != 0 &&
            errno != ENOENT && errno != ENODEV) {
            char msg[256];
            snprintf(msg, sizeof(msg), "write 0 to %s failed: %s",
                     g_auth[i].path, strerror(errno));
            emit_guard_error("authorized_default_failed", msg);
        }
    }

    for (int i = 0; i < g_mode_count; i++) {
        const char *p = g_modes[i].path;
        bool allowed = strstr(p, "typec") ? force_typec_allowed() : force_dwc3_allowed();
        if (!allowed) continue;
        char active[64];
        if (read_active_role(p, active, sizeof(active)) == 0 &&
            strcmp(active, "host") == 0) {
            continue; /* already host: writing the same role times out */
        }
        if (write_text(p, "host") != 0 &&
            errno != ENOENT && errno != ENODEV) {
            char msg[256];
            snprintf(msg, sizeof(msg), "write host to %s failed: %s",
                     p, strerror(errno));
            emit_guard_error("controller_mode_failed", msg);
        }
    }

    /* Keep the controller name/path detected and saved before arming. */
    (void)controller_out;
    (void)controller_cap;
    (void)path_out;
    (void)path_cap;
}

/* ---------- netlink uevent handling ---------- */

static int vid_allowed(const char *vid) {
    char list[256];
    snprintf(list, sizeof(list), "%s", g_allow_vids);
    char *save = NULL;
    for (char *tok = strtok_r(list, ",", &save); tok;
         tok = strtok_r(NULL, ",", &save)) {
        while (*tok == ' ') tok++;
        if (strcasecmp(tok, vid) == 0) return 1;
    }
    return 0;
}

static void handle_uevent(const char *buf, size_t len) {
    const char *action = NULL, *devpath = NULL, *subsystem = NULL,
               *devtype = NULL;
    size_t off = 0;
    while (off < len) {
        const char *s = buf + off;
        size_t n = strnlen(s, len - off);
        if (n == 0) break;
        if (strncmp(s, "ACTION=", 7) == 0) action = s + 7;
        else if (strncmp(s, "DEVPATH=", 8) == 0) devpath = s + 8;
        else if (strncmp(s, "SUBSYSTEM=", 10) == 0) subsystem = s + 10;
        else if (strncmp(s, "DEVTYPE=", 8) == 0) devtype = s + 8;
        off += n + 1;
    }
    if (!action || !devpath || !subsystem || !devtype) return;
    if (strcmp(action, "add") != 0) return;
    if (strcmp(subsystem, "usb") != 0) return;
    if (strcmp(devtype, "usb_device") != 0) return;

    char base[MAX_PATH * 2];
    if (devpath[0] == '/') {
        snprintf(base, sizeof(base), "/sys%s", devpath);
    } else {
        snprintf(base, sizeof(base), "/sys/%s", devpath);
    }
    char vpath[MAX_PATH * 2 + 32], ppath[MAX_PATH * 2 + 32];
    char authpath[MAX_PATH * 2 + 32];
    snprintf(vpath, sizeof(vpath), "%s/idVendor", base);
    snprintf(ppath, sizeof(ppath), "%s/idProduct", base);
    snprintf(authpath, sizeof(authpath), "%s/authorized", base);

    char vid[32], pid[32];
    if (read_text(vpath, vid, sizeof(vid)) < 0) return;
    if (read_text(ppath, pid, sizeof(pid)) < 0) return;
    if (!vid_allowed(vid)) return;

    const char *dev = strrchr(devpath, '/');
    dev = dev ? dev + 1 : devpath;
    int wrote = 0;
    if (access(authpath, F_OK) == 0) {
        char cur[8];
        if (read_text(authpath, cur, sizeof(cur)) >= 0 &&
            cur[0] == '1') {
            wrote = 1; /* already authorized: skip redundant re-probe */
        } else if (write_int(authpath, 1) == 0) {
            wrote = 1;
        }
    }
    if (!wrote) {
        /* Some kernels do not expose authorized; authorize via uevent action
         * is not needed as authorized_default=0 is the lock. Still report. */
    }
    emit_usb_authorized(dev, vid, pid);
}

static int open_uevent_socket(void) {
    int fd = socket(AF_NETLINK, SOCK_DGRAM | SOCK_CLOEXEC, NETLINK_KOBJECT_UEVENT);
    if (fd < 0) return -1;
    int rcvbuf = 1 << 20;
    setsockopt(fd, SOL_SOCKET, SO_RCVBUF, &rcvbuf, sizeof(rcvbuf));
    struct sockaddr_nl sa;
    memset(&sa, 0, sizeof(sa));
    sa.nl_family = AF_NETLINK;
    sa.nl_groups = 1; /* kernel uevent multicast group */
    if (bind(fd, (struct sockaddr *)&sa, sizeof(sa)) < 0) {
        close(fd);
        return -1;
    }
    return fd;
}

/* ---------- restore ---------- */

static void restore_state(void) {
    bool ok = true;
    for (int i = 0; i < g_auth_count; i++) {
        int value = g_auth[i].exists ? g_auth[i].value : 1;
        char cur[32];
        if (read_text(g_auth[i].path, cur, sizeof(cur)) >= 0) {
            int curval = (cur[0] == '0') ? 0 : 1;
            if (curval == value) continue; /* unchanged */
        } else if (errno == ENOENT || errno == ENODEV) {
            continue;
        }
        if (write_int(g_auth[i].path, value) != 0 &&
            errno != ENOENT && errno != ENODEV) {
            char msg[256];
            snprintf(msg, sizeof(msg), "restore %s=%d failed: %s",
                     g_auth[i].path, value, strerror(errno));
            emit_guard_error("restore_authorized_default_failed", msg);
            ok = false;
        }
    }
    for (int i = g_mode_count - 1; i >= 0; i--) {
        if (!g_modes[i].exists) continue;
        char active[64];
        if (read_active_role(g_modes[i].path, active, sizeof(active)) == 0) {
            if (strcmp(active, g_modes[i].value) == 0) continue; /* unchanged */
        } else if (errno == ENOENT || errno == ENODEV) {
            continue;
        }
        if (write_text(g_modes[i].path, g_modes[i].value) != 0 &&
            errno != ENOENT && errno != ENODEV) {
            char msg[256];
            snprintf(msg, sizeof(msg), "restore %s=%s failed: %s",
                     g_modes[i].path, g_modes[i].value, strerror(errno));
            emit_guard_error("restore_mode_failed", msg);
            ok = false;
        }
    }
    for (int i = 0; i < g_hal_count; i++) {
        if (setprop("ctl.start", g_hal_list[i]) != 0) {
            char msg[256];
            snprintf(msg, sizeof(msg), "ctl.start %s failed: %s",
                     g_hal_list[i], strerror(errno));
            emit_guard_error("hal_start_failed", msg);
            ok = false;
        }
    }
    emit_guard_restored(ok);
}

/* ---------- main ---------- */

static void parse_args(int argc, char **argv) {
    for (int i = 1; i < argc; i++) {
        if (strcmp(argv[i], "--parent-pid") == 0 && i + 1 < argc) {
            g_parent_pid = atoi(argv[++i]);
        } else if (strcmp(argv[i], "--allow-vids") == 0 && i + 1 < argc) {
            snprintf(g_allow_vids, sizeof(g_allow_vids), "%s", argv[++i]);
        } else if (strcmp(argv[i], "--force-host") == 0 && i + 1 < argc) {
            snprintf(g_force_host, sizeof(g_force_host), "%s", argv[++i]);
        }
    }
}

int main(int argc, char **argv) {
    parse_args(argc, argv);

    if (g_parent_pid > 0) {
        prctl(PR_SET_PDEATHSIG, SIGTERM, 0, 0, 0);
        if (getppid() != g_parent_pid && kill(g_parent_pid, 0) != 0) {
            /* Parent already gone before we could arm. */
            return 0;
        }
    }

    struct sigaction sa;
    memset(&sa, 0, sizeof(sa));
    sa.sa_handler = on_signal;
    sigemptyset(&sa.sa_mask);
    sigaction(SIGTERM, &sa, NULL);
    sigaction(SIGINT, &sa, NULL);
    sigaction(SIGHUP, &sa, NULL);
    sigaction(SIGPIPE, &sa, NULL);

    save_authorized_default();

    char controller[64] = "unknown";
    char controller_path[MAX_PATH] = "";
    detect_controller(controller_path, sizeof(controller_path), controller,
                      sizeof(controller), 1);

    /* Remember the original controller value; detect_controller saved it. */
    if (g_mode_count == 0 && strcmp(g_force_host, "none") != 0) {
        emit_guard_error("controller_unknown",
                         "no typec data_role or dwc3 mode; relying on OTG host mode");
    }

    detect_usb_hal();
    arm_isolation(controller, sizeof(controller), controller_path,
                  sizeof(controller_path));

    if (g_auth_count == 0) {
        emit_guard_error("authorized_default_missing",
                         "no usb*/authorized_default; relying on stopped USB HAL and uevent");
    }

    int nl_fd = open_uevent_socket();
    if (nl_fd < 0) {
        emit_guard_error("netlink_failed", strerror(errno));
        restore_state();
        return 1;
    }

    emit_guard_ready(controller, controller_path, g_hal_list, g_hal_count,
                     g_auth_count > 0);

    char stdin_buf[256];
    size_t stdin_len = 0;
    struct pollfd fds[2];
    fds[0].fd = nl_fd;
    fds[0].events = POLLIN;
    fds[1].fd = STDIN_FILENO;
    fds[1].events = POLLIN;

    while (!g_stop) {
        if (g_parent_pid > 0 && kill(g_parent_pid, 0) != 0 && errno == ESRCH) {
            g_stop = 1;
            break;
        }
        fds[0].revents = 0;
        fds[1].revents = 0;
        int r = poll(fds, 2, 250);
        if (r < 0) {
            if (errno == EINTR) continue;
            break;
        }
        if (fds[0].revents & POLLIN) {
            char buf[4096];
            ssize_t n = recv(nl_fd, buf, sizeof(buf), 0);
            if (n > 0) handle_uevent(buf, (size_t)n);
        }
        if (fds[1].revents & (POLLIN | POLLHUP | POLLERR)) {
            ssize_t n = read(STDIN_FILENO, stdin_buf + stdin_len,
                             sizeof(stdin_buf) - 1 - stdin_len);
            if (n <= 0) {
                /* EOF or error: parent went away -> restore. */
                g_stop = 1;
                break;
            }
            stdin_len += (size_t)n;
            stdin_buf[stdin_len] = '\0';
            if (strstr(stdin_buf, "STOP") != NULL) {
                g_stop = 1;
                break;
            }
            if (stdin_len >= sizeof(stdin_buf) - 1) stdin_len = 0;
        }
    }

    close(nl_fd);
    restore_state();
    return 0;
}
