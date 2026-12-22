// Included only in the generated probe. Separate handles contend for the same row.
#include <pthread.h>
#include <stdio.h>
#include <unistd.h>

enum { ROUNDS = 20 };

static int read_counter(void *db, int64_t *value)
{
    void *cursor = replay_query(db, "SELECT n FROM counter");
    if (!cursor) return 0;
    int success = replay_count(cursor) == 1 && !replay_next(cursor) && !replay_long(cursor, 0, value);
    return !replay_destroy(cursor) && success;
}

static void *increment(void *db)
{
    for (int i = 0; i < ROUNDS; i++) {
#ifdef SPLIT_READER
        if (replay_begin_legacy(db)) return NULL;
#else
        if (replay_begin(db)) return NULL;
#endif
        int64_t n;
        char sql[96];
        if (!read_counter(db, &n)) {
            replay_rollback(db);
            return NULL;
        }
        usleep(1000);
        snprintf(sql, sizeof(sql), "UPDATE counter SET n=%lld", (long long)n + 1);
        if (replay_exec(db, sql) || replay_commit(db)) {
            replay_rollback(db);
            return NULL;
        }
    }
    return db;
}

static int check_writers(const char *dir, const char *prefix)
{
    char file[96];
    snprintf(file, sizeof(file), "%swriters.db", prefix);
    void *a = replay_open(dir, file);
    void *b = replay_open(dir, file);
    int ok = 0;
    if (a && b && !replay_exec(a, "CREATE TABLE counter(n INTEGER)") &&
        !replay_exec(a, "INSERT INTO counter VALUES(0)")) {
        pthread_t thread;
        if (!pthread_create(&thread, NULL, increment, a)) {
            void *left = NULL;
            void *right = increment(b);
            int64_t n;
            ok = !pthread_join(thread, &left) && left && right && read_counter(a, &n) && n == 2 * ROUNDS;
        }
    }
    if (a) replay_close(a);
    if (b) replay_close(b);
    return ok;
}
