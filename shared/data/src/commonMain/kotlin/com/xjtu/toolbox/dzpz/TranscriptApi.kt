// l10n-ignore-file
package com.xjtu.toolbox.dzpz

import kotlinx.coroutines.withContext
import kotlinx.coroutines.IO
import kotlinx.coroutines.Dispatchers
import com.xjtu.toolbox.auth.requireSuccess
import com.xjtu.toolbox.auth.read
import com.xjtu.toolbox.auth.SiteRules
import com.xjtu.toolbox.auth.SiteChannel
import com.xjtu.toolbox.auth.SiteCall
import com.xjtu.toolbox.util.requireObj
import com.xjtu.toolbox.util.stringValue
import com.xjtu.toolbox.util.intValue
import com.xjtu.toolbox.util.longValue
import com.xjtu.toolbox.util.obj
import com.xjtu.toolbox.util.arr
import kotlinx.serialization.json.jsonObject
import com.xjtu.toolbox.util.redactUrl
import com.xjtu.toolbox.platform.Log
import com.xjtu.toolbox.auth.CampusHttpError
import com.xjtu.toolbox.auth.CasRequest
import com.xjtu.toolbox.auth.DzpzLogin
import com.xjtu.toolbox.auth.hasPdfHeader
import com.xjtu.toolbox.auth.isHttps
import com.xjtu.toolbox.auth.casPlainUrl
import com.xjtu.toolbox.auth.casUrlOrNull
import com.xjtu.toolbox.util.safeParseJsonObject
import kotlinx.serialization.json.JsonObject
import kotlin.time.Clock
import com.xjtu.toolbox.util.todayOnCampus

/**
 * 电子成绩单 API
 *
 * 工作流程：
 * 1. loadCreateForm() → 获取表单默认值 + 字段定义（含成绩单类型选项）
 * 2. getLinkageData() → 根据选定类型获取关联字段（学号、入学年份、模板路径等）
 * 3. submitCreate() → 先保存：创建申请单，拿到 requestId
 * 4. generatePreviewPdf() → 按 requestId 生成成绩单文件，学校把文档 ID 写进申请单的 field7244
 * 5. reloadAndForward() → 重新加载（读到 field7244）+ 校验 + 提交（自动转发到下载节点）
 * 6. getDownloadInfo() → 获取最终的文件下载链接
 * 7. downloadPdf() → 下载 PDF 二进制文件

 */
class TranscriptApi(private val site: SiteChannel) : TranscriptSource {

    companion object {
        private const val TAG = "TranscriptApi"
        private const val BASE = DzpzLogin.BASE_URL
        private const val LOAD_FORM = "/api/workflow/reqform/loadForm"
        private const val LINKAGE = "/api/workflow/linkage/reqDataInputResult"
        private const val GENERATE = "/api/xjtuapi/procfiles"
        internal const val OPERATION = "/api/workflow/reqform/requestOperation"
        private const val CHECK = "/api/xjtuapi/checksubmit"
        val formPaths = setOf(LOAD_FORM, LINKAGE, GENERATE, OPERATION, CHECK)
        private const val FORM_PAGE = DzpzDocuments.FORM_PAGE
        private const val FILE_DOWNLOAD = "/weaver/weaver.file.FileDownload"
        // 工作流会返回带票据的 loadlink，或由客户端按 fileId 兜底拼装下载地址。
        val readPaths = setOf(FORM_PAGE, FILE_DOWNLOAD, "/weaver/file/download")
        private val FORWARD_FORM_FIELDS = listOf(
            "field7249", "field7502", "field7248", "field7501", "field7247", "field7505",
            "field7504", "field7242", "field7241", "field7240", "field-9", "field7246",
            "field7245", "field7564", "field7244", "field7243", "field7239", "field7536",
            "field7238", "field7237", "field7250",
        )
    }

    private suspend fun post(path: String, form: List<Pair<String, String>>): String =
        withContext(Dispatchers.IO) {
            // 表单接口大多只是查询；只有建单、提交这一个接口会改数据，不重发
            val call = if (path == OPERATION) SiteCall.SUBMIT else SiteCall.READ
            site.send(CasRequest("$BASE$path", form = form), call).requireSuccess().text
        }

