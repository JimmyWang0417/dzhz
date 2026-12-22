"""Generate a test-only NDK probe using the production cinterop implementation and JVM SQL trace."""
import argparse
import json
import re
from pathlib import Path

parser = argparse.ArgumentParser()
parser.add_argument("--legacy", action="store_true", help="Simulate devices without the API 18 transaction symbols")
args = parser.parse_args()
harmony = Path(__file__).resolve().parents[3]
fixture = "Legacy" if args.legacy else "Fixture"
steps = json.loads((harmony / f"tests/build/rdb-probe/{fixture}.json").read_text())
assert steps
print((harmony / "client/src/nativeInterop/cinterop/replayRdb.def").read_text().split("\n---\n")[1])
print(f"#define run_trace run_{fixture}")
print(f'#define TRACE_NAME "{fixture}"')
if args.legacy:
    print("#define SPLIT_READER")
print((Path(__file__).parent / "writers.h").read_text())
print(r"""
#include <stdio.h>
#include <string.h>
#include <unistd.h>
#include <inttypes.h>

#define CHECK(ok) do { if (!(ok)) { printf("RDBPROBE FAIL step=%d line=%d\n",step,__LINE__); return step+1; } } while(0)
int run_trace(const char *dir) {
    int step = -1;

    char prefix[64];
    snprintf(prefix,sizeof(prefix),TRACE_NAME "_%d_",getpid());
    OH_Cursor *cursor;
""")
names = set()


def literal(value):
    return json.dumps(value, ensure_ascii=False)


for index, item in enumerate(steps):
    name = item["db"]
    assert re.fullmatch("[a-z0-9]+[.]db", name)
    db = "db_" + name[:-3]
    op = item["op"]
    sql = literal(item["sql"])
    print(f"step={index};")
    if name not in names:
        names.add(name)
        print(f'char file_{db}[128]; snprintf(file_{db},128,"%s{name}",prefix); void *{db};')
        print(f"CHECK(({db}=replay_open(dir,file_{db})));")
    if op == "reopen":
        print(f"CHECK(!replay_close({db})); CHECK(({db}=replay_open(dir,file_{db})));")
    elif op == "begin" and args.legacy:
        # Force the same store-level begin that is used when API 18 symbols are absent.
        print(f"CHECK(!replay_begin_legacy({db}));")
    elif op in ("begin", "commit", "rollback"):
        print(f"CHECK(!replay_{op}({db}));")
    elif op == "exec":
        print(f"CHECK(!replay_exec({db},{sql}));")
    elif op == "query":
        rows = item["expected"]
        print(f"cursor=replay_query({db},{sql}); CHECK(cursor && replay_count(cursor)=={len(rows)});")
        if rows:
            count = len(rows[0])
            expected = ",".join(literal(cell) for row in rows for cell in row)
            ordered = int("ORDER BY" in item["sql"].upper())
            print(f"{{ const char *expected[]={{{expected}}}; int n={len(rows)}, cols={count}, ordered={ordered};")
            print(f"int matched[{len(rows)}]={{0}};")
            print(r"""
            for(int i=0;i<n;i++) {
                CHECK(!replay_next(cursor));
                int possible[n];
                for(int k=0;k<n;k++) possible[k]=!matched[k] && (!ordered || i==k);
                for(int col=0;col<cols;col++) {
                    OH_ColumnType type;
                    CHECK(!cursor->getColumnType(cursor,col,&type));
                    char number[32];
                    unsigned char *text=NULL;
                    if(type==TYPE_INT64) {
                        int64_t val;
                        CHECK(!replay_long(cursor,col,&val));
                        snprintf(number,sizeof(number),"%" PRId64,val);
                    } else {
                        text=replay_text(cursor,col);
                        CHECK(text);
                    }
                    for(int k=0;k<n;k++) {
                        possible[k] &= !strcmp(text ? (char *)text : number,expected[k*cols+col]);
                    }
                    free(text);
                }
                int found=0;
                while(found<n && !possible[found]) found++;
                CHECK(found<n);
                matched[found]=1;
            }}
            """)
        print("CHECK(!replay_destroy(cursor));")
    else:
        raise ValueError(op)
print(f"step={len(steps)};")
print('CHECK(check_writers(dir,prefix));')
for name in sorted(names):
    print(f"CHECK(!replay_close(db_{name[:-3]}));")
print(f'printf("RDBPROBE PASS {fixture} steps={len(steps)} dbs={len(names)}\\n"); return 0; }}')
