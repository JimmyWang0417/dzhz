#include <napi/native_api.h>

#include <cstdint>
#include <cstring>
#include <memory>
#include <string>
#include <vector>

#include "fixture_config.h"

extern "C" {
void* bench_open(const char* origin, const char* ca);
int bench_fetch(void* session, int fresh, int size, char* body, int* status,
                int64_t* connection, int64_t* request);
int bench_close(void* session);
}

namespace {
struct Session {
    void* client = nullptr;
    bool busy = false;

    ~Session()
    {
        if (client) bench_close(client);
    }
};

struct Request {
    napi_async_work work = nullptr;
    napi_deferred deferred = nullptr;
    napi_ref owner = nullptr;
    Session* session = nullptr;
    int fresh = 0;
    int size = 0;
    int length = -1;
    int status = 0;
    int64_t connection = 0;
    int64_t request = 0;
    std::vector<char> body;
};

napi_value fail(napi_env env, const char* message)
{
    napi_throw_error(env, nullptr, message);
    return nullptr;
}

bool readString(napi_env env, napi_value value, std::string& text)
{
    size_t size = 0;
    if (napi_get_value_string_utf8(env, value, nullptr, 0, &size) != napi_ok || size == 0 || size > 4096)
        return false;
    text.resize(size + 1);
    if (napi_get_value_string_utf8(env, value, text.data(), text.size(), &size) != napi_ok)
        return false;
    text.resize(size);
    return text.find('\0') == std::string::npos;
}

Session* getSession(napi_env env, napi_value value)
{
    void* object = nullptr;
    if (napi_unwrap(env, value, &object) != napi_ok)
        return nullptr;
    return static_cast<Session*>(object);
}

napi_value open(napi_env env, napi_callback_info info)
{
    napi_value arg, object;
    size_t argc = 1;
    std::string ca;
    if (napi_get_cb_info(env, info, &argc, &arg, nullptr, nullptr) != napi_ok || argc != 1 ||
        !readString(env, arg, ca))
        return fail(env, "Invalid fixture configuration");
    auto session = std::make_unique<Session>();
    session->client = bench_open(kFixtureOrigin, ca.c_str());
    if (!session->client || napi_create_object(env, &object) != napi_ok ||
        napi_wrap(env, object, session.get(), [](napi_env, void* data, void*) {
            delete static_cast<Session*>(data);
        }, nullptr, nullptr) != napi_ok)
        return fail(env, "Could not open fixture Curl client");
    session.release();
    return object;
}

void execute(napi_env, void* data)
{
    auto& request = *static_cast<Request*>(data);
    request.length = bench_fetch(request.session->client, request.fresh, request.size,
                                 request.body.data(), &request.status, &request.connection, &request.request);
}

bool setId(napi_env env, napi_value reply, const char* name, int64_t id)
{
    if (id <= 0) return true;
    const auto text = std::to_string(id);
    napi_value value;
    return napi_create_string_utf8(env, text.c_str(), text.size(), &value) == napi_ok &&
           napi_set_named_property(env, reply, name, value) == napi_ok;
}

bool makeReply(napi_env env, const Request& request, napi_value& reply)
{
    napi_value status, bytes, length;
    if (napi_create_object(env, &reply) != napi_ok ||
        napi_create_int32(env, request.status, &status) != napi_ok ||
        napi_set_named_property(env, reply, "status", status) != napi_ok ||
        napi_create_int32(env, request.length, &length) != napi_ok ||
        napi_set_named_property(env, reply, "bytes", length) != napi_ok ||
        !setId(env, reply, "connection", request.connection) ||
        !setId(env, reply, "request", request.request))
        return false;
    if (request.length > request.size) return true;
    void* data = nullptr;
    if (napi_create_arraybuffer(env, request.length, &data, &bytes) != napi_ok)
        return false;
    if (request.length > 0)
        std::memcpy(data, request.body.data(), request.length);
    return napi_set_named_property(env, reply, "body", bytes) == napi_ok;
}

void complete(napi_env env, napi_status status, void* data)
{
    std::unique_ptr<Request> request(static_cast<Request*>(data));
    request->session->busy = false;
    napi_value value;
    if (status == napi_ok && request->length >= 0 && makeReply(env, *request, value)) {
        napi_resolve_deferred(env, request->deferred, value);
    } else {
        napi_value message;
        if (napi_create_string_utf8(env, "Fixture Curl request failed", NAPI_AUTO_LENGTH, &message) == napi_ok &&
            napi_create_error(env, nullptr, message, &value) == napi_ok)
            napi_reject_deferred(env, request->deferred, value);
    }
    napi_delete_async_work(env, request->work);
    napi_delete_reference(env, request->owner);
}

napi_value fetch(napi_env env, napi_callback_info info)
{
    napi_value args[3]{}, name, promise;
    size_t argc = 3;
    bool fresh = false;
    int size = 0;
    if (napi_get_cb_info(env, info, &argc, args, nullptr, nullptr) != napi_ok || argc != 3 ||
        napi_get_value_bool(env, args[1], &fresh) != napi_ok ||
        napi_get_value_int32(env, args[2], &size) != napi_ok || (size != 4096 && size != 1048576))
        return fail(env, "Invalid fixture load");
    auto* session = getSession(env, args[0]);
    if (!session || !session->client || session->busy)
        return fail(env, "Fixture Curl client is busy or closed");
    auto request = std::make_unique<Request>();
    request->session = session;
    request->fresh = fresh;
    request->size = size;
    request->body.resize(size);
    if (napi_create_string_utf8(env, "FixtureCurl", NAPI_AUTO_LENGTH, &name) != napi_ok ||
        napi_create_promise(env, &request->deferred, &promise) != napi_ok ||
        napi_create_reference(env, args[0], 1, &request->owner) != napi_ok)
        return fail(env, "Could not prepare fixture request");
    if (napi_create_async_work(env, nullptr, name, execute, complete, request.get(), &request->work) != napi_ok ||
        napi_queue_async_work(env, request->work) != napi_ok) {
        if (request->work) napi_delete_async_work(env, request->work);
        napi_delete_reference(env, request->owner);
        return fail(env, "Could not queue fixture request");
    }
    session->busy = true;
    request.release();
    return promise;
}

napi_value close(napi_env env, napi_callback_info info)
{
    napi_value arg, result;
    size_t argc = 1;
    if (napi_get_cb_info(env, info, &argc, &arg, nullptr, nullptr) != napi_ok || argc != 1)
        return fail(env, "Missing fixture client");
    auto* session = getSession(env, arg);
    if (!session || session->busy)
        return fail(env, "Cannot close fixture Curl client");
    if (session->client) {
        const auto result = bench_close(session->client);
        session->client = nullptr;
        if (result != 0) return fail(env, "Could not close fixture Curl client");
    }
    napi_get_undefined(env, &result);
    return result;
}

napi_value init(napi_env env, napi_value exports)
{
    const napi_property_descriptor methods[] = {
        {"create", nullptr, open, nullptr, nullptr, nullptr, napi_default, nullptr},
        {"fetch", nullptr, fetch, nullptr, nullptr, nullptr, napi_default, nullptr},
        {"close", nullptr, close, nullptr, nullptr, nullptr, napi_default, nullptr},
    };
    napi_define_properties(env, exports, sizeof(methods) / sizeof(methods[0]), methods);
    return exports;
}
}

static napi_module module = {1, 0, nullptr, init, "http_fixture", nullptr, {nullptr}};

extern "C" __attribute__((constructor)) void registerHttpFixture()
{
    napi_module_register(&module);
}