    private suspend fun getUserId(): String {
        if (site.token(SiteRules.DZPZ_USER) == null) site.ensureLogin(userInitiated = true)
        return site.token(SiteRules.DZPZ_USER) ?: error("未登录")
    }

    // ══════════════════════════════════════
    //  Step 1: 加载创建表单
    // ══════════════════════════════════════

    override suspend fun loadCreateForm(workflowId: Int): FormContext {
        Log.d(TAG, "loadCreateForm: workflowId=$workflowId")
        val body = buildList {
            add("beagenter" to "0")
            add("isagent" to "0")
            add("iscreate" to "1")
            add("workflowid" to workflowId.toString())
        }

        val responseBody = post(LOAD_FORM, body)
        val json = responseBody.safeParseJsonObject()

        val params = json.requireObj("params")
        val submitParams = json.requireObj("submitParams")
        val maindata = json.requireObj("maindata")

        // 提取成绩单类型选项 (field7243 的 selectattr.selectitemlist)
        val tableInfo = json.requireObj("tableInfo")
        val typeOptions = parseTypeOptions(tableInfo)

        val linkageUUID = params.get("linkageUUID")?.stringValue ?: ""
        val sigAttrStr = params.get("signatureAttributesStr")?.stringValue ?: ""
        val sigSecret = params.get("signatureSecretKey")?.stringValue ?: ""

        // 默认日期和请求名
        val dt = maindata.obj("field7249")?.get("value")?.stringValue
            ?: todayOnCampus().toString()
        val reqName = maindata.obj("field-1")?.get("value")?.stringValue ?: ""

        Log.d(TAG, "loadCreateForm: got ${typeOptions.size} type options")

        return FormContext(
            workflowId = workflowId,
            params = params,
            submitParams = submitParams,
            maindata = maindata,
            typeOptions = typeOptions,
            linkageUUID = linkageUUID,
            signatureAttributesStr = sigAttrStr,
            signatureSecretKey = sigSecret,
            defaultDate = dt,
            defaultRequestName = reqName
        )
    }

    private fun parseTypeOptions(tableInfo: JsonObject): List<TranscriptTypeOption> {
        try {
            val mainInfo = tableInfo.obj("main") ?: return emptyList()
            val fieldMap = mainInfo.obj("fieldinfomap") ?: return emptyList()
            val field7243 = fieldMap.obj("7243") ?: return emptyList()
            val selectAttr = field7243.obj("selectattr") ?: return emptyList()
            val items = selectAttr.arr("selectitemlist") ?: return emptyList()
            return items.mapNotNull { elem ->
                val obj = elem.jsonObject
                val name = obj.get("selectname")?.stringValue ?: return@mapNotNull null
                val value = obj.get("selectvalue")?.intValue ?: return@mapNotNull null
                val cancel = obj.get("cancel")?.intValue ?: 0
                TranscriptTypeOption(name, value, cancel == 1)
            }.filter { !it.cancelled }
        } catch (e: Exception) {
            Log.e(TAG, "parseTypeOptions failed", e)
            return emptyList()
        }
    }

    // ══════════════════════════════════════
    //  Step 2: 联动查询 — 获取学号/入学年/模板
    // ══════════════════════════════════════

