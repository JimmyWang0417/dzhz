package com.xjtu.toolbox.profile

import kotlinx.datetime.LocalDate
import com.xjtu.toolbox.account.DEMO_ACCOUNT_ID
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import com.xjtu.toolbox.account.AccountContext
import com.xjtu.toolbox.platform.keyValueStore
import com.xjtu.toolbox.util.singletonState

/**
 * 单姓：公安部户政管理研究中心《二〇二〇年全国姓名报告》表 1「2020年百家姓」，按人口从多到少的前 100 个。
 * 复姓：同一份报告「常见复姓」一节列出的 14 个。
 * 出处：https://china.huanqiu.com/article/41qRMMCzCVs （环球网转载，含原表）
 */
private const val SURNAMES =
    "王李张刘陈杨黄赵吴周徐孙马朱胡郭何林罗高郑梁谢宋唐许韩邓冯曹彭曾肖田董潘袁蔡蒋余于杜叶程魏苏吕丁任卢" +
        "姚沈钟姜崔谭陆范汪廖石金韦贾夏付方邹熊白孟秦邱侯江尹薛闫段雷龙黎史陶贺毛郝顾龚邵万覃武钱戴严莫孔向常"

private val COMPOUND_SURNAMES =
    setOf("欧阳", "上官", "皇甫", "令狐", "诸葛", "司徒", "司马", "申屠", "夏侯", "贺兰", "完颜", "慕容", "尉迟", "长孙")

/** 头一个字像单姓，其实是复姓或藏族名字的一部分。 */
private val NOT_SURNAMES = setOf("万俟", "白玛")

/**
 * 建议的叫法：张建国、欧阳建国都是「建国」。只是一个可选项，不直接生效。下面这些没有建议，原样返回：
 * 两个字的、去掉复姓只剩一个字的、四个字却不是复姓的、表外的姓，
 * 「万俟」「白玛」开头的（不是单姓），以及带间隔号、字母、生僻字（不在基本汉字区）的。
 */
fun callNameOf(fullName: String): String {
    val name = fullName.filterNot { it.isWhitespace() }
    return when {
        name.any { it !in '一'..'鿿' } -> fullName.trim()
        name.take(2) in COMPOUND_SURNAMES -> if (name.length == 4) name.drop(2) else name
        name.length == 3 && name[0] in SURNAMES && name.take(2) !in NOT_SURNAMES -> name.drop(1)
        else -> name
    }
}

enum class CallNameMode(val key: String) {
    /** 按 [callNameOf] 只叫名字。 */
    GIVEN("given"),
    FULL("full"),
    CUSTOM("custom"),
    HIDDEN("hidden"),
}

/** 「怎么称呼你」：首页和小岱共用，按账号分开存在本机。 */
object CallNames {
    /** 自己写的最多这么宽：一个汉字算两格，字母、数字算一格，即 12 个汉字或 24 个字母。 */
    private const val MAX_WIDTH = 24

    /** 没选过时怎么叫。 */
    val DEFAULT = CallNameMode.FULL

    /** 首页问一次「怎么称呼你」，显示过这么多天没人理就不再问。 */
    private const val ASK_DAYS = 3
    private const val ASKED_DAYS = "call_name_asked_days"
    private const val ASKED_ON = "call_name_asked_on"
    private const val ANSWERED = ASK_DAYS + 1
    private const val MODE = "call_name_mode"
    private const val CUSTOM = "call_name"
    private var revision by singletonState { mutableIntStateOf(0) }

    private fun store(account: String?) = keyValueStore(PERSONAL_STORE + AccountContext.suffixFor(account))

    fun mode(account: String?): CallNameMode = revision.let {
        val saved = store(account).getString(MODE)
        CallNameMode.entries.firstOrNull { it.key == saved } ?: DEFAULT
    }

    /** 自己写的那个；没写过是空串。 */
    fun custom(account: String?): String = revision.let { store(account).getString(CUSTOM).orEmpty() }

    /** 怎么称呼 [account]；空串是不称呼。自己写的还空着时按默认的来。 */
    fun of(account: String?, fullName: String): String = when (val mode = mode(account)) {
        CallNameMode.CUSTOM -> custom(account).ifEmpty { written(DEFAULT, fullName) }
        else -> written(mode, fullName)
    }

    private fun written(mode: CallNameMode, fullName: String): String = when (mode) {
        CallNameMode.HIDDEN, CallNameMode.CUSTOM -> ""
        CallNameMode.FULL -> fullName.trim()
        CallNameMode.GIVEN -> callNameOf(fullName)
    }

    /** 写进小岱用户画像的称呼，空串是不写。画像会发给模型服务商，默认的全名不写，用户选过的才写。 */
    fun forAgent(account: String?, fullName: String): String = if (chosen(account)) of(account, fullName) else ""

    private fun chosen(account: String?): Boolean =
        store(account).getString(MODE) != null && (mode(account) != CallNameMode.CUSTOM || custom(account).isNotEmpty())

    /** [today] 要不要在首页问 [account]：选过、点开过，或者问满 [ASK_DAYS] 天都不再问。 */
    fun shouldAsk(account: String?, today: LocalDate): Boolean = revision.let {
        if (account == null || account == DEMO_ACCOUNT_ID) return false
        val store = store(account)
        if (store.getString(MODE) != null) return false
        val days = store.getInt(ASKED_DAYS, 0)
        days < ASK_DAYS || days == ASK_DAYS && store.getString(ASKED_ON) == today.toString()
    }

    /** 今天把这句话显示出来了。 */
    fun asked(account: String?, today: LocalDate) {
        val store = store(account)
        if (store.getString(ASKED_ON) == today.toString()) return
        store.putString(ASKED_ON, today.toString())
        store.putInt(ASKED_DAYS, store.getInt(ASKED_DAYS, 0) + 1)
    }

    /** 点开看过就算回应了，不管最后选没选。 */
    fun answered(account: String?) {
        store(account).putInt(ASKED_DAYS, ANSWERED)
        revision++
    }

    /** 存储被存档、同步改过，让界面重读。 */
    fun reload() {
        revision++
    }

    fun set(account: String?, mode: CallNameMode) {
        store(account).putString(MODE, mode.key)
        revision++
    }

    fun setCustom(account: String?, name: String) {
        store(account).putString(CUSTOM, clean(name))
        set(account, CallNameMode.CUSTOM)
    }

    /** 称呼会写进小岱的系统提示：只留一行，长度有限。 */
    fun clean(name: String): String =
        name.map { if (it.isISOControl() || it == '\u2028' || it == '\u2029') ' ' else it }.joinToString("").trim().let(::limit).trim()

    /** 超出宽度的部分去掉，不拆开一个字。 */
    fun limit(name: String): String {
        var width = 0
        var end = 0
        while (end < name.length) {
            val size = if (name[end].isHighSurrogate() && end + 1 < name.length) 2 else 1
            width += if (name[end].code < 0x2E80) 1 else 2
            if (width > MAX_WIDTH) break
            end += size
        }
        return name.take(end)
    }
}

/** 存档导入、同步写完本机数据后调。 */
fun reloadPersonalSettings() {
    CallNames.reload()
    UsualCampus.reload()
}

/** 称呼和常用校区存在一起。名字不能改。 */
internal const val PERSONAL_STORE = "personal"
