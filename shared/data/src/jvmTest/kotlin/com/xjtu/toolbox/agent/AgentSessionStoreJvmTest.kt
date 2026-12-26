package com.xjtu.toolbox.agent

import com.xjtu.toolbox.account.AccountContext
import java.io.File
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** 屁岱的多会话落盘。 */
class AgentSessionStoreJvmTest {

    private lateinit var root: File

    private fun store() = AgentSessionStore(rootDirOf = { root })

    private fun dir(suffix: String = AccountContext.safeSuffix()) = File(root, "agent_sessions$suffix")

    @BeforeTest
    fun setUp() {
        root = Files.createTempDirectory("xjtu-agent-session-test").toFile()
        AccountContext.activeAccountId = null
    }

    @AfterTest
    fun tearDown() {
        AccountContext.activeAccountId = null
        root.deleteRecursively()
    }

    @Test
    fun `排队期间切了账号，仍写回原来的账号`() {
        AccountContext.activeAccountId = "a"
        val mine = store().pinned()
        AccountContext.activeAccountId = "b"
        mine.save("s1", StoredConversation(messages = listOf(StoredMessage("user", "a 的对话"))), "对话")
        assertTrue(File(dir("_a"), "convo_s1.json").exists())
        assertTrue(store().list().isEmpty())
    }

    @Test
    fun `索引路径存在但不可读取时仍能从正文恢复会话`() {
        val sessions = store()
        val session = sessions.create()
        val index = File(dir(), "index.json")
        check(index.delete() && index.mkdir())
        assertEquals(session.id, sessions.list().single().id)
        assertNotNull(sessions.load(session.id))
    }

    @Test
    fun `新会话落在同名目录与同名文件里`() {
        val session = store().create()

        assertEquals("新对话", session.title)
        assertEquals(session.createdAt, session.updatedAt)
        assertFalse(session.locked)
        assertTrue(File(dir(), "index.json").exists(), "索引还是 index.json")
        assertTrue(File(dir(), "convo_${session.id}.json").exists(), "会话内容还是 convo_<id>.json")

        val index = File(dir(), "index.json").readText()
        listOf("\"id\"", "\"title\"", "\"createdAt\"", "\"updatedAt\"", "\"locked\"").forEach {
            assertTrue(index.contains(it), "索引里应当有 $it：$index")
        }
    }

    @Test
    fun `建两个会话，列表按最近更新降序`() {
        val s = store()
        val first = s.create()
        Thread.sleep(2)
        val second = s.create()
        assertEquals(listOf(second.id, first.id), s.list().map { it.id })

        Thread.sleep(2)
        s.rename(first.id, "问过了")
        assertEquals(listOf(first.id, second.id), s.list().map { it.id })
        assertEquals("问过了", s.list().first().title)
    }

    @Test
    fun `改名默认锁标题，AI 总结不会再覆盖它`() {
        val s = store()
        val session = s.create()
        assertFalse(s.isLocked(session.id))

        s.rename(session.id, "期末成绩")
        assertTrue(s.isLocked(session.id))
        assertEquals("期末成绩", s.list().single().title)

        // 不锁的那种（AI 自动起的标题）下次还能被改
        s.rename(session.id, "临时", lock = false)
        assertFalse(s.isLocked(session.id))
    }

    @Test
    fun `标题一律按 12 字截断`() {
        val session = store().create("一二三四五六七八九十十一十二三")
        assertEquals("一二三四五六七八九十十一…", session.title)
        assertEquals(session.title, store().list().single().title)
    }