    override suspend fun getLinkageData(ctx: FormContext, typeValue: Int): LinkageResult {
        val userId = getUserId()
        Log.d(TAG, "getLinkageData: typeValue=$typeValue")

        // 联动 1: 获取学号和入学年（触发字段 field7250=userId + field7243）
        val body1 = buildList {
            add("requestid" to "-1")
            add("workflowid" to ctx.workflowId.toString())
            add("nodeid" to "49")
            add("formid" to "-14")
            add("isbill" to "1")
            add("triSource" to "2")
            add("showAI" to "0")
            add("triFieldid_43" to "7243")
            add("rowIndexStr_43" to "-1")
            add("triTableMark_43" to "main")
            add("field7243" to "")
            add("triFieldid_64" to "7250")
            add("rowIndexStr_64" to "-1")
            add("triTableMark_64" to "main")
            add("field7250" to userId)
            add("linkageid" to "43,64")
            add("linkageUUID" to ctx.linkageUUID)
            add("wfTestStr" to "")
            add("f_weaver_belongto_userid" to userId)
            add("f_weaver_belongto_usertype" to "0")
        }

        val json1 = post(LINKAGE, body1).safeParseJsonObject()

        val assign64 = json1.obj("assignInfo_64")
            ?.obj("changeValue")
        val studentId = assign64?.obj("field7237")?.get("value")?.stringValue ?: ""
        val enrollYear = assign64?.obj("field7536")?.get("value")?.stringValue ?: ""

        // 联动 2: 获取模板路径和业务分类名（触发字段 field7243=typeValue）
        val body2 = buildList {
            add("requestid" to "-1")
            add("workflowid" to ctx.workflowId.toString())
            add("nodeid" to "49")
            add("formid" to "-14")
            add("isbill" to "1")
            add("triSource" to "1")
            add("showAI" to "0")
            add("triFieldid_43" to "7243")
            add("rowIndexStr_43" to "-1")
            add("triTableMark_43" to "main")
            add("field7243" to typeValue.toString())
            add("linkageid" to "43")
            add("linkageUUID" to ctx.linkageUUID)
            add("wfTestStr" to "")
            add("f_weaver_belongto_userid" to userId)
            add("f_weaver_belongto_usertype" to "0")
        }

        val json2 = post(LINKAGE, body2).safeParseJsonObject()

        val assign43 = json2.obj("assignInfo_43")
            ?.obj("changeValue")
        val templatePath = assign43?.obj("field7247")?.get("value")?.stringValue ?: ""
        val categoryName = assign43?.obj("field7241")?.get("value")?.stringValue ?: ""

        return LinkageResult(
            studentId = studentId,
            enrollYear = enrollYear,
            templatePath = templatePath,
            categoryName = categoryName,
            workflowIdField = ctx.workflowId.toString()
        )
    }

    // ══════════════════════════════════════
    //  Step 4: 生成成绩单文件（必须在申请单保存之后）
    // ══════════════════════════════════════

    /** 学校只回 "ok"，文档 ID 不在响应里，要重新加载申请单从 field7244 读。 */
    override suspend fun generatePreviewPdf(workflowId: Int, typeValue: Int, requestId: Int) {
        val userId = getUserId()
        Log.d(TAG, "generatePreviewPdf: wfId=$workflowId, type=$typeValue, requestId=$requestId")
        val body = buildList {
            add("reqid" to requestId.toString())
            add("wfid" to workflowId.toString())
            add("uid" to userId)
            add("fjmc" to "dzcjdyl")
            add("cjdwj" to "")
            add("sfybc" to "1")
            add("cjdlx" to typeValue.toString())
        }

        post(GENERATE, body).trim().ifEmpty { error("生成成绩单失败：服务器无响应") }
    }

    // ══════════════════════════════════════
    //  Step 3: 保存（创建流程 → 获取 requestId）
    // ══════════════════════════════════════

