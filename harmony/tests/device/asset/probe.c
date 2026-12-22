#include <asset/asset_api.h>
#include <napi/native_api.h>
#include <stdio.h>
#include <string.h>
#include <unistd.h>

// Synthetic names shaped like AssetPartition, SecureAgentConfig and AssetChunks.
// All assets belong to the standalone org.dzhz.test.assetprobe sandbox.
#define NS "dzhz:account:14:agent_settings:"
#define A "profile_aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa"
#define B "profile_bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb"
#define SLOT(key, n) NS "chunks:" key ":" #n
#define CHUNK(key, n, index) SLOT(key, n) ":" #index

static Asset_Attr blob(Asset_Tag tag, const char *value)
{
    return (Asset_Attr){.tag = tag, .value.blob = { .size = strlen(value), .data = (uint8_t *)value }};
}

static int put(const char *alias, const char *owner, const char *group, unsigned char fill, unsigned size)
{
    uint8_t bytes[1023];
    for (unsigned i = 0; i < size; i++) bytes[i] = (uint8_t)(fill + i);
    Asset_Attr row[] = {
        blob(ASSET_TAG_ALIAS, alias),
        {.tag = ASSET_TAG_SECRET, .value.blob = {.size = size, .data = bytes}},
        blob(ASSET_TAG_DATA_LABEL_CRITICAL_1, NS),
        {.tag = ASSET_TAG_ACCESSIBILITY, .value.u32 = ASSET_ACCESSIBILITY_DEVICE_UNLOCKED},
        {.tag = ASSET_TAG_SYNC_TYPE, .value.u32 = ASSET_SYNC_TYPE_NEVER},
        {.tag = ASSET_TAG_CONFLICT_RESOLUTION, .value.u32 = ASSET_CONFLICT_OVERWRITE},
        blob(ASSET_TAG_DATA_LABEL_CRITICAL_3, owner),
        {0}
    };
    if (group) {
        row[7] = row[6];
        row[6] = blob(ASSET_TAG_DATA_LABEL_CRITICAL_2, group);
    }
    return OH_Asset_Add(row, group ? 8 : 7);
}

static int check(const char *alias, unsigned char fill, unsigned size)
{
    Asset_Attr query[] = {
        blob(ASSET_TAG_ALIAS, alias),
        {.tag = ASSET_TAG_RETURN_TYPE, .value.u32 = ASSET_RETURN_ALL}
    };
    Asset_ResultSet result = {0};
    int code = OH_Asset_Query(query, 2, &result);
    if (code != ASSET_SUCCESS) return !size && code == ASSET_NOT_FOUND ? 0 : code;
    Asset_Attr *secret = result.count == 1 ? OH_Asset_ParseAttr(result.results, ASSET_TAG_SECRET) : NULL;
    if (!size || !secret || secret->value.blob.size != size || !secret->value.blob.data) code = -1;
    else for (unsigned i = 0; i < size; i++) if (secret->value.blob.data[i] != (uint8_t)(fill + i)) code = -2;
    OH_Asset_FreeResultSet(&result);
    return code;
}

static int erase(Asset_Tag tag, const char *value)
{
    Asset_Attr attr = blob(tag, value);
    int code = OH_Asset_Remove(&attr, 1);
    return code == ASSET_NOT_FOUND ? 0 : code;
}

#define TRY(op) do { *line = __LINE__; int result = (op); if (result) return result; } while (0)
static int writeFixtures(int *line)
{
    TRY(erase(ASSET_TAG_DATA_LABEL_CRITICAL_1, NS));
    TRY(put(NS A, NS A, NULL, 'a', 1023));
    TRY(check(NS A, 'a', 1023));
    TRY(put(CHUNK(A, 0, 0), NS A, SLOT(A, 0), 'c', 1023));
    TRY(put(CHUNK(A, 0, 1), NS A, SLOT(A, 0), 'd', 15));
    TRY(put(NS A, NS A, NULL, 'r', 10));
    TRY(put(CHUNK(B, 0, 0), NS B, SLOT(B, 0), 'b', 1023));
    TRY(put(NS B, NS B, NULL, 's', 10));
    TRY(put(CHUNK(A, 1, 10), NS A, SLOT(A, 1), 'x', 1023));
    TRY(erase(ASSET_TAG_DATA_LABEL_CRITICAL_2, SLOT(A, 1)));
    TRY(check(CHUNK(A, 1, 10), 0, 0));
    TRY(put(CHUNK(A, 1, 10), NS A, SLOT(A, 1), 'y', 1023));
    return 0;
}

// This phase must not stage anything or clear stale entries before checking both owners.
static int verifyAndErase(int *line)
{
    TRY(check(NS A, 'r', 10));
    TRY(check(CHUNK(A, 0, 0), 'c', 1023));
    TRY(check(CHUNK(A, 0, 1), 'd', 15));
    TRY(check(CHUNK(A, 1, 10), 'y', 1023));
    TRY(check(NS B, 's', 10));
    TRY(check(CHUNK(B, 0, 0), 'b', 1023));
    TRY(erase(ASSET_TAG_DATA_LABEL_CRITICAL_3, NS A));
    TRY(check(NS A, 0, 0));
    TRY(check(CHUNK(A, 0, 0), 0, 0));
    TRY(check(CHUNK(A, 0, 1), 0, 0));
    TRY(check(CHUNK(A, 1, 10), 0, 0));
    TRY(erase(ASSET_TAG_DATA_LABEL_CRITICAL_3, NS A));
    TRY(check(NS B, 's', 10));
    TRY(check(CHUNK(B, 0, 0), 'b', 1023));
    TRY(erase(ASSET_TAG_DATA_LABEL_CRITICAL_3, NS B));
    TRY(check(NS B, 0, 0));
    TRY(check(CHUNK(B, 0, 0), 0, 0));
    return 0;
}

static napi_value test(napi_env env, napi_callback_info info)
{
    napi_value arg;
    size_t count = 1;
    bool write;
    if (napi_get_cb_info(env, info, &count, &arg, NULL, NULL) != napi_ok || count != 1 ||
        napi_get_value_bool(env, arg, &write) != napi_ok) {
        napi_throw_error(env, NULL, "Missing Asset probe phase");
        return NULL;
    }
    int line = 0;
    int code = write ? writeFixtures(&line) : verifyAndErase(&line);
    int cleanup = write && !code ? 0 : erase(ASSET_TAG_DATA_LABEL_CRITICAL_1, NS);
    char out[200];
    snprintf(out, sizeof(out), "ASSETPROBE %s phase=%s pid=%d root=%zu chunk=%zu stage=%zu line=%d code=%d cleanup=%d",
        code || cleanup ? "FAIL" : "PASS", write ? "write" : "verify", (int)getpid(),
        strlen(NS A), strlen(CHUNK(A, 0, 0)),
        strlen(CHUNK(A, 1, 10)), code ? line : 0, code, cleanup);
    napi_value result;
    napi_create_string_utf8(env, out, NAPI_AUTO_LENGTH, &result);
    return result;
}

static napi_value init(napi_env env, napi_value exports)
{
    napi_property_descriptor method = {"test", NULL, test, NULL, NULL, NULL, napi_default, NULL};
    napi_define_properties(env, exports, 1, &method);
    return exports;
}

static napi_module module = {1, 0, NULL, init, "asset_probe", NULL, {NULL}};
__attribute__((constructor)) void registerProbe(void) { napi_module_register(&module); }
