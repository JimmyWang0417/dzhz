#pragma once
#include <errno.h>
#include <fcntl.h>
#include <sys/file.h>
#include <unistd.h>

// Lock an inode that survives atomic replacement of the data file. Closing the
// descriptor (including process teardown) releases ownership. Never unlink it.
static inline int acquire_snapshot_lock(const char *path) {
    int fd;
    do {
        fd = open(path, O_RDWR | O_CREAT | O_CLOEXEC | O_NOFOLLOW, 0600);
    } while (fd < 0 && errno == EINTR);
    if (fd < 0) return -1;
    int result;
    do {
        result = flock(fd, LOCK_EX);
    } while (result < 0 && errno == EINTR);
    if (result == 0) return fd;
    close(fd);
    return -1;
}
