// SPDX-License-Identifier: GPL-3.0-only
// One invocation, one already authorized endpoint, no DNS traffic or shell.
// The launcher MUST first authenticate the installed APK, its UID and both
// installed executables. No program, descriptor or pathname comes from IPC.
#define _GNU_SOURCE
#include <arpa/inet.h>
#include <errno.h>
#include <fcntl.h>
#include <signal.h>
#include <stddef.h>
#include <stdio.h>
#include <string.h>
#include <sys/socket.h>
#include <sys/stat.h>
#include <sys/un.h>
#include <unistd.h>


#include <ifaddrs.h>
#include <net/if.h>
#include <limits.h>
#include <linux/capability.h>
#include <sys/prctl.h>
#include <sys/syscall.h>

static _Noreturn void fail_with_status(const char *step, int code, int status) {
    fprintf(stderr, "FAIL %s errno=%d\n", step, code);
    _exit(status); // Also closes descriptors delivered with malformed messages.
}

static int failure_status(const char *step, int code) {
    if (!strcmp(step, "uid")) return 1;
    if (code == EADDRINUSE && (!strcmp(step, "udp-bind") || !strcmp(step, "tcp-bind"))) return 72;
    if (code == EADDRNOTAVAIL) return 74;
    // Local identity checks also report EACCES. Never suggest granting
    // additional rights for a mismatched process, executable or socket.
    if ((code == EACCES || code == EPERM) && strcmp(step, "credentials") &&
        strcmp(step, "engine") && strcmp(step, "owner")) return 73;
    return 75;
}

static _Noreturn void fail(const char *step, int code) {
    fail_with_status(step, code, failure_status(step, code));
}


static int decimal(const char *s, int low, int high) {
    int n = 0;
    if (*s < '1' || *s > '9') fail("argument", EINVAL);
    for (; *s; ++s) {
        if (*s < '0' || *s > '9') fail("argument", EINVAL);
        n = n * 10 + (*s - '0'); // Previous value never exceeds 4194303.
        if (n > high) fail("range", ERANGE);
    }
    if (n < low) fail("range", ERANGE);
    return n;
}


struct endpoint {
    struct in_addr host;
    uint32_t mask;
    const char *iface;
};

static struct endpoint parse_endpoint(const char *spec, const char *iface) {
    const char *slash = strchr(spec, '/');
    if (!slash || slash == spec || slash-spec >= INET_ADDRSTRLEN ||
        !*iface || strlen(iface) >= IFNAMSIZ ||
        strspn(iface, "abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789_.-") != strlen(iface))
        fail("arguments", EINVAL);
    char text[INET_ADDRSTRLEN] = {0};
    memcpy(text, spec, slash-spec);
    unsigned bits = (unsigned)decimal(slash+1, 16, 30);
    struct endpoint target = { .mask = UINT32_MAX << (32-bits), .iface = iface };
    if (inet_pton(AF_INET, text, &target.host) != 1) fail("address", EINVAL);
    uint32_t ip = ntohl(target.host.s_addr);
    if (((ip & 0xff000000U) != 0x0a000000U && (ip & 0xfff00000U) != 0xac100000U &&
         (ip & 0xffff0000U) != 0xc0a80000U) ||
        (ip & ~target.mask) == 0 || (ip & ~target.mask) == ~target.mask)
        fail("private", EINVAL);
    return target;
}

static void check_link(const struct endpoint *target) {
    struct ifaddrs *list = NULL;
    if (getifaddrs(&list) != 0) fail("interfaces", errno);
    int matches = 0;
    for (struct ifaddrs *p = list; p; p = p->ifa_next) {
        if (!p->ifa_addr || p->ifa_addr->sa_family != AF_INET ||
            ((struct sockaddr_in *)p->ifa_addr)->sin_addr.s_addr != target->host.s_addr) continue;
        if (!p->ifa_name || strcmp(p->ifa_name, target->iface) || !(p->ifa_flags & IFF_UP)
            || (p->ifa_flags & (IFF_LOOPBACK | IFF_POINTOPOINT))
            || !p->ifa_netmask || p->ifa_netmask->sa_family != AF_INET
            || ((struct sockaddr_in *)p->ifa_netmask)->sin_addr.s_addr != htonl(target->mask))
            fail("interface", EADDRNOTAVAIL);
        ++matches;
    }
    freeifaddrs(list);
    if (matches != 1) fail("target", EADDRNOTAVAIL);
}

