/*
 * padgrab - read one input device and optionally take it exclusively.
 *
 * Usage: padgrab /dev/input/eventN
 *   stdout: raw struct input_event records from the device
 *   stdin:  'G' = grab (Android stops seeing the device), 'U' = release
 *   Exits when stdin closes or the device goes away. The kernel releases the
 *   grab automatically when this process exits, so a crash can't leave the
 *   controller stuck.
 */
#include <errno.h>
#include <fcntl.h>
#include <linux/input.h>
#include <poll.h>
#include <stdio.h>
#include <string.h>
#include <sys/ioctl.h>
#include <unistd.h>

static int write_all(int fd, const void *buf, size_t len) {
    const char *p = buf;
    while (len > 0) {
        ssize_t n = write(fd, p, len);
        if (n < 0) {
            if (errno == EINTR) continue;
            return -1;
        }
        p += n;
        len -= (size_t)n;
    }
    return 0;
}

int main(int argc, char **argv) {
    if (argc != 2) {
        fprintf(stderr, "usage: padgrab /dev/input/eventN\n");
        return 64;
    }
    int fd = open(argv[1], O_RDONLY | O_CLOEXEC);
    if (fd < 0) {
        fprintf(stderr, "open %s: %s\n", argv[1], strerror(errno));
        return 1;
    }
    struct pollfd p[2] = {{fd, POLLIN, 0}, {0, POLLIN, 0}};
    struct input_event ev;
    char cmd[64];

    for (;;) {
        if (poll(p, 2, -1) < 0) {
            if (errno == EINTR) continue;
            return 1;
        }
        if (p[0].revents & (POLLERR | POLLHUP | POLLNVAL)) return 2;
        if (p[0].revents & POLLIN) {
            ssize_t n = read(fd, &ev, sizeof ev);
            if (n != (ssize_t)sizeof ev) {
                if (n < 0 && errno == EINTR) continue;
                return 2;
            }
            if (write_all(1, &ev, sizeof ev) < 0) return 3;
        }
        if (p[1].revents & POLLIN) {
            ssize_t n = read(0, cmd, sizeof cmd);
            if (n <= 0) return 0;
            for (ssize_t i = 0; i < n; i++) {
                if (cmd[i] == 'G' || cmd[i] == 'U') {
                    int on = cmd[i] == 'G';
                    if (ioctl(fd, EVIOCGRAB, on) < 0) {
                        fprintf(stderr, "%s failed: %s\n", on ? "grab" : "release", strerror(errno));
                    }
                }
            }
        } else if (p[1].revents & (POLLHUP | POLLERR | POLLNVAL)) {
            return 0;
        }
    }
}