    override suspend fun submitCreate(
        ctx: FormContext,
        linkage: LinkageResult,
        typeValue: Int
    ): SubmitResult {
        val userId = getUserId()
        Log.d(TAG, "submitCreate: typeValue=$typeValue")

        val token = ctx.submitParams.get("${userId}_${ctx.workflowId}_addrequest_submit_token")
            ?.longValue ?: Clock.System.now().toEpochMilliseconds()

        val body = buildList {
            add("formid" to "-14")
            add("f_weaver_belongto_userid" to userId)
            add("isWorkflowDoc" to "false")
            add("f_weaver_belongto_usertype" to "0")
            add("nodetype" to "0")
            add("method" to "")
            add("needoutprint" to "")
            add("src" to "save")
            add("isMultiDoc" to "")
            add("topage" to "")
            add("${userId}_${ctx.workflowId}_addrequest_submit_token" to token.toString())
            add("workflowtype" to "26")
            add("iscreate" to "1")
            add("comemessage" to "")
            add("remindTypes" to "")
            add("rand" to "")
            add("requestid" to "-1")
            add("linkageUUID" to ctx.linkageUUID)
            add("htmlfieldids" to "")
            add("needwfback" to "")
            add("lastloginuserid" to userId)
            add("nodeid" to "49")
            add("workflowid" to ctx.workflowId.toString())
            add("isbill" to "1")
            add("isOdocRequest" to "0")
            add("enableIntervenor" to "")
            add("linkageUnFinishedKey" to "")
            add("remark" to "")
            add("remarkquote" to "")
            add("actiontype" to "requestOperation")
            add("closePage" to "false")
            add("type" to "save")
            add("isFirstSubmit" to "")
            add("existChangeRange" to "field7536,field7237,field7245,field7243,field7247,field7241,field7244,field7501")
            // ── 表单字段 ──
            add("field7249" to ctx.defaultDate)
            add("field7501" to "1")       // 份数
            add("requestname" to ctx.defaultRequestName)
            add("requestlevel" to "0")    // 紧急程度：正常
            add("field7240" to "西安交通大学")
            add("field7250" to userId)    // 创建人
            add("field7246" to userId)    // 申请人
            add("field7243" to typeValue.toString())
            add("field-10" to "")
            add("field7237" to linkage.studentId)
            add("field7239" to "")        // 邮箱
            add("field7238" to "")        // 电话
            add("field7502" to "")
            add("field7536" to linkage.enrollYear)
            add("field7244" to "")        // 成绩单文档 ID：保存后由 procfiles 写入
            add("field7241" to linkage.categoryName)
            add("field7504" to "")
            add("field7247" to linkage.templatePath)
            add("field7245" to linkage.workflowIdField)
            add("mainFieldUnEmptyCount" to "11")
            add("detailFieldUnEmptyCount" to "0")
            add("signatureAttributesStr" to ctx.signatureAttributesStr)
            add("signatureSecretKey" to ctx.signatureSecretKey)
            add("selectNextFlow" to "0")
            add("openDataVerify" to "0")
            add("wfTestStr" to "")
        }

        val json = post(OPERATION, body).safeParseJsonObject()

        val data = json.obj("data")
            ?: error("提交失败：${json.get("message")?.stringValue ?: "未知错误"}")
        val type = data.get("type")?.stringValue
        if (type != "SUCCESS") {
            error("提交失败：$type")
        }

        val resultInfo = data.requireObj("resultInfo")
        val requestId = resultInfo.get("requestid").intValue
        val sessionKey = resultInfo.get("sessionkey").stringValue
        val submitData = data.obj("submitParams")
        val newToken = submitData?.get("${userId}_${ctx.workflowId}_addrequest_submit_token")
            ?.longValue ?: (submitData?.get("${userId}_${requestId}_request_submit_token")?.longValue
            ?: Clock.System.now().toEpochMilliseconds())

        Log.d(TAG, "submitCreate: requestId=$requestId")
        return SubmitResult(requestId, sessionKey, newToken)
    }

    // ══════════════════════════════════════
    //  Step 5: 重新加载 → 校验 → 第二次提交
    // ══════════════════════════════════════

    override suspend fun reloadAndForward(
        ctx: FormContext,
        firstResult: SubmitResult,
        typeValue: Int,
    ): SubmitResult {
        val userId = getUserId()
        Log.d(TAG, "reloadAndForward: requestId=${firstResult.requestId}")
        val loadJson = post(LOAD_FORM, buildReloadBody(userId, firstResult)).safeParseJsonObject()
        val newParams = loadJson.obj("params")
        val newSubmitParams = loadJson.obj("submitParams")
        val newMaindata = loadJson.obj("maindata")

        // 学校页面提交前也会调一次，结果只作记录；它出错时申请单已经建好，接着往下走
        val checkResult = try {
            post(CHECK, buildCheckBody(userId, ctx, firstResult, typeValue)).trim().ifEmpty { "1" }
        } catch (e: CampusHttpError) {
            "HTTP ${e.status}"
        }
        Log.d(TAG, "reloadAndForward: checksubmit=$checkResult")

        if (mainField(newMaindata, "field7244").isBlank()) {
            error("生成成绩单失败：学校系统没有返回成绩单文件")
        }
        val submitBody = buildForwardBody(userId, ctx, firstResult, newParams, newSubmitParams, newMaindata)
        val raw = post(OPERATION, submitBody)
        return parseForwardResult(raw, firstResult, userId)
    }