// The kernel supplies the peer PID. Require the exact engine installed
// beside this executable, rather than any process running under this UID.
static void check_engine(pid_t pid, uid_t uid) {
    struct stat expected, actual, data;
    char path[PATH_MAX], peer[64];
    ssize_t n = readlink("/proc/self/exe", path, sizeof path - 1);
    if (n <= 0 || n >= (ssize_t)sizeof path - 1) fail("path", EINVAL);
    path[n] = 0;
    char *file = strrchr(path, '/');
    if (!file || strcmp(file, "/libdgbind.so") || strncmp(path, "/data/app/", 10) ||
        (size_t)(file-path) + sizeof "/libadguardhome.so" > sizeof path)
        fail("install", EINVAL);
    memcpy(file, "/libadguardhome.so", sizeof "/libadguardhome.so");
    snprintf(peer, sizeof peer, "/proc/%d/exe", pid);
    if (stat("/data/user/0/io.droiddns.app", &data) || !S_ISDIR(data.st_mode) || data.st_uid != uid ||
        lstat(path, &expected) || !S_ISREG(expected.st_mode) || expected.st_uid == uid ||
        (expected.st_mode & (S_IWGRP | S_IWOTH)) || stat(peer, &actual) ||
        actual.st_dev != expected.st_dev || actual.st_ino != expected.st_ino)
        fail("engine", EACCES);
}

static void restrict_capabilities(void) {
    struct __user_cap_header_struct h = { .version = _LINUX_CAPABILITY_VERSION_3, .pid = 0 };
    struct __user_cap_data_struct caps[2] = {0};
    const uint32_t only = 1U << CAP_NET_BIND_SERVICE;
    caps[0].permitted = caps[0].effective = only;
    if (prctl(PR_SET_NO_NEW_PRIVS, 1, 0, 0, 0) || syscall(SYS_capset, &h, caps))
        fail("capset", errno);
    memset(caps, 0, sizeof caps);
    if (syscall(SYS_capget, &h, caps) || caps[0].permitted != only || caps[0].effective != only ||
        caps[0].inheritable || caps[1].effective || caps[1].permitted || caps[1].inheritable)
        fail("caps", EPERM);
}

static void identify(int channel) {
    int file = open("/proc/self/exe", O_RDONLY | O_CLOEXEC);
    if (file < 0) fail("self", errno);
    char marker = 'H';
    struct iovec vec = { .iov_base = &marker, .iov_len = 1 };
    union { struct cmsghdr align; char data[CMSG_SPACE(sizeof(int))]; } buf = {0};
    struct msghdr msg = { .msg_iov = &vec, .msg_iovlen = 1,
                          .msg_control = buf.data, .msg_controllen = sizeof buf.data };
    struct cmsghdr *c = CMSG_FIRSTHDR(&msg);
    c->cmsg_level = SOL_SOCKET;
    c->cmsg_type = SCM_RIGHTS;
    c->cmsg_len = CMSG_LEN(sizeof file);
    memcpy(CMSG_DATA(c), &file, sizeof file);
    if (sendmsg(channel, &msg, MSG_NOSIGNAL) != 1 || close(file)) fail("hello", errno);
}

static int connect_app(uid_t uid) {
    int fd = socket(AF_UNIX, SOCK_STREAM | SOCK_CLOEXEC, 0);
    if (fd < 0) fail("channel", errno);
    struct sockaddr_un ep = { .sun_family = AF_UNIX };
    int n = snprintf(ep.sun_path + 1, sizeof ep.sun_path - 1,
                     "io.droiddns.app.bind53.%u", uid);
    if (n < 1 || (size_t)n >= sizeof ep.sun_path - 1) fail("address", EINVAL);
    socklen_t len = offsetof(struct sockaddr_un, sun_path) + 1 + n;
    if (connect(fd, (const struct sockaddr *)&ep, len)) fail("connect", errno);
    struct ucred peer = {0};
    len = sizeof peer;
    if (getsockopt(fd, SOL_SOCKET, SO_PEERCRED, &peer, &len)) fail("peer", errno);
    if (len != sizeof peer || peer.pid <= 1 || peer.pid == getpid() || peer.uid != uid || peer.gid != (gid_t)uid)
        fail("credentials", EACCES);
    check_engine(peer.pid, uid);
    return fd;
}

static void receive_pair(int channel, int pair[2]) {
    char marker[1];
    struct iovec vec = { .iov_base = marker, .iov_len = sizeof marker };
    union { struct cmsghdr align; char data[CMSG_SPACE(2 * sizeof(int))]; } buf = {0};
    struct msghdr msg = { .msg_iov = &vec, .msg_iovlen = 1,
                          .msg_control = buf.data, .msg_controllen = sizeof buf.data };
    ssize_t n = recvmsg(channel, &msg, MSG_CMSG_CLOEXEC);
    if (n < 0) fail("receive", errno);
    if (n != 1 || marker[0] != 'B' || (msg.msg_flags & (MSG_CTRUNC | MSG_TRUNC)) ||
        msg.msg_controllen != sizeof buf.data) fail("message", EPROTO);
    struct cmsghdr *c = CMSG_FIRSTHDR(&msg);
    if (!c || c->cmsg_level != SOL_SOCKET || c->cmsg_type != SCM_RIGHTS ||
        c->cmsg_len != CMSG_LEN(2 * sizeof(int)) || CMSG_NXTHDR(&msg, c))
        fail("rights", EPROTO);
    memcpy(pair, CMSG_DATA(c), 2 * sizeof(int));
}

