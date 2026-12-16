#include <napi/native_api.h>
#include <string>
#include "libkn_api.h"

namespace {
std::string utf8(napi_env env, napi_value value) {
    size_t len = 0;
    napi_get_value_string_utf8(env, value, nullptr, 0, &len);
    std::string result(len, '\0');
    napi_get_value_string_utf8(env, value, result.data(), len + 1, &len);
    return result;
}
napi_value create(napi_env env, napi_callback_info info) {
    napi_value arg;
    size_t count = 1;
    napi_get_cb_info(env, info, &count, &arg, nullptr, nullptr);
    auto path = utf8(env, arg);
    return reinterpret_cast<napi_value>(MainArkUIViewController(env, path.data()));
}
napi_value back(napi_env env, napi_callback_info) {
    napi_value handled;
    napi_get_boolean(env, DzhzBack() != 0, &handled);
    return handled;
}
napi_value readNext(napi_env env, napi_callback_info) {
    auto length = DzhzRead(nullptr, 0);
    std::string result(length, '\0');
    if (length) DzhzRead(result.data(), length);
    napi_value value;
    napi_create_string_utf8(env, result.data(), result.size(), &value);
    return value;
}
napi_value receive(napi_env env, napi_callback_info info) {
    napi_value args[3];
    size_t count = 3;
    napi_get_cb_info(env, info, &count, args, nullptr, nullptr);
    int32_t id, ok;
    if (count != 3 || napi_get_value_int32(env, args[0], &id) != napi_ok ||
        napi_get_value_int32(env, args[1], &ok) != napi_ok) return nullptr;
    auto value = utf8(env, args[2]);
    DzhzReceive(id, ok, value.data());
    return nullptr;
}
napi_value init(napi_env env, napi_value exports) {
    androidx_compose_ui_arkui_init(env, exports);
    napi_property_descriptor methods[] = {
        {"create", nullptr, create, nullptr, nullptr, nullptr, napi_default, nullptr},
        {"back", nullptr, back, nullptr, nullptr, nullptr, napi_default, nullptr},
        {"read", nullptr, readNext, nullptr, nullptr, nullptr, napi_default, nullptr},
        {"receive", nullptr, receive, nullptr, nullptr, nullptr, napi_default, nullptr},
    };
    napi_define_properties(env, exports, sizeof(methods) / sizeof(methods[0]), methods);
    return exports;
}
napi_module entry = {1, 0, nullptr, init, "entry", nullptr, {nullptr}};
}
extern "C" __attribute__((constructor)) void registerModule() { napi_module_register(&entry); }