    private fun mainField(maindata: JsonObject?, name: String): String =
        maindata?.obj(name)?.get("value")?.stringValue ?: ""

    private fun buildReloadBody(userId: String, firstResult: SubmitResult): List<Pair<String, String>> = listOf(
        "belongTest" to "false",
        "f_weaver_belongto_userid" to userId,
        "f_weaver_belongto_usertype" to "0",
        "isOpenContinuationProcess" to "undefined",
        "isaffirmance" to "0",
        "needRemind" to "false",
        "requestid" to firstResult.requestId.toString(),
        "saveType" to "undefined",
        "selectNextFlow" to "0",
        "sessionkey" to firstResult.sessionKey,
    )

    private fun buildCheckBody(
        userId: String,
        ctx: FormContext,
        firstResult: SubmitResult,
        typeValue: Int,
    ): List<Pair<String, String>> = listOf(
        "reqid" to firstResult.requestId.toString(),
        "wfid" to ctx.workflowId.toString(),
        "uid" to userId,
        "sqrq" to ctx.defaultDate,
        "cjdlx" to typeValue.toString(),
    )

    private fun buildForwardBody(
        userId: String,
        ctx: FormContext,
        firstResult: SubmitResult,
        newParams: JsonObject?,
        newSubmitParams: JsonObject?,
        newMaindata: JsonObject?,
    ): List<Pair<String, String>> {
        val currentDate = newParams?.get("lastOperateDate")?.stringValue ?: ctx.defaultDate
        val currentTime = newParams?.get("lastOperateTime")?.stringValue ?: ""
        val submitToken = newSubmitParams?.get("${userId}_${firstResult.requestId}_request_submit_token")
            ?.longValue ?: firstResult.submitToken
        val addToken = newSubmitParams?.get("${userId}_${ctx.workflowId}_addrequest_submit_token")
            ?.longValue ?: firstResult.submitToken
        return buildList {
            add("formid" to "-14")
            add("isSubmitDirectNode" to "")
            add("openByDefaultBrowser" to "")
            add("iscreate" to "0")
            add("creatertype" to "0")
            add("isdialog" to "1")
            add("${userId}_${firstResult.requestId}_request_submit_token" to submitToken.toString())
            add("lastOperateDate" to currentDate)
            add("createdoc" to "")
            add("nodeid" to "49")
            add("workflowid" to ctx.workflowId.toString())
            add("isbill" to "1")
            add("authStr" to (newParams?.get("authStr")?.stringValue ?: ""))
            add("f_weaver_belongto_userid" to userId)
            add("currenttime" to currentTime)
            add("f_weaver_belongto_usertype" to "0")
            add("agentorByAgentId" to "-1")
            add("isMultiDoc" to "")
            add("inputcheck" to "")
            add("comemessage" to "")
            add("lastOperateTime" to currentTime)
            add("temphasUseTempletSucceed" to "")
            add("workflowRequestLogId" to "")
            add("edesign_layout" to "")
            add("requestid" to firstResult.requestId.toString())
            add("isremark" to "0")
            add("creater" to userId)
            add("htmlfieldids" to "")
            add("SubmitToNodeid" to "")
            add("isCptwf" to "false")
            add("isovertime" to "")
            add("agentType" to "0")
            add("authSignatureStr" to (newParams?.get("authSignatureStr")?.stringValue ?: ""))
            add("nodetype" to "0")
            add("needoutprint" to "")
            add("lastOperator" to userId)
            add("topage" to "")
            add("${userId}_${ctx.workflowId}_addrequest_submit_token" to addToken.toString())
            add("isFormSignature" to "0")
            add("remindTypes" to "")
            add("fromFlowDoc" to "")
            add("RejectNodes" to "")
            add("linkageUUID" to (newParams?.get("linkageUUID")?.stringValue ?: ""))
            add("billid" to (newParams?.get("billid")?.stringValue ?: ""))
            add("lastnodeid" to "")
            add("uploadType" to "")
            add("isSignMustInput" to "")
            add("RejectToNodeid" to "")
            add("isWorkflowDoc" to "false")
            add("src" to "submit")
            add("annexmaxUploadImageSize" to "")
            add("takisremark" to "0")
            add("workflowtype" to "26")
            add("remarkLocation" to "")
            add("needcheck" to "")
            add("needcheckLock" to "false")
            add("selectfieldvalue" to "")
            add("RejectToType" to "")
            add("currentdate" to currentDate)
            add("needwfback" to "0")
            add("isOdocRequest" to "0")
            add("enableIntervenor" to "")
            add("verifyRequiredRange" to "field-9999,field7243,")
            add("linkageUnFinishedKey" to "")
            add("remark" to "")
            add("remarkquote" to "")
            add("actiontype" to "requestOperation")
            add("isFirstSubmit" to "0")
            add("existChangeRange" to "")
            addAll(FORWARD_FORM_FIELDS.map { name -> name to mainField(newMaindata, name) })
            add("requestname" to (newMaindata?.obj("field-1")?.get("value")?.stringValue ?: ""))
            add("requestlevel" to "0")
            add("field-10" to "")
            add("chatsType" to "-1")
            add("messageType" to "-1")
            add("mainFieldUnEmptyCount" to "12")
            add("detailFieldUnEmptyCount" to "0")
            add("signatureAttributesStr" to (newParams?.get("signatureAttributesStr")?.stringValue ?: ""))
            add("signatureSecretKey" to (newParams?.get("signatureSecretKey")?.stringValue ?: ""))
            add("selectNextFlow" to "0")
            add("openDataVerify" to "0")
            add("wfTestStr" to "")
        }
    }