static void require_option(int fd, int option, int expected, const char *step) {
    int actual;
    socklen_t len = sizeof actual;
    if (getsockopt(fd, SOL_SOCKET, option, &actual, &len)) fail(step, errno);
    if (len != sizeof actual || actual != expected) fail(step, EINVAL);
}

static void check_socket(int fd, uid_t uid, int type, in_addr_t bound) {
    struct stat status;
    if (fstat(fd, &status)) fail("fstat", errno);
    if (!S_ISSOCK(status.st_mode) || status.st_uid != uid) fail("owner", EACCES);
    require_option(fd, SO_DOMAIN, AF_INET, "domain");
    require_option(fd, SO_TYPE, type, "type");
    require_option(fd, SO_PROTOCOL, type == SOCK_DGRAM ? IPPROTO_UDP : IPPROTO_TCP, "protocol");
    require_option(fd, SO_REUSEADDR, 0, "reuseaddr");
    require_option(fd, SO_REUSEPORT, 0, "reuseport");
    require_option(fd, SO_ACCEPTCONN, 0, "listening");
    struct sockaddr_in addr = {0};
    socklen_t len = sizeof addr;
    if (getpeername(fd, (struct sockaddr *)&addr, &len) == 0) fail("connected", EISCONN);
    if (errno != ENOTCONN) fail("getpeername", errno);
    len = sizeof addr;
    if (getsockname(fd, (struct sockaddr *)&addr, &len)) fail("getsockname", errno);
    if (len != sizeof addr || addr.sin_family != AF_INET ||
        addr.sin_addr.s_addr != bound ||
        addr.sin_port != htons(bound ? 53 : 0)) fail("endpoint", EINVAL);
}


// Match the independently approved request byte for byte. recvmsg above
// consumes only 'B', since Unix streams may coalesce it with this frame.
static void confirm_target(int channel, const char *addr, const char *iface) {
    char expected[64], actual[64];
    int n = snprintf(expected, sizeof expected, "%s %s\n", addr, iface);
    if (n <= 0 || (size_t)n >= sizeof expected ||
        recv(channel, actual, n, MSG_WAITALL) != n || memcmp(actual, expected, n))
        fail("request", EPROTO);
}

int main(int argc, char **argv) {
    if (getuid() != 0 || geteuid() != 0) fail("uid", EPERM);
    if (argc != 4) fail("arguments", EINVAL);
    sigset_t mask;
    if (signal(SIGALRM, SIG_DFL) == SIG_ERR || sigemptyset(&mask) ||
        sigaddset(&mask, SIGALRM) || sigprocmask(SIG_UNBLOCK, &mask, NULL))
        fail("alarm", errno);
    alarm(6);

    int selinux = open("/sys/fs/selinux/enforce", O_RDONLY | O_CLOEXEC | O_NOFOLLOW);
    char mode[2];
    if (selinux < 0 || read(selinux, mode, sizeof mode) != 1)
        fail_with_status("enforcing", EPERM, 71);
    if (mode[0] == '0') fail_with_status("enforcing", EPERM, 70);
    if (mode[0] != '1' || close(selinux)) fail_with_status("enforcing", EPERM, 71);
    const uid_t uid = (uid_t)decimal(argv[1], 10000, 19999);
    const struct endpoint ep = parse_endpoint(argv[2], argv[3]);
    check_link(&ep);
    const int channel = connect_app(uid);
    restrict_capabilities();
    identify(channel);
    int pair[2];
    receive_pair(channel, pair);
    confirm_target(channel, argv[2], argv[3]);
    check_socket(pair[0], uid, SOCK_DGRAM, 0);
    check_socket(pair[1], uid, SOCK_STREAM, 0);
    check_link(&ep);
    const struct sockaddr_in target = {
        .sin_family = AF_INET, .sin_addr = ep.host, .sin_port = htons(53)
    };
    if (bind(pair[0], (const struct sockaddr *)&target, sizeof target)) fail("udp-bind", errno);
    if (bind(pair[1], (const struct sockaddr *)&target, sizeof target)) fail("tcp-bind", errno);
    check_socket(pair[0], uid, SOCK_DGRAM, ep.host.s_addr);
    check_socket(pair[1], uid, SOCK_STREAM, ep.host.s_addr);
    check_link(&ep);
    if (close(pair[0]) || close(pair[1])) fail("close", errno);
    ssize_t n = send(channel, "K", 1, MSG_NOSIGNAL);
    if (n != 1) fail("ack", n < 0 ? errno : EIO);
    _exit(0);
}
