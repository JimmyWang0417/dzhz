#include <napi/native_api.h>

int run_Fixture(const char *dir);
int run_Legacy(const char *dir);

static napi_value test(napi_env env, napi_callback_info info)
{
    napi_value args[2], result;
    size_t count = 2, length;
    char dir[2048];
    bool legacy;
    if (napi_get_cb_info(env, info, &count, args, NULL, NULL) != napi_ok || count != 2 ||
        napi_get_value_string_utf8(env, args[0], dir, sizeof(dir), &length) != napi_ok ||
        !length || length >= sizeof(dir) - 1 || napi_get_value_bool(env, args[1], &legacy) != napi_ok) {
        napi_throw_error(env, NULL, "Invalid RDB probe arguments");
        return NULL;
    }
    napi_create_int32(env, legacy ? run_Legacy(dir) : run_Fixture(dir), &result);
    return result;
}

static napi_value init(napi_env env, napi_value exports)
{
    napi_property_descriptor method = {"test", NULL, test, NULL, NULL, NULL, napi_default, NULL};
    napi_define_properties(env, exports, 1, &method);
    return exports;
}

static napi_module module = {1, 0, NULL, init, "rdb_probe", NULL, {NULL}};
__attribute__((constructor)) void registerProbe(void) { napi_module_register(&module); }