    private fun parseForwardResult(
        raw: String,
        firstResult: SubmitResult,
        userId: String,
    ): SubmitResult {
        val submitJson = raw.safeParseJsonObject()
        val data = submitJson.obj("data")
        if (data == null) {
            val detail = submitJson.get("errorMsg")?.stringValue
                ?: submitJson.get("message")?.stringValue
                ?: submitJson.get("tips")?.stringValue
                ?: "未知错误"
            Log.e(TAG, "reloadAndForward: submit failed, no data object. detail=$detail")
            error("转发失败：$detail")
        }
        val resultType = data.get("type")?.stringValue
        if (resultType != "SUCCESS") {
            val msgInfo = data.obj("messageInfo")
            val errorMsg = msgInfo?.get("message")?.stringValue
                ?: data.get("message")?.stringValue
                ?: data.get("errorMsg")?.stringValue
            val detail = errorMsg ?: resultType ?: "提交被拒绝"
            Log.e(TAG, "reloadAndForward: resultType=$resultType, errorMsg=$errorMsg")
            error("转发失败：$detail")
        }
        val msgInfo = data.obj("messageInfo")
        val resultInfo = data.obj("resultInfo")
        val newSessionKey = resultInfo?.get("sessionkey")?.stringValue
            ?: msgInfo?.get("sessionkey")?.stringValue ?: ""
        val forwardSubmitParams = data.obj("submitParams")
        val newSubmitToken = forwardSubmitParams?.get("${userId}_${firstResult.requestId}_request_submit_token")
            ?.longValue ?: Clock.System.now().toEpochMilliseconds()
        Log.d(TAG, "reloadAndForward: SUCCESS, nextNode=${msgInfo?.get("nextNodeNames")?.stringValue}")
        return SubmitResult(firstResult.requestId, newSessionKey, newSubmitToken)
    }

