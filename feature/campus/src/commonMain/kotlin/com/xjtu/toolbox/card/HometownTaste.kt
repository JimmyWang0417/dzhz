// l10n-ignore-file: Chinese stall-name keyword dictionary matching upstream merchant names
package com.xjtu.toolbox.card

/**
 * 吃饭的口味画像：家乡口味、吃过几家档口、带「面」字的档口吃了几次。
 *
 * 校园卡页的吃饭画像（[CampusCardAnalysis.personaTags]）和学期、年度手账的星盘页共用这一份判据，
 * 两边说的「家乡味」永远对得上。
 */
data class TasteProfile(
    /** 生源地省份（学号推出，见 `ProvinceCode`）；推不出是 null。 */
    val province: String?,
    /** 命中家乡关键词、次数最多的那家档口和次数；没命中是 null。 */
    val hometown: Pair<String, Int>?,
    /** 吃过几家不同的档口。 */
    val stalls: Int,
    /** 带「面」字的档口吃了几次。 */
    val noodles: Int,
)

object HometownTaste {

    /**
     * 省份 → 档口名里的家乡风味关键词。照校内真实档口名配（临沂炒鸡、重庆小面、潼关肉夹馍……）。
     *
     * 新疆、宁夏、甘肃、青海不配「民族风味」：那几个字在档口名里指清真，拿省份去对它就成了按民族贴标签。
     * 西藏关键词太少，不配；配不上的走 [line] 里「西安的面」那条兜底。
     */
    private val KEYWORDS: Map<String, List<String>> = buildMap {
        fun put(provinces: List<String>, keys: List<String>) = provinces.forEach { put(it, keys) }
        put(listOf("山东"), listOf("炒鸡", "煎饼", "鲁"))
        put(listOf("重庆"), listOf("重庆", "渝", "小面", "鸡公煲"))
        put(listOf("四川"), listOf("川", "成都", "冒菜", "钵钵鸡", "串串"))
        put(listOf("陕西"), listOf("凉皮", "肉夹馍", "夹馍", "饸络", "岐山", "老陕", "泡馍", "biangbiang", "油泼"))
        put(listOf("山西"), listOf("刀削面", "晋"))
        put(listOf("江西"), listOf("江西", "瓦罐", "赣", "拌粉"))
        put(listOf("广东", "香港", "澳门"), listOf("肠粉", "烧腊", "猪脚饭", "粤", "煲仔", "茶餐厅"))
        put(listOf("台湾"), listOf("卤肉饭", "台式"))
        put(listOf("上海", "江苏", "浙江"), listOf("杭州", "上海", "小笼", "生煎", "汤包", "本帮"))
        put(listOf("云南"), listOf("米线", "滇"))
        put(listOf("湖北"), listOf("掉渣饼", "热干面", "鄂"))
        put(listOf("湖南"), listOf("湘", "剁椒"))
        put(listOf("广西"), listOf("螺蛳粉", "桂林米粉"))
        put(listOf("贵州"), listOf("酸汤", "贵州"))
        put(listOf("河南"), listOf("烩面", "胡辣汤"))
        put(listOf("北京", "天津"), listOf("炸酱面", "煎饼果子"))
        put(listOf("河北"), listOf("驴肉火烧"))
        put(listOf("辽宁", "吉林", "黑龙江"), listOf("东北", "锅包肉", "铁锅炖"))
        put(listOf("安徽"), listOf("板面", "牛肉汤"))
        put(listOf("福建"), listOf("沙县", "扁肉", "闽"))
        put(listOf("海南"), listOf("椰子鸡", "清补凉"))
    }

    /** 从这段流水算口味画像（只看餐饮）。 */
    fun profile(province: String?, transactions: List<Transaction>): TasteProfile {
        val meals = transactions.filter { it.amount < 0 && foodSubCategory(it) != null }
        val byStall = meals.groupingBy { it.displayMerchant }.eachCount()
        val keys = province?.let { KEYWORDS[it] }.orEmpty()
        val hometown = byStall.filterKeys { name -> keys.any { name.contains(it) } }.maxByOrNull { it.value }?.toPair()
        return TasteProfile(
            province = province,
            hometown = hometown,
            stalls = byStall.size,
            noodles = byStall.filterKeys { it.contains("面") }.values.sum(),
        )
    }

    /**
     * 一句话：「山东来的胃，这学期去了 54 次「临沂炒鸡拌饭」」；本地生就是「家门口的味道」；
     * 家乡味不够 5 次而面吃得多就说「西安的面把你收服了」；都不够返回 null。[period] 是「这学期」「今年」。
     */
    fun line(p: TasteProfile, period: String): String? {
        val (stall, n) = p.hometown?.takeIf { it.second >= 5 } ?: (null to 0)
        return when {
            stall != null && p.province == "陕西" -> "家门口的味道：「$stall」${period}去了 $n 次"
            stall != null -> "${p.province}来的胃，${period}去了 $n 次「$stall」"
            p.noodles >= 10 -> "西安的面把你收服了，${period}吃了 ${p.noodles} 碗面"
            else -> null
        }
    }
}