    @Test
    fun `会话内容往返：消息、LLM 历史、token 与图片路径一个不丢`() {
        val s = store()
        val session = s.create()
        val convo = StoredConversation(
            messages = listOf(
                StoredMessage(
                    role = "user",
                    content = "今天有什么课",
                    nav = listOf(listOf("看课表", "schedule")),
                    widgets = listOf(StoredWidget("ScheduleWidget", """{"day":1}""")),
                    reasoningContent = "先查课表",
                    timestamp = 1_700_000_000_000L,
                    toolError = null,
                    images = listOf("/data/user/0/…/photo.jpg"),
                ),
                StoredMessage(role = "tool_event", content = "已查课表", toolError = "error: timeout"),
            ),
            llmHistory = """[{"role":"user","content":"今天有什么课"}]""",
            lastTotalTokens = 12_345L,
            contextExhausted = false,
        )

        s.save(session.id, convo, "今天的课")
        val back = assertNotNull(s.load(session.id))

        assertEquals(convo, back)
        assertEquals(listOf("/data/user/0/…/photo.jpg"), back.messages[0].images)
        assertEquals("error: timeout", back.messages[1].toolError)
        assertEquals("今天的课", s.list().single().title)
    }

    @Test
    fun `可见对话存储保留附件但不落盘隐藏历史`() {
        val removedImages = mutableListOf<String>()
        val files = object : AgentSessionFiles {
            override fun names() = root.list().orEmpty().toList()
            override fun modifiedAt(name: String) = File(root, name).lastModified()
            override fun read(name: String) = File(root, name).takeIf { it.isFile }?.readText()
            override fun replace(name: String, contents: String) = File(root, name).writeText(contents)
            override fun remove(name: String) { File(root, name).delete() }
            override fun removeImage(path: String) { removedImages += path }
        }
        val sessions = AgentFileSessions(files, newId = { "my-chat" }, storedForm = { it.copy(llmHistory = "[]") })
        val id = sessions.create().id
        val message = StoredMessage(role = "user", content = "解释图片", images = listOf("picked.jpg"))
        sessions.save(id, StoredConversation(messages = listOf(message), llmHistory = "[hidden context]"), "解释图片")

        val reopened = AgentFileSessions(files, newId = { error("Expected a saved session") })
        assertEquals(StoredConversation(messages = listOf(message)), reopened.load(id))
        assertFalse(File(root, "convo_my-chat.json").readText().contains("hidden context"))
        assertFalse(reopened.list().single().empty)
        reopened.delete(id)
        assertEquals(listOf("picked.jpg"), removedImages)
    }

    @Test
    fun `save 会给没登记过的会话补一条索引`() {
        val s = store()
        s.save("manual_id-1", StoredConversation(), "补登记")

        assertEquals("manual_id-1", s.list().single().id)
        assertEquals("补登记", s.list().single().title)
        assertEquals(StoredConversation(), s.load("manual_id-1"))
    }

    @Test
    fun `老会话的文件缺新字段也读得回来`() {
        val s = store()
        dir().mkdirs()
        // 老版本写出来的形状：没有 images、没有 contextExhausted、没有 widgets
        File(dir(), "convo_old.json").writeText(
            """{"messages":[{"role":"user","content":"你好"}],"llmHistory":"[]"}"""
        )

        val convo = assertNotNull(s.load("old"))
        assertEquals("你好", convo.messages.single().content)
        assertNull(convo.messages.single().images)
        assertNull(convo.lastTotalTokens)
        assertFalse(convo.contextExhausted)
        assertEquals("[]", convo.llmHistory)
    }

    @Test
    fun `读不到的会话返回 null 而不是抛`() {
        assertNull(store().load("missing_id"))
        dir().mkdirs()
        File(dir(), "convo_broken_id.json").writeText("{不是 JSON")
        assertNull(store().load("broken_id"))
    }

    @Test
    fun `删会话会把索引条目与内容文件一起删掉`() {
        val s = store()
        val keep = s.create()
        val drop = s.create()

        s.delete(drop.id)

        assertEquals(listOf(keep.id), s.list().map { it.id })
        assertFalse(File(dir(), "convo_${drop.id}.json").exists())
        assertNull(s.load(drop.id))
    }

