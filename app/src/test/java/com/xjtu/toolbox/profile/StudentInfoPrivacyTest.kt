package com.xjtu.toolbox.profile

import com.xjtu.toolbox.agent.StudentInfoMasking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** #721：字段分级从严、遮挡形状、会话存档的遮挡登记。 */
class StudentInfoPrivacyTest {

    // ── 分级 ──

    @Test
    fun `公开字段按例子分级`() {
        for (caption in listOf(
            "学院", "专业", "班级", "年级", "书院", "校区", "辅导员", "班主任", "姓名", "学号",
            "院系", "学籍状态", "学生类别", "培养层次", "性别", "在校邮政编码",
        )) {
            assertEquals(caption, StudentFieldLevel.PUBLIC, StudentInfoPrivacy.levelOf(caption))
        }
    }

    @Test
    fun `个人字段按例子分级`() {
        for (caption in listOf("手机号码", "电子邮箱", "电子信箱", "宿舍号", "生源地", "紧急联系电话")) {
            assertEquals(caption, StudentFieldLevel.PERSONAL, StudentInfoPrivacy.levelOf(caption))
        }
    }

    @Test
    fun `敏感字段按例子分级`() {
        for (caption in listOf("身份证号", "家庭住址", "血型", "政治面貌", "民族", "宗教信仰", "籍贯", "出生日期")) {
            assertEquals(caption, StudentFieldLevel.SENSITIVE, StudentInfoPrivacy.levelOf(caption))
        }
    }

    @Test
    fun `敏感关键词优先于其他关键词`() {
        // 「父亲姓名」带「姓名」、「家庭联系电话」带「电话」——敏感词先查，复合字段一律从严
        assertEquals(StudentFieldLevel.SENSITIVE, StudentInfoPrivacy.levelOf("父亲姓名"))
        assertEquals(StudentFieldLevel.SENSITIVE, StudentInfoPrivacy.levelOf("家庭联系电话"))
        assertEquals(StudentFieldLevel.SENSITIVE, StudentInfoPrivacy.levelOf("家长手机号"))
        assertEquals(StudentFieldLevel.SENSITIVE, StudentInfoPrivacy.levelOf("宿舍地址"))
        // 公开例外：辅导员/班主任的名字与联系方式跟着头衔走
        assertEquals(StudentFieldLevel.PUBLIC, StudentInfoPrivacy.levelOf("辅导员电话"))
        assertEquals(StudentFieldLevel.PUBLIC, StudentInfoPrivacy.levelOf("班主任姓名"))
    }

    @Test
    fun `认不出的字段一律按敏感`() {
        for (caption in listOf("未知的字段", "随机栏目XYZ", "新加的信息")) {
            assertEquals(caption, StudentFieldLevel.SENSITIVE, StudentInfoPrivacy.levelOf(caption))
        }
        assertEquals(StudentFieldLevel.SENSITIVE, StudentInfoPrivacy.levelOf(""))
    }

    @Test
    fun `家庭成员和教育经历整栏从严`() {
        assertEquals(StudentFieldLevel.SENSITIVE, StudentInfoPrivacy.levelOf("姓名", StudentInfoPartScope.RESTRICTED))
        assertEquals(StudentFieldLevel.SENSITIVE, StudentInfoPrivacy.levelOf("联系电话", StudentInfoPartScope.RESTRICTED))
    }

    // ── 遮挡 ──

    @Test
    fun `手机号保前3后2`() {
        val masked = StudentInfoPrivacy.maskValue("13812345678")
        assertTrue(masked, masked.startsWith("138") && masked.endsWith("78"))
        assertFalse(masked.contains("1234"))
        assertNotEquals("13812345678", masked)
    }

    @Test
    fun `邮箱保前两位和域名`() {
        val masked = StudentInfoPrivacy.maskValue("zhangsan@stu.xjtu.edu.cn")
        assertTrue(masked, masked.startsWith("zh") && masked.endsWith("@stu.xjtu.edu.cn"))
        assertFalse(masked.contains("zhangsan@"))
    }

    @Test
    fun `带分隔符的号码也逐位遮挡`() {
        val masked = StudentInfoPrivacy.maskValue("138-1234-5678")
        // 格式保留、数字按位置打星：不能因为去掉了分隔符就 replace 不到而原样返回
        assertFalse(masked, masked.contains("1234"))
        assertFalse(masked, masked.contains("5678"))
        assertTrue(masked, masked.startsWith("138-"))
        assertTrue(masked, masked.endsWith("**78"))
        assertNotEquals("138-1234-5678", masked)
    }

    @Test
    fun `其他值只留前两位`() {
        val masked = StudentInfoPrivacy.maskValue("陕西省西安市雁塔区某街道")
        assertTrue(masked, masked.startsWith("陕西"))
        assertFalse(masked.contains("西安"))
        assertEquals("**", StudentInfoPrivacy.maskValue("王五"))
    }

    // ── 会话存档遮挡 ──

    @Test
    fun `登记后明文在存档文本里被换掉`() {
        val raw = "13812345678"
        val masked = StudentInfoPrivacy.maskValue(raw)
        StudentInfoMasking.record(raw, masked)
        val text = """{"role":"assistant","content":"你的手机号是 13812345678，已填入表单。"}"""
        val saved = StudentInfoMasking.mask(text)
        assertFalse(saved.contains(raw))
        assertTrue(saved.contains(masked))
    }

    @Test
    fun `没登记的文本原样返回`() {
        val text = "普通文本不改动"
        assertEquals(text, StudentInfoMasking.mask(text))
    }

    @Test
    fun `长值也登记且长的先替换`() {
        val short = "西安"
        val long = "西安市雁塔区某某路 100 号"
        val shortMasked = StudentInfoPrivacy.maskValue(short)
        val longMasked = StudentInfoPrivacy.maskValue(long)
        StudentInfoMasking.record(short, shortMasked)
        StudentInfoMasking.record(long, longMasked)
        val saved = StudentInfoMasking.mask("家在 $long 附近")
        assertFalse(saved, saved.contains(long))
        assertFalse("短值替换不能把长值截断出残段", saved.contains("雁塔区"))
    }
}