    // ══════════════════════════════════════
    //  Step 6: 获取下载链接
    // ══════════════════════════════════════

    override suspend fun getDownloadInfo(secondResult: SubmitResult): DownloadInfo {
        val userId = getUserId()
        Log.d(TAG, "getDownloadInfo: requestId=${secondResult.requestId}")

        val body = buildList {
            add("belongTest" to "false")
            add("f_weaver_belongto_userid" to userId)
            add("f_weaver_belongto_usertype" to "0")
            add("isOpenContinuationProcess" to "undefined")
            add("isRefresh" to "1")
            add("isShowChart" to "3")
            add("isaffirmance" to "0")
            add("needRemind" to "false")
            add("requestid" to secondResult.requestId.toString())
            add("saveType" to "undefined")
            add("sessionkey" to secondResult.sessionKey)
        }

        val json = post(LOAD_FORM, body).safeParseJsonObject()
        val maindata = json.obj("maindata")

        // 从 field7564 提取下载链接
        val field7564 = maindata?.obj("field7564")
        val specialobj = field7564?.obj("specialobj")
        val filedatas = specialobj?.arr("filedatas")

        if (filedatas != null && filedatas.size > 0) {
            val fileData = filedatas[0].jsonObject
            val filename = fileData.get("filename")?.stringValue ?: "成绩单.pdf"
            val loadlink = fileData.get("loadlink")?.stringValue
                ?: error("下载链接不存在")
            val filesize = fileData.get("filesize")?.stringValue ?: ""

            Log.d(TAG, "getDownloadInfo: filename=$filename, size=$filesize")
            return DownloadInfo(
                filename = filename,
                downloadUrl = if (loadlink.startsWith("http")) loadlink else "$BASE$loadlink",
                filesize = filesize
            )
        }

        // Fallback: 从 field7244 提取文档 ID 后构建下载 URL
        val field7244 = maindata?.obj("field7244")
        val docId = field7244?.get("value")?.stringValue
        if (docId != null) {
            val params2 = json.obj("params")
            val authStr2 = params2?.get("authStr")?.stringValue ?: ""
            val authSig2 = params2?.get("authSignatureStr")?.stringValue ?: ""
            val docName = field7244.obj("specialobj")?.get("name")?.stringValue ?: "成绩单.pdf"
            val dlUrl = "$BASE$FILE_DOWNLOAD?fileid=$docId&download=1" +
                    "&requestid=${secondResult.requestId}&desrequestid=0" +
                    "&authStr=$authStr2&authSignatureStr=$authSig2" +
                    "&f_weaver_belongto_userid=$userId&f_weaver_belongto_usertype=0&fromrequest=1"
            Log.d(TAG, "getDownloadInfo: fallback URL with docId=$docId")
            return DownloadInfo(filename = docName, downloadUrl = dlUrl, filesize = "")
        }

        error("无法获取下载链接：成绩单文件尚未生成")
    }

    // ══════════════════════════════════════
    //  Step 7: 下载 PDF
    // ══════════════════════════════════════

    override suspend fun downloadPdf(url: String): ByteArray {
        Log.d(TAG, "downloadPdf: url=${url.redactUrl()}")
        // 学校返回的绝对地址可能写成 http，同一台主机统一走 https
        val target = if (url.startsWith("http://${DzpzDocuments.HOST}/")) "https" + url.removePrefix("http") else url
        val host = casUrlOrNull(target)?.takeIf { it.isHttps }?.let(::casPlainUrl)?.host.orEmpty()
        require(host == DzpzDocuments.HOST || host.endsWith(".xjtu.edu.cn")) { "下载链接无效" }
        val request = CasRequest(
            target, headers = mapOf("Referer" to "$BASE$FORM_PAGE"), transcriptPdf = true,
        )
        val reply = site.read(request)
        if (reply.code != 200) error("下载失败：HTTP ${reply.code}")
        check(reply.bytes.hasPdfHeader()) { "下载失败：服务器未返回 PDF" }
        return reply.bytes
    }
}
