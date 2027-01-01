// Parse Kotlin enum names before the SDK headers define EOF and HUGE as macros.
#include "libkn_api.h"
#include <napi/native_api.h>
#include <rawfile/raw_file.h>
#include <rawfile/raw_file_manager.h>
#include <cstdint>
#include <mutex>
#include <algorithm>
#include <memory>
#include <vector>
#include <new>
#include <string>
#include "host_command.h"

namespace {
// Picked photos can contain 16 MiB of binary data before base64 and JSON.
constexpr size_t maxPayloadBytes = 32 * 1024 * 1024;
constexpr size_t maxPathBytes = 4096;

template<napi_callback Callback>
napi_value guarded(napi_env env, napi_callback_info info) noexcept {
    try {
        return Callback(env, info);
    } catch (...) {
        napi_throw_error(env, nullptr, "Native host operation failed");
        return nullptr;
    }
}

struct Subscription {
    napi_env env;
    uint64_t token;
    napi_threadsafe_function function = nullptr;
    bool queued = false;
};

// Serialize queueing, release and finalization of TSFN handles. Release may enter
// the native finalizer, and the ArkTS callback always runs outside this lock.
std::recursive_mutex wakeupMutex;
Subscription* active = nullptr;
uint64_t lastToken = 0;
constexpr uint64_t maxToken = 9007199254740991ULL; // Number.MAX_SAFE_INTEGER

napi_threadsafe_function detachWakeupLocked() {
    auto function = active->function;
    active = nullptr;
    DzhzSetWakeup(nullptr);
    return function;
}

void queueWakeupLocked() {
    if (!active || active->queued) return;

    // Only one wakeup may be queued. Allow the next one as soon as delivery starts.
    auto status = napi_call_threadsafe_function(active->function, nullptr, napi_tsfn_nonblocking);
    if (status == napi_ok) {
        active->queued = true;
    } else if (status == napi_closing) {
        // A closing TSFN is already being torn down by the runtime.
        detachWakeupLocked();
    }
}

void wakeHost() noexcept try {
    std::lock_guard lock(wakeupMutex);
    queueWakeupLocked();
} catch (...) {}

void deliverWakeup(napi_env env, napi_value callback, void* context, void*) noexcept try {
    if (!env || !callback) return;
    {
        std::lock_guard lock(wakeupMutex);
        if (active != context) return;
        active->queued = false;
    }
    // The callback may drain the queue, unsubscribe or replace the subscription.
    napi_value receiver;
    if (napi_get_undefined(env, &receiver) == napi_ok) {
        napi_call_function(env, receiver, callback, 0, nullptr, nullptr);
    }
} catch (...) {}

void finalizeWakeup(napi_env, void* data, void*) noexcept try {
    auto subscription = static_cast<Subscription*>(data);
    {
        std::lock_guard lock(wakeupMutex);
        if (active == subscription) detachWakeupLocked();
    }
    delete subscription;
} catch (...) {}

void stopWakeup(napi_env env, double token) {
    std::lock_guard lock(wakeupMutex);
    if (!active || active->env != env ||
        (token != 0 && token != static_cast<double>(active->token))) return;
    auto function = detachWakeupLocked();
    napi_release_threadsafe_function(function, napi_tsfn_abort);
}

void cleanupWakeup(void* data) noexcept try {
    stopWakeup(static_cast<napi_env>(data), 0);
} catch (...) {}

napi_value subscribe(napi_env env, napi_callback_info info) {
    napi_value callback;
    size_t count = 1;
    napi_valuetype type;
    if (napi_get_cb_info(env, info, &count, &callback, nullptr, nullptr) != napi_ok ||
        count == 0 || napi_typeof(env, callback, &type) != napi_ok || type != napi_function) {
        napi_throw_type_error(env, nullptr, "Expected a host wakeup callback");
        return nullptr;
    }

    uint64_t token = 0;
    {
        std::lock_guard lock(wakeupMutex);
        if (lastToken < maxToken) token = ++lastToken;
    }
    napi_value result, name;
    if (token == 0 ||
        napi_create_double(env, static_cast<double>(token), &result) != napi_ok ||
        napi_create_string_utf8(env, "DzhzHostWakeup", NAPI_AUTO_LENGTH, &name) != napi_ok) {
        napi_throw_error(env, nullptr, "Unable to allocate a host wakeup token");
        return nullptr;
    }

    auto subscription = new (std::nothrow) Subscription{env, token};
    if (!subscription ||
        napi_create_threadsafe_function(env, callback, nullptr, name, 0, 1,
            subscription, finalizeWakeup, subscription, deliverWakeup, &subscription->function) != napi_ok) {
        delete subscription;
        napi_throw_error(env, nullptr, "Unable to create a host wakeup callback");
        return nullptr;
    }
    if (napi_unref_threadsafe_function(env, subscription->function) != napi_ok) {
        napi_release_threadsafe_function(subscription->function, napi_tsfn_abort);
        napi_throw_error(env, nullptr, "Unable to unref the host wakeup callback");
        return nullptr;
    }

    {
        std::lock_guard lock(wakeupMutex);
        auto previous = active ? active->function : nullptr;
        active = subscription;
        if (previous) napi_release_threadsafe_function(previous, napi_tsfn_abort);
        if (DzhzSetWakeup(reinterpret_cast<void*>(wakeHost)) != 0) queueWakeupLocked();
    }
    return result;
}

napi_value unsubscribe(napi_env env, napi_callback_info info) {
    napi_value arg;
    size_t count = 1;
    double token;
    if (napi_get_cb_info(env, info, &count, &arg, nullptr, nullptr) == napi_ok &&
        count != 0 && napi_get_value_double(env, arg, &token) == napi_ok && token > 0) {
        stopWakeup(env, token);
    }
    return nullptr;
}

bool utf8(napi_env env, napi_value value, size_t limit, std::string& result) {
    size_t length = 0, copied = 0;
    if (napi_get_value_string_utf8(env, value, nullptr, 0, &length) != napi_ok || length > limit) return false;
    result.resize(length + 1);
    if (napi_get_value_string_utf8(env, value, result.data(), result.size(), &copied) != napi_ok ||
        copied != length) return false;
    result.resize(length);
    return result.find('\0') == std::string::npos;
}

bool directory(napi_env env, napi_value value, std::string& result) {
    return utf8(env, value, maxPathBytes, result) && !result.empty() && result.front() == '/';
}

napi_value stringResult(napi_env env, const int8_t* data, size_t capacity, int32_t length) {
    napi_value result;
    const size_t size = dzhz::fitsBuffer(length, capacity) ? static_cast<size_t>(length) : 0;
    return napi_create_string_utf8(env, reinterpret_cast<const char*>(data), size, &result) == napi_ok ? result : nullptr;
}

napi_value create(napi_env env, napi_callback_info info) {
    napi_value args[2];
    size_t count = 2;
    std::string path, database;
    if (napi_get_cb_info(env, info, &count, args, nullptr, nullptr) != napi_ok || count != 2 ||
        !directory(env, args[0], path) || !directory(env, args[1], database)) {
        napi_throw_type_error(env, nullptr, "Invalid host directories");
        return nullptr;
    }
    auto controller = reinterpret_cast<napi_value>(MainArkUIViewController(env, path.data(), database.data()));
    if (!controller) napi_throw_error(env, nullptr, "Unable to create host controller");
    return controller;
}
napi_value back(napi_env env, napi_callback_info) {
    napi_value handled;
    return napi_get_boolean(env, DzhzBack() != 0, &handled) == napi_ok ? handled : nullptr;
}
napi_value webLocation(napi_env env, napi_callback_info info) {
    napi_value args[4], result;
    size_t count = 4;
    std::string url, sample;
    int32_t id = 0;
    bool visible = false, keep = false;
    if (napi_get_cb_info(env, info, &count, args, nullptr, nullptr) == napi_ok && count == 4 &&
        napi_get_value_int32(env, args[0], &id) == napi_ok && id > 0 &&
        utf8(env, args[1], 8192, url) && utf8(env, args[2], 128, sample) &&
        napi_get_value_bool(env, args[3], &visible) == napi_ok) {
        keep = DzhzWebLocation(id, url.data(), sample.data(), visible ? 1 : 0) == 1;
    }
    return napi_get_boolean(env, keep, &result) == napi_ok ? result : nullptr;
}

napi_value webAllowsViewport(napi_env env, napi_callback_info info) {
    napi_value arg, result;
    size_t count = 1;
    std::string url;
    bool allowed = false;
    if (napi_get_cb_info(env, info, &count, &arg, nullptr, nullptr) == napi_ok &&
        count == 1 && utf8(env, arg, 8192, url) && !url.empty()) {
        allowed = DzhzWebAllowsViewport(url.data()) == 1;
    }
    return napi_get_boolean(env, allowed, &result) == napi_ok ? result : nullptr;
}

napi_value webBackSteps(napi_env env, napi_callback_info info) {
    napi_value arg;
    size_t count = 1;
    std::string json;
    int steps = 0;
    if (napi_get_cb_info(env, info, &count, &arg, nullptr, nullptr) == napi_ok &&
        count == 1 && utf8(env, arg, 512 * 1024, json)) {
        steps = DzhzWebBackSteps(json.data());
    }
    napi_value result;
    return napi_create_int32(env, steps, &result) == napi_ok ? result : nullptr;
}
napi_value launcherForm(napi_env env, napi_callback_info info) {
    napi_value args[3];
    size_t count = 3;
    std::vector<int8_t> buffer(32 * 1024);
    int32_t length = 0;
    std::string path, kind, database;
    if (napi_get_cb_info(env, info, &count, args, nullptr, nullptr) == napi_ok && count >= 2 &&
        directory(env, args[0], path) && utf8(env, args[1], maxPayloadBytes, kind) &&
        (count == 2 || (utf8(env, args[2], maxPathBytes, database) &&
                        (database.empty() || database.front() == '/')))) {
        length = DzhzLauncherForm(path.data(), database.data(), kind.data(), buffer.data(), static_cast<int32_t>(buffer.size()));
    }
    return stringResult(env, buffer.data(), buffer.size(), length);
}
napi_value webCanClose(napi_env env, napi_callback_info info) {
    napi_value arg, result;
    size_t count = 1;
    int32_t id;
    const bool allowed = napi_get_cb_info(env, info, &count, &arg, nullptr, nullptr) == napi_ok &&
        count == 1 && napi_get_value_int32(env, arg, &id) == napi_ok && id > 0 && DzhzWebCanClose(id) == 1;
    return napi_get_boolean(env, allowed, &result) == napi_ok ? result : nullptr;
}
napi_value webDownload(napi_env env, napi_callback_info info) {
    napi_value args[5];
    size_t count = 5;
    int32_t id, length = 0;
    int8_t buffer[1024] = {};
    std::string url, name, token, mime;
    if (napi_get_cb_info(env, info, &count, args, nullptr, nullptr) == napi_ok && count == 5 &&
        napi_get_value_int32(env, args[0], &id) == napi_ok && id > 0 &&
        utf8(env, args[1], 8192, url) && utf8(env, args[2], 1024, name) &&
        utf8(env, args[3], 36, token) && utf8(env, args[4], 255, mime)) {
        length = DzhzWebDownload(id, url.data(), name.data(), token.data(), mime.data(), buffer, sizeof(buffer));
    }
    return stringResult(env, buffer, sizeof(buffer), length);
}

struct SessionBuffer {
    std::vector<int8_t> bytes = std::vector<int8_t>(32 * 1024);
    ~SessionBuffer() {
        volatile int8_t* out = bytes.data();
        for (size_t i = 0; i < bytes.size(); ++i) out[i] = 0;
    }
};

napi_value readSession(napi_env env, napi_callback_info info) {
    napi_value args[2];
    size_t count = 2;
    int32_t id, length = 0;
    SessionBuffer session;
    auto& buffer = session.bytes;
    std::string url;
    if (napi_get_cb_info(env, info, &count, args, nullptr, nullptr) == napi_ok && count == 2 &&
        napi_get_value_int32(env, args[0], &id) == napi_ok && id > 0 && utf8(env, args[1], 8192, url)) {
        length = DzhzReadSession(id, url.data(), buffer.data(), static_cast<int32_t>(buffer.size()));
    }
    return stringResult(env, buffer.data(), buffer.size(), length);
}
napi_value readNext(napi_env env, napi_callback_info) {
    std::string result;
    if (!dzhz::readCommand(DzhzRead, result)) {
        napi_throw_error(env, nullptr, "Unable to read host command");
        return nullptr;
    }
    napi_value value;
    return napi_create_string_utf8(env, result.data(), result.size(), &value) == napi_ok ? value : nullptr;
}
napi_value launch(napi_env env, napi_callback_info info) {
    napi_value args[3];
    size_t count = 3;
    int64_t generation;
    bool shared;
    if (napi_get_cb_info(env, info, &count, args, nullptr, nullptr) != napi_ok || count != 3 ||
        napi_get_value_int64(env, args[0], &generation) != napi_ok ||
        napi_get_value_bool(env, args[1], &shared) != napi_ok) return nullptr;
    std::string value;
    if (!utf8(env, args[2], maxPayloadBytes, value)) return nullptr;
    DzhzLaunch(generation, shared ? 1 : 0, value.data());
    return nullptr;
}

napi_value launchGeneration(napi_env env, napi_callback_info) {
    napi_value result;
    return napi_create_int64(env, DzhzLaunchGeneration(), &result) == napi_ok ? result : nullptr;
}

napi_value receive(napi_env env, napi_callback_info info) {
    napi_value args[3];
    size_t count = 3;
    int32_t id, ok;
    if (napi_get_cb_info(env, info, &count, args, nullptr, nullptr) != napi_ok || count != 3 ||
        napi_get_value_int32(env, args[0], &id) != napi_ok ||
        napi_get_value_int32(env, args[1], &ok) != napi_ok) return nullptr;
    std::string value;
    if (!utf8(env, args[2], maxPayloadBytes, value)) {
        // Complete a pending request as failed. Unsolicited events have no waiting caller.
        if (id > 0 && ok < 10) DzhzReceive(id, 0, nullptr);
        return nullptr;
    }
    DzhzReceive(id, ok, value.data());
    return nullptr;
}
napi_value cameraFrame(napi_env env, napi_callback_info info) {
    napi_value args[4];
    size_t count = 4;
    int32_t token, width, height;
    void* pixels = nullptr;
    size_t length = 0;
    if (napi_get_cb_info(env, info, &count, args, nullptr, nullptr) != napi_ok || count != 4 ||
        napi_get_value_int32(env, args[0], &token) != napi_ok || token <= 0 ||
        napi_get_value_int32(env, args[1], &width) != napi_ok || width <= 0 ||
        napi_get_value_int32(env, args[2], &height) != napi_ok || height <= 0 ||
        static_cast<int64_t>(width) * height > 1920 * 1080 ||
        napi_get_arraybuffer_info(env, args[3], &pixels, &length) != napi_ok ||
        !pixels || length != static_cast<size_t>(width) * height * 4) return nullptr;
    // Synchronous copy only. Kotlin must never retain the address of the ArkTS buffer.
    DzhzCameraFrame(token, width, height, static_cast<int8_t*>(pixels));
    return nullptr;
}
// WorkScheduler runs in an extension process with no Compose window. Run Kotlin on
// an async worker and return only a bounded result to the originating ArkTS environment.
struct DeferredRun {
    int32_t token;
    int32_t index = -1;
    int32_t outcome = 0;
    napi_async_work work = nullptr;
    napi_deferred promise = nullptr;
    bool failed = false;
    std::string result;
};

void executeDeferred(napi_env, void* data) noexcept try {
    auto& run = *static_cast<DeferredRun*>(data);
    if (run.index >= 0) {
        if (DzhzDeferredResult(run.token, run.index, run.outcome)) run.result = "ok";
        return;
    }
    std::vector<int8_t> bytes(64 * 1024);
    auto length = DzhzRunDeferred(run.token, bytes.data(), static_cast<int32_t>(bytes.size()));
    if (length > 0 && static_cast<size_t>(length) <= bytes.size()) {
        run.result.assign(reinterpret_cast<const char*>(bytes.data()), length);
    }
} catch (...) {
    static_cast<DeferredRun*>(data)->failed = true;
}

void rejectDeferred(napi_env env, napi_deferred promise) {
    napi_value reason = nullptr;
    bool pending = false;
    if (napi_is_exception_pending(env, &pending) == napi_ok && pending) {
        napi_get_and_clear_last_exception(env, &reason);
    }
    if (!reason && napi_get_undefined(env, &reason) != napi_ok) return;
    napi_reject_deferred(env, promise, reason);
}

void completeDeferred(napi_env env, napi_status status, void* data) noexcept {
    std::unique_ptr<DeferredRun> run(static_cast<DeferredRun*>(data));
    if (!env || status != napi_ok || run->failed) DzhzCancelDeferred(run->token);
    if (!env) return;
    napi_value response;
    if (status == napi_ok && !run->failed &&
        napi_create_string_utf8(env, run->result.data(), run->result.size(), &response) == napi_ok) {
        napi_resolve_deferred(env, run->promise, response);
    } else {
        rejectDeferred(env, run->promise);
    }
    napi_delete_async_work(env, run->work);
}

// Create the promise last, so a setup failure cannot strand a deferred handle.
napi_value queueDeferred(napi_env env, std::unique_ptr<DeferredRun> run) {
    napi_value name, promise;
    const bool prepared = run->index < 0;
    if (napi_create_string_utf8(env, prepared ? "DeferredWork" : "DeferredResult", NAPI_AUTO_LENGTH, &name) != napi_ok ||
        napi_create_async_work(env, nullptr, name, executeDeferred, completeDeferred, run.get(), &run->work) != napi_ok ||
        napi_create_promise(env, &run->promise, &promise) != napi_ok) {
        if (prepared) DzhzCancelDeferred(run->token);
        if (run->work) napi_delete_async_work(env, run->work);
        napi_throw_error(env, nullptr, "Unable to prepare task");
        return nullptr;
    }
    if (napi_queue_async_work(env, run->work) != napi_ok) {
        if (prepared) DzhzCancelDeferred(run->token);
        rejectDeferred(env, run->promise);
        napi_delete_async_work(env, run->work);
        return promise;
    }
    run.release();
    return promise;
}

napi_value runDeferred(napi_env env, napi_callback_info info) {
    napi_value args[4];
    int32_t token = 0, id = 0;
    std::string path, database;
    size_t count = 4;
    if (napi_get_cb_info(env, info, &count, args, nullptr, nullptr) != napi_ok || count != 4 ||
        napi_get_value_int32(env, args[0], &token) != napi_ok || token <= 0 ||
        napi_get_value_int32(env, args[1], &id) != napi_ok || id <= 0 ||
        !directory(env, args[2], path) || !directory(env, args[3], database)) {
        napi_throw_type_error(env, nullptr, "Invalid task arguments");
        return nullptr;
    }
    auto run = std::make_unique<DeferredRun>();
    run->token = token;
    if (DzhzPrepareDeferred(token, id, path.data(), database.data()) == 0) {
        napi_throw_error(env, nullptr, "Unable to prepare task");
        return nullptr;
    }
    return queueDeferred(env, std::move(run));
}

// Check ownership and commit delivery receipts off the extension UI thread.
napi_value deferredResult(napi_env env, napi_callback_info info) {
    napi_value args[3];
    size_t count = 3;
    auto run = std::make_unique<DeferredRun>();
    if (napi_get_cb_info(env, info, &count, args, nullptr, nullptr) != napi_ok || count != 3 ||
        napi_get_value_int32(env, args[0], &run->token) != napi_ok || run->token <= 0 ||
        napi_get_value_int32(env, args[1], &run->index) != napi_ok || run->index < 0 ||
        napi_get_value_int32(env, args[2], &run->outcome) != napi_ok ||
        run->outcome < -1 || run->outcome > 1) {
        napi_throw_type_error(env, nullptr, "Invalid task result");
        return nullptr;
    }
    return queueDeferred(env, std::move(run));
}

napi_value cancelDeferred(napi_env env, napi_callback_info info) {
    napi_value arg;
    size_t count = 1;
    int32_t token = 0;
    if (napi_get_cb_info(env, info, &count, &arg, nullptr, nullptr) == napi_ok && count == 1 &&
        napi_get_value_int32(env, arg, &token) == napi_ok && token > 0) DzhzCancelDeferred(token);
    return nullptr;
}
constexpr int32_t maxRawFileBytes = 4 * 1024 * 1024;
constexpr size_t maxRawFilePathBytes = 256;
std::mutex rawFileMutex;
NativeResourceManager* rawFileManager = nullptr;
napi_env rawFileEnv = nullptr;

bool isSafeRawFilePath(const char* path) {
    if (!path || path[0] == '\0' || path[0] == '/') return false;
    size_t len = 0;
    while (len <= maxRawFilePathBytes && path[len] != '\0') {
        const unsigned char ch = static_cast<unsigned char>(path[len]);
        if (ch < 0x20 || ch == '\\') return false;
        if (ch == '.' && path[len + 1] == '.') return false;
        ++len;
    }
    return len > 0 && len <= maxRawFilePathBytes;
}

int32_t readRawFileLocked(const char* path, int8_t* out, int32_t capacity) {
    if (!rawFileManager) return -1;
    RawFile* file = OH_ResourceManager_OpenRawFile(rawFileManager, path);
    if (!file) return -1;
    int32_t result = -1;
    const long size = OH_ResourceManager_GetRawFileSize(file);
    if (size >= 0 && size <= maxRawFileBytes) {
        if (!out) {
            result = static_cast<int32_t>(size);
        } else if (capacity >= size) {
            if (size == 0) {
                result = 0;
            } else {
                const int read = OH_ResourceManager_ReadRawFile(file, out, static_cast<size_t>(size));
                if (read == static_cast<int>(size)) result = static_cast<int32_t>(size);
            }
        }
    }
    OH_ResourceManager_CloseRawFile(file);
    return result;
}

int32_t readRawFile(const char* path, int8_t* out, int32_t capacity) noexcept try {
    if (!isSafeRawFilePath(path)) return -1;
    std::lock_guard lock(rawFileMutex);
    return readRawFileLocked(path, out, capacity);
} catch (...) {
    return -1;
}

void releaseRawFile(napi_env env) {
    std::lock_guard lock(rawFileMutex);
    if (rawFileEnv != env || !rawFileManager) return;
    DzhzSetRawFileReader(nullptr);
    OH_ResourceManager_ReleaseNativeResourceManager(rawFileManager);
    rawFileManager = nullptr;
    rawFileEnv = nullptr;
}

void cleanupRawFile(void* data) noexcept try {
    releaseRawFile(static_cast<napi_env>(data));
} catch (...) {}

napi_value initRawFile(napi_env env, napi_callback_info info) {
    napi_value arg;
    size_t count = 1;
    napi_valuetype type;
    if (napi_get_cb_info(env, info, &count, &arg, nullptr, nullptr) != napi_ok ||
        count != 1 || napi_typeof(env, arg, &type) != napi_ok || type != napi_object) {
        napi_throw_type_error(env, nullptr, "Expected a ResourceManager");
        return nullptr;
    }
    auto manager = OH_ResourceManager_InitNativeResourceManager(env, arg);
    if (!manager) {
        napi_throw_error(env, nullptr, "Unable to initialize native ResourceManager");
        return nullptr;
    }
    {
        std::lock_guard lock(rawFileMutex);
        auto previous = rawFileManager;
        rawFileManager = manager;
        rawFileEnv = env;
        DzhzSetRawFileReader(reinterpret_cast<void*>(readRawFile));
        if (previous) OH_ResourceManager_ReleaseNativeResourceManager(previous);
    }
    return nullptr;
}

napi_value init(napi_env env, napi_value exports) noexcept try {
    if (napi_add_env_cleanup_hook(env, cleanupWakeup, env) != napi_ok) {
        napi_throw_error(env, nullptr, "Unable to register host wakeup cleanup");
        return nullptr;
    }
    if (napi_add_env_cleanup_hook(env, cleanupRawFile, env) != napi_ok) {
        napi_throw_error(env, nullptr, "Unable to register rawfile cleanup");
        return nullptr;
    }
    androidx_compose_ui_arkui_init(env, exports);
    napi_property_descriptor methods[] = {
        {"initRawFile", nullptr, guarded<initRawFile>, nullptr, nullptr, nullptr, napi_default, nullptr},
        {"launcherForm", nullptr, guarded<launcherForm>, nullptr, nullptr, nullptr, napi_default, nullptr},
        {"runDeferred", nullptr, guarded<runDeferred>, nullptr, nullptr, nullptr, napi_default, nullptr},
        {"deferredResult", nullptr, guarded<deferredResult>, nullptr, nullptr, nullptr, napi_default, nullptr},
        {"cancelDeferred", nullptr, guarded<cancelDeferred>, nullptr, nullptr, nullptr, napi_default, nullptr},
        {"create", nullptr, guarded<create>, nullptr, nullptr, nullptr, napi_default, nullptr},
        {"back", nullptr, guarded<back>, nullptr, nullptr, nullptr, napi_default, nullptr},
        {"webLocation", nullptr, guarded<webLocation>, nullptr, nullptr, nullptr, napi_default, nullptr},
        {"webAllowsViewport", nullptr, guarded<webAllowsViewport>, nullptr, nullptr, nullptr, napi_default, nullptr},
        {"webBackSteps", nullptr, guarded<webBackSteps>, nullptr, nullptr, nullptr, napi_default, nullptr},
        {"webCanClose", nullptr, guarded<webCanClose>, nullptr, nullptr, nullptr, napi_default, nullptr},
        {"webDownload", nullptr, guarded<webDownload>, nullptr, nullptr, nullptr, napi_default, nullptr},
        {"readSession", nullptr, guarded<readSession>, nullptr, nullptr, nullptr, napi_default, nullptr},
        {"read", nullptr, guarded<readNext>, nullptr, nullptr, nullptr, napi_default, nullptr},
        {"cameraFrame", nullptr, guarded<cameraFrame>, nullptr, nullptr, nullptr, napi_default, nullptr},
        {"launch", nullptr, guarded<launch>, nullptr, nullptr, nullptr, napi_default, nullptr},
        {"launchGeneration", nullptr, guarded<launchGeneration>, nullptr, nullptr, nullptr, napi_default, nullptr},
        {"receive", nullptr, guarded<receive>, nullptr, nullptr, nullptr, napi_default, nullptr},
        {"subscribe", nullptr, guarded<subscribe>, nullptr, nullptr, nullptr, napi_default, nullptr},
        {"unsubscribe", nullptr, guarded<unsubscribe>, nullptr, nullptr, nullptr, napi_default, nullptr},
    };
    return napi_define_properties(env, exports, sizeof(methods) / sizeof(methods[0]), methods) == napi_ok ? exports : nullptr;
} catch (...) {
    napi_throw_error(env, nullptr, "Unable to initialize native host");
    return nullptr;
}
napi_module entry = {1, 0, nullptr, init, "entry", nullptr, {nullptr}};
}
extern "C" int32_t DzhzReadRawFile(const char* path, int8_t* out, int32_t capacity) {
    return readRawFile(path, out, capacity);
}
extern "C" __attribute__((constructor)) void registerModule() { napi_module_register(&entry); }
