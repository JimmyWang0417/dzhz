package com.xjtu.toolbox.lms

import com.xjtu.toolbox.platform.keyValueStore
import com.xjtu.toolbox.util.AppJson
import kotlin.uuid.ExperimentalUuidApi
import kotlin.uuid.Uuid
import kotlinx.serialization.json.*

// 和学堂网页一样，每个安装生成一次随机 UUID。仅用于数字签到，不读取硬件标识。
@OptIn(ExperimentalUuidApi::class)
internal val rollcallDeviceId: String by lazy {
    val store = keyValueStore("lms_rollcall")
    store.getString("device_id")?.takeIf { it.isNotBlank() }
        ?: Uuid.random().toString().also { store.putStringDurably("device_id", it) }
}

internal fun JsonObject.isNumberRollcall(): Boolean =
    (this["is_number"] as? JsonPrimitive)?.booleanOrNull
        ?: listOf("type", "source").any { (this[it] as? JsonPrimitive)?.contentOrNull in setOf("number", "number_rollcall") }

/** 提交前重新核对当前用户的状态；页面停留期间可能已结束、已签到或切换账号。 */
internal fun checkRollcall(value: JsonElement, target: LmsNumberRollcall): LmsRollcallResult? {
    val detail = value as? JsonObject ?: return LmsRollcallResult.UNKNOWN
    if (detail["id"]?.jsonPrimitive?.intOrNull != target.id ||
        detail["course_id"]?.jsonPrimitive?.intOrNull != target.courseId || !detail.isNumberRollcall()
    ) return LmsRollcallResult.UNKNOWN
    if ((detail["is_expired"] as? JsonPrimitive)?.booleanOrNull == true) return LmsRollcallResult.EXPIRED
    when (detail["status"]?.jsonPrimitive?.contentOrNull) {
        "finished" -> return LmsRollcallResult.EXPIRED
        "in_progress" -> Unit
        else -> return LmsRollcallResult.UNKNOWN
    }
    val mine = (detail["student_rollcalls"] as? JsonArray)?.filterIsInstance<JsonObject>()
        ?.singleOrNull { it["student_id"]?.jsonPrimitive?.intOrNull == target.studentId }
    return when (mine?.get("status")?.jsonPrimitive?.contentOrNull) {
        "absent" -> null
        "on_call_fine", "on_call_arrive_late" -> LmsRollcallResult.ALREADY_ANSWERED
        else -> LmsRollcallResult.UNKNOWN
    }
}

internal suspend fun sendRollcallAnswer(
    id: Int,
    code: String,
    deviceId: String,
    send: suspend (Int, String) -> Pair<Int, String>,
): LmsRollcallResult {
    val body = buildJsonObject {
        put("numberCode", code)
        put("deviceId", deviceId)
    }
    val (status, response) = send(id, body.toString())
    val result = runCatching { AppJson.parseToJsonElement(response) }.getOrNull()
    return when {
        status == 404 -> LmsRollcallResult.EXPIRED
        response.contains("rollcall_device_already_in_use") -> LmsRollcallResult.DEVICE_IN_USE
        response.contains("wrong_number_code") -> LmsRollcallResult.WRONG_CODE
        status != 200 -> LmsRollcallResult.UNKNOWN
        response.isBlank() || result == JsonPrimitive(true) -> LmsRollcallResult.SUCCESS
        result is JsonObject && "error" !in result && "errors" !in result &&
            result["success"] != JsonPrimitive(false) && "message" !in result -> LmsRollcallResult.SUCCESS
        else -> LmsRollcallResult.UNKNOWN
    }
}