    @Test
    fun boundSessionKeepsTheOriginalDirectoryEvenDuringAnAccountChange() {
        val dynamic = store()
        AccountContext.activeAccountId = "123"
        val bound = dynamic.forCurrentAccount()
        val id = "shared-id"
        bound.save(id, StoredConversation(messages = listOf(StoredMessage("user", "first"))), "first")
        AccountContext.activeAccountId = "456"
        assertNull(dynamic.load(id))
        dynamic.save(id, StoredConversation(messages = listOf(StoredMessage("user", "second"))), "second")
        bound.rename(id, "queued")
        assertEquals("second", dynamic.list().single().title)
        assertEquals("second", dynamic.load(id)?.messages?.single()?.content)
        AccountContext.activeAccountId = "123"
        assertEquals("queued", dynamic.list().single().title)
        assertEquals("first", dynamic.load(id)?.messages?.single()?.content)
    }

    @Test
    fun `切账号即换目录，两个账号的会话互相看不见`() {
        val s = store()
        AccountContext.activeAccountId = null
        val mine = s.create()

        AccountContext.activeAccountId = "2210000001"
        assertEquals(emptyList(), s.list(), "另一个账号不该看到默认空间的会话")
        val theirs = s.create()
        assertTrue(File(root, "agent_sessions_2210000001/convo_${theirs.id}.json").exists())
        assertEquals(listOf(theirs.id), s.list().map { it.id })

        AccountContext.activeAccountId = null
        assertEquals(listOf(mine.id), s.list().map { it.id })
        assertFalse(File(root, "agent_sessions_2210000001/convo_${mine.id}.json").exists())
    }

    @Test
    fun `非法会话 id 被拒绝，不能读写或删除目录外文件`() {
        val s = store()
        val outside = File(root, "victim.json").apply { writeText("keep") }
        val badIds = listOf(
            "",
            ".",
            "..",
            "../victim",
            "a/b",
            "a\\b",
            "id\u0000evil",
            "中文id",
        )
        badIds.forEach { badId ->
            assertFalse(AgentSessionStore.isValidSessionId(badId), "应判定为非法 id：$badId")
            assertNull(s.load(badId), "非法 id 读取应返回 null：$badId")
            assertFailsWith<IllegalArgumentException>("非法 id 保存应抛异常：$badId") {
                s.save(badId, StoredConversation(), "坏会话")
            }
            s.delete(badId)
        }
        assertTrue(outside.exists())
        assertEquals("keep", outside.readText())
    }

    @Test
    fun `delete 只删除图片目录内的附件图，绝不删除图片目录外的文件`() {
        val extraImgDir = File(root, "desktop_cache_images").apply { mkdirs() }
        val s = AgentSessionStore(rootDirOf = { root }, extraImageDirsOf = { listOf(extraImgDir) })
        val session = s.create()

        val defaultImgDir = File(root, "agent_images" + AccountContext.safeSuffix()).apply { mkdirs() }
        val validImg1 = File(defaultImgDir, "ok1.jpg").apply { writeText("img1") }
        val validImg2 = File(extraImgDir, "ok2.png").apply { writeText("img2") }

        val outsideFile = File(root, "secret.txt").apply { writeText("secret") }
        val siblingPrefixDir = File(root, "agent_images" + AccountContext.safeSuffix() + "_other").apply { mkdirs() }
        val siblingPrefixFile = File(siblingPrefixDir, "keep.jpg").apply { writeText("keep") }
        val escapedViaDotDot = File(defaultImgDir, "../secret.txt")

        s.save(
            session.id,
            StoredConversation(
                messages = listOf(
                    StoredMessage(
                        role = "user",
                        content = "带图消息",
                        images = listOf(
                            validImg1.absolutePath,
                            validImg2.absolutePath,
                            outsideFile.absolutePath,
                            siblingPrefixFile.absolutePath,
                            escapedViaDotDot.path,
                        ),
                    )
                )
            ),
            "测试删图",
        )

        s.delete(session.id)

        assertFalse(validImg1.exists(), "图片目录内的合法附件应被删除")
        assertFalse(validImg2.exists(), "额外图片目录内的合法附件应被删除")
        assertTrue(outsideFile.exists(), "图片目录外的任意文件绝不能被删除")
        assertTrue(siblingPrefixFile.exists(), "同前缀兄弟目录里的文件绝不能被删除")
    }
}
