package com.xjtu.toolbox.officialservices

import com.xjtu.toolbox.error.SessionExpiredFailure
import com.xjtu.toolbox.schedule.OFFICIAL_DIRECTORY_INDEX
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class OfficialServicesDirectoryViewModelTest {
    private val dispatcher = StandardTestDispatcher()

    @Before fun setUp() {
        Dispatchers.setMain(dispatcher)
    }

    @After fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test fun emptyRefreshKeepsCachedDirectory() {
        val source = FakeSource().apply {
            cached = DIRECTORY
            response = { EMPTY_DIRECTORY }
        }
        val vm = OfficialServicesDirectoryViewModel(source, dispatcher)
        dispatcher.scheduler.runCurrent()

        assertEquals("目录", vm.categories?.single()?.name)
        assertEquals("刷新失败：学校返回的服务列表为空", vm.toast)
        assertNull(vm.error)
        assertEquals(listOf(1L), source.fetches)
        assertEquals(emptyList<Pair<String?, String>>(), source.writes)
        assertFalse(vm.refreshing)
    }

    @Test fun accountChangeDiscardsNetworkResponse() {
        val source = FakeSource().apply {
            response = {
                snapshot = OfficialServicesAccountSnapshot(2, "B", "_B")
                DIRECTORY
            }
        }
        val vm = OfficialServicesDirectoryViewModel(source, dispatcher)
        dispatcher.scheduler.runCurrent()

        assertEquals(listOf(1L), source.fetches)
        assertEquals(emptyList<Pair<String?, String>>(), source.writes)
        assertNull(vm.categories)
        assertNull(vm.error)
        assertFalse(vm.refreshing)
    }

    @Test fun cacheReadDuringAccountChangeCannotPublishOldDirectory() {
        val source = FakeSource().apply {
            cached = DIRECTORY
            onRead = { snapshot = OfficialServicesAccountSnapshot(2, "B", "_B") }
            response = { EMPTY_DIRECTORY }
        }
        val vm = OfficialServicesDirectoryViewModel(source, dispatcher)
        dispatcher.scheduler.runCurrent()

        assertEquals(listOf(2L), source.fetches)
        assertNull(vm.categories)
        assertNull(vm.toast)
        assertEquals("学校暂时没有返回任何服务，请稍后重试", vm.error)
    }

    @Test fun expiredWithoutCacheEmitsAuthEvent() = runTest(dispatcher) {
        val source = FakeSource().apply { response = { throw Expired() } }
        val vm = OfficialServicesDirectoryViewModel(source, dispatcher)
        assertEquals(Unit, vm.authExpired.first())
        assertEquals("登录已过期", vm.error)
        assertFalse(vm.refreshing)
    }

    /** 等登录态、开着详情时目录刷新完：使用次数变了仍是同一项，入口没了才作废。 */
    @Test fun refreshedDirectoryStillFindsTheEntryThatWasTapped() {
        fun directory(clicks: Int, url: String) =
            """{"code":0,"data":[{"label":"目录","services":[{"serviceName":"服务","serviceUrl":"$url","clickNum":$clicks}]}]}"""
        val url = "https://example.test/"
        val source = FakeSource().apply { response = { directory(1, url) } }
        val vm = OfficialServicesDirectoryViewModel(source, dispatcher)
        dispatcher.scheduler.runCurrent()
        val tapped = vm.categories!!.single().services.single()

        source.response = { directory(2, url) }
        vm.refresh()
        dispatcher.scheduler.runCurrent()
        val current = vm.current(tapped)
        assertEquals(2, current?.clicks)
        assertTrue(vm.canOpen(vm.categories, current!!))

        source.response = { directory(3, "https://example.test/moved") }
        vm.refresh()
        dispatcher.scheduler.runCurrent()
        assertNull(vm.current(tapped))

        source.snapshot = OfficialServicesAccountSnapshot(2, "B", "_B")
        assertNull(vm.current(current))
    }

    private class IndexStore : com.xjtu.toolbox.schedule.ScheduleCacheStore {
        var data: String? = null
        var fails = false
        override fun readJson(key: String, ttlMs: Long) = data
        override fun readJsonStale(key: String) = data
        override fun writeJson(key: String, json: String) {
            check(!fails)
            data = json
        }
        override fun dropJson(key: String) { data = null }
        override fun ageMsOfJson(key: String): Long? = null
    }

    private val store = IndexStore()
    private val index = OfficialServiceIndex(store) {
        java.security.MessageDigest.getInstance("SHA-256").digest(it.toByteArray()).toHexString()
    }

    @Test fun refreshedZoneKeepsBrowsingWithNewChildrenOnlyWhenUnambiguous() {
        val child = OfficialServiceEntry("private", "证明", "https://fixture.test/old")
        val zone = OfficialServiceEntry("zone", "办事专区", "", department = "教务", children = listOf(child))
        fun groups(vararg zones: OfficialServiceEntry) = listOf(OfficialServiceGroup("目录", zones.toList()))
        index.save(index.encode(groups(zone)))
        val cached = index.read()!!
        val old = cached.single().services.single()
        assertTrue(old.isOfflineEntry)
        assertFalse(old.needsRefresh)
        assertNull(index.resolveDetail(old, cached))
        val fresh = zone.copy(children = listOf(child.copy(name = "新版证明", url = "https://fixture.test/new")))
        assertEquals(fresh, index.resolveDetail(old, groups(fresh, fresh)))
        assertEquals(index.key(old), index.key(fresh))
        assertNull(index.resolveDetail(old, groups(zone, fresh)))
        assertNull(index.resolveDetail(old, groups(fresh.copy(department = "其他部门"))))
        assertNull(index.resolveDetail(old, groups(fresh.copy(id = "new"))))
        assertNull(index.resolveDetail(old, groups(fresh.copy(campusOnly = true))))
        assertNull(index.resolveDetail(zone, groups(fresh)))
        assertFalse(store.data!!.contains("fixture.test"))
    }

    @Test fun openingAndFavoritingRequireTheSameActivationEvenBeforeAReplacementArrives() {
        val source = FakeSource(index)
        val vm = OfficialServicesDirectoryViewModel(source, dispatcher)
        dispatcher.scheduler.runCurrent()
        val list = vm.categories!!
        val service = list.single().services.single()
        val saved = mutableListOf<String>()
        fun favorite() = vm.updateFavorite(list, service) { saved.add(index.key(it)) }
        assertTrue(vm.canOpen(list, service))
        assertTrue(favorite())
        source.snapshot = OfficialServicesAccountSnapshot(2, "B", "_B")
        assertNull(vm.categories)
        assertFalse(vm.canOpen(list, service))
        assertFalse(favorite())
        source.snapshot = OfficialServicesAccountSnapshot(3, "A", "_A")
        assertNull(vm.categories)
        assertFalse(vm.canOpen(list, service))
        assertFalse(favorite())
        assertEquals(listOf(index.key(service)), saved)
    }

    @Test fun refreshedDetailsMatchTheOriginalChildButNeverAuthorizeAnOldTap() {
        val entry = OfficialServiceEntry("original", "证明", "https://fixture.xjtu.edu.cn/", department = "教务", campusOnly = true)
        fun groups(vararg children: OfficialServiceEntry) = listOf(
            OfficialServiceGroup("目录", listOf(OfficialServiceEntry("parent", "专区", "", children = children.toList()))),
        )
        index.save(index.encode(groups(entry)))
        val old = index.read()!!
        val preview = old.single().services.single().children.single()
        assertNull(index.resolveDetail(preview, old))
        val updated = entry.copy(description = "新说明", clicks = 4)
        assertEquals(updated, index.resolveDetail(preview, groups(updated, updated)))
        assertNull(index.resolveDetail(preview, groups(updated, updated.copy(id = "duplicate"))))
        assertNull(index.resolveDetail(preview, groups(updated.copy(campusOnly = false))))
        assertNull(index.resolveDetail(preview, groups(updated.copy(department = "其他部门"))))
        assertNull(index.resolveDetail(preview, groups(updated.copy(url = entry.url + "changed"))))
        assertNull(index.resolveDetail(entry, groups(updated)))
    }

    @Test fun explicitOpenRequiresTheExactPreviewAndRefreshAndOwner() {
        val source = FakeSource(index)
        OfficialServicesDirectoryViewModel(source, dispatcher)
        dispatcher.scheduler.runCurrent()
        source.response = { EMPTY_DIRECTORY }
        val vm = OfficialServicesDirectoryViewModel(source, dispatcher)
        dispatcher.scheduler.runCurrent()
        val old = vm.categories!!
        val preview = old.single().services.single()
        source.response = { DIRECTORY }
        vm.refresh()
        val request = requireNotNull(vm.refreshForOpen(old, preview))
        assertFalse(vm.matchesRefresh(request, preview))
        dispatcher.scheduler.runCurrent()
        assertEquals(3, source.fetches.size) // join the in-flight request
        val live = vm.categories!!
        assertTrue(vm.matchesRefresh(request, preview))
        assertTrue(vm.canOpen(live, index.resolveDetail(preview, live)!!))
        assertFalse(vm.matchesRefresh(null, preview))
        assertFalse(vm.matchesRefresh(request, preview.copy()))
        assertNull(vm.refreshForOpen(old, preview))
        source.snapshot = OfficialServicesAccountSnapshot(3, "A", "_A")
        assertFalse(vm.matchesRefresh(request, preview))
        assertNull(vm.categories)
    }

    @Test fun failedRefreshCannotOpenOnADeferredRetry() {
        val source = FakeSource(index)
        OfficialServicesDirectoryViewModel(source, dispatcher)
        dispatcher.scheduler.runCurrent()
        source.response = { error("offline") }
        val vm = OfficialServicesDirectoryViewModel(source, dispatcher)
        dispatcher.scheduler.runCurrent()
        val old = vm.categories!!
        val preview = old.single().services.single()
        val request = requireNotNull(vm.refreshForOpen(old, preview))
        dispatcher.scheduler.runCurrent()
        assertFalse(vm.matchesRefresh(request, preview))
        source.response = { DIRECTORY }
        vm.refresh()
        dispatcher.scheduler.runCurrent()
        assertFalse(vm.matchesRefresh(request, preview))
        assertTrue(index.resolveDetail(preview, vm.categories!!) != null)
    }

    @Test fun offlineDetailsCanBeRefreshedWithoutReusingTheOldSelectionForNavigation() {
        val source = FakeSource(index)
        OfficialServicesDirectoryViewModel(source, dispatcher)
        dispatcher.scheduler.runCurrent()
        source.response = { EMPTY_DIRECTORY }
        val vm = OfficialServicesDirectoryViewModel(source, dispatcher)
        dispatcher.scheduler.runCurrent()
        val old = vm.categories!!
        val preview = old.single().services.single()
        assertTrue(preview.needsRefresh)
        assertTrue(vm.updateFavorite(old, preview) { it.url.isEmpty() })
        source.response = { DIRECTORY }
        vm.refresh()
        dispatcher.scheduler.runCurrent()
        val live = vm.categories!!
        val fresh = index.resolveDetail(preview, live)!!
        assertFalse(vm.updateFavorite(old, preview) { error("stale favorite") })
        assertFalse(vm.canOpen(old, fresh))
        assertFalse(vm.canOpen(live, preview))
        assertTrue(vm.canOpen(live, fresh))
    }

    @Test fun offlineIndexKeepsSearchAndFavoritesWithoutRestoringNavigation() {
        val url = "https://example.test/?token=private"
        val child = OfficialServiceEntry("private-id", "服务", url, "private-icon", "教务", "private-details", "private-contact")
        val zone = OfficialServiceEntry("private-zone", "专区", "", children = listOf(child))
        index.save(index.encode(listOf(OfficialServiceGroup("分类", listOf(zone)))))
        assertFalse(store.data!!.contains("private"))
        assertFalse(store.data!!.contains("https"))
        val cached = index.read()!!.single().services.single()
        assertEquals(index.key(zone), index.key(cached))
        assertNull(cached.openIssue({ error("zone") }, { error("zone") }))
        val leaf = cached.children.single()
        assertTrue(leaf.openIssue({ error("offline") }, { error("offline") })!!.contains("离线目录"))
        assertEquals(listOf("服务", "教务"), leaf.searchFields)
        assertEquals(true, leaf.needsRefresh)
        assertEquals(index.key(child), index.key(leaf))
        val old = index.migrateKey("服务|" + url)
        assertEquals(old, index.key(leaf))
        assertEquals(old, index.migrateKey(old))
    }

    @Test fun groupedSessionPreviewKeepsChildDetailsWithoutPersistingThem() {
        val owner = OfficialServicesAccountSnapshot(1, "A", "_A")
        val otherActivation = owner.copy(epoch = 2)
        val child = OfficialServiceEntry("child", "证明", "https://fixture.test/?token=sample",
            description = "请携带 2 份材料", contact = "13800000000")
        val omitted = child.copy(name = "无效入口 https://fixture.test/")
        val second = child.copy(id = "second", name = "咨询", description = "校内咨询", contact = "029-82660001")
        val zone = OfficialServiceEntry("zone", "专区", "", description = "专区详情", children = listOf(omitted, child, second))
        index.publish(index.prepare(owner, listOf(OfficialServiceGroup("分类", listOf(zone)))))

        fun children(snapshot: OfficialServicesAccountSnapshot?) = index.read(snapshot)!!.single().services.single().children
        val same = children(owner)
        assertEquals(listOf(child.name, second.name), same.map { it.name })
        assertEquals(listOf(child.description, second.description), same.map { it.description })
        assertEquals(listOf(child.contact, second.contact), same.map { it.contact })
        assertTrue(same.all { it.needsRefresh })
        for (snapshot in listOf(null, otherActivation)) {
            assertEquals(listOf("", second.description), children(snapshot).map { it.description })
            assertEquals(listOf("", second.contact), children(snapshot).map { it.contact })
        }
        for (value in listOf("13800000000", "2 份", "fixture.test", "token=sample")) {
            assertFalse(store.data!!.contains(value))
        }

        store.dropJson(OFFICIAL_DIRECTORY_INDEX)
        assertNull(index.read(owner))
    }

    @Test fun offlineWarningsRememberOnlyThePreviousEntryKindAndNeverAuthorizeOpening() {
        val owner = OfficialServicesAccountSnapshot(1, "A", "_A")
        val bridge = OfficialServiceEntry("private-id", "报修",
            "https://ywtb.xjtu.edu.cn/dataService/H5/wechart/index.html?ticket=secret")
        val redirect = OfficialServiceEntry("other-id", "咨询",
            "https://fixture.test/?redirect_uri=http%3A%2F%2Fother.test%2F%3Ftoken%3Dsecret")
        val zone = OfficialServiceEntry("zone", "办事专区", "", children = listOf(redirect))
        val live = listOf(OfficialServiceGroup("分类", listOf(bridge, zone)))
        index.publish(index.prepare(owner, live))
        val disk = requireNotNull(store.data)
        for (value in listOf("xjtu.edu.cn", "fixture.test", "other.test", "ticket", "secret", "redirect_uri", "private-id")) {
            assertFalse(disk.contains(value))
        }
        for (rows in listOf(index.read(owner)!!, index.read()!!)) {
            val cached = rows.single().services
            val child = cached.last().children.single()
            fun warning(entry: OfficialServiceEntry): String {
                assertTrue(entry.needsRefresh)
                assertEquals("", entry.url)
                assertNull(index.resolveDetail(entry, rows))
                return requireNotNull(entry.openIssue({ error("offline") }, { error("offline") }))
            }
            assertTrue(warning(cached.first()).contains("微信小程序"))
            assertTrue(warning(child).contains("明文"))
            val refreshed = requireNotNull(index.resolveDetail(child, live))
            assertNull(refreshed.offlineHint)
            assertNull(refreshed.openIssue({ it == "other.test" }, ::parseOfficialServiceUrl))
            assertTrue(refreshed.openIssue({ false }, ::parseOfficialServiceUrl)!!.contains("明文"))
            assertNull(index.resolveDetail(child, listOf(OfficialServiceGroup("分类",
                listOf(redirect, redirect.copy(id = "duplicate"))))))
        }
        store.data = disk.replace("WECHAT", "unknown")
        val unknown = index.read()!!.single().services.first()
        assertNull(unknown.offlineHint)
        assertTrue(unknown.openIssue({ false }, ::parseOfficialServiceUrl)!!.contains("刷新"))
    }

    @Test fun offlineDetailsSurviveFailedRefreshWithoutAuthorizingNavigation() {
        val raw = """
            {"code":0,"data":[{"label":"目录","services":[{
                "serviceName":"服务","serviceUrl":"https://example.test/?ticket=secret",
                "serviceDesc":"本流程仅适用于异地户籍申请护照。","contactInformation":"82660001/029-82660002"
            }]}]}
        """.trimIndent()
        val source = FakeSource(index).apply { response = { raw } }
        val live = OfficialServicesDirectoryViewModel(source, dispatcher)
        dispatcher.scheduler.runCurrent()
        val original = live.categories!!.single().services.single()
        assertFalse(store.data!!.contains("secret"))
        source.response = { error("offline") }
        val offline = OfficialServicesDirectoryViewModel(source, dispatcher)
        dispatcher.scheduler.runCurrent()
        val leaf = offline.categories!!.single().services.single()
        assertEquals("本流程仅适用于异地户籍申请护照。", leaf.description)
        assertEquals("82660001/029-82660002", leaf.contact)
        assertEquals(index.key(original), index.key(leaf))
        assertNull(original.openIssue({ false }, ::parseOfficialServiceUrl))
        assertTrue(leaf.openIssue({ error("offline") }, { error("offline") })!!.contains("刷新"))
        assertTrue(leaf.needsRefresh)
        assertFalse(offline.canOpen(offline.categories, leaf))
        assertFalse(offline.canOpen(offline.categories, original))
    }

    @Test fun sessionDetailsSurviveReopeningWithoutRestoringTheTargetOrPersistingFreeText() {
        val source = FakeSource(index).apply {
            response = { DIRECTORY.replace("\"serviceName\"", """
                "serviceDesc":"请携带 2 份材料","contactInformation":"13800000000",
                "iconUrl":"https://example.test/icon","serviceName"
            """.trimIndent()) }
        }
        fun reopen(): OfficialServicesDirectoryViewModel {
            val vm = OfficialServicesDirectoryViewModel(source, dispatcher)
            dispatcher.scheduler.runCurrent()
            return vm
        }
        reopen()
        val disk = requireNotNull(store.data)
        assertFalse(disk.contains("材料") || disk.contains("13800000000") || disk.contains("example.test"))
        source.response = { error("offline") }
        val reopened = reopen()
        val item = reopened.categories!!.single().services.single()
        assertEquals("请携带 2 份材料", item.description)
        assertEquals("13800000000", item.contact)
        assertEquals("", item.url)
        assertNull(item.icon)
        assertFalse(reopened.canOpen(reopened.categories, item))
        assertEquals("", index.read()!!.single().services.single().contact)
        source.snapshot = source.snapshot.copy(epoch = 2)
        assertEquals("", reopen().categories!!.single().services.single().description)
        source.snapshot = source.snapshot.copy(epoch = 1)
        store.data = null
        assertNull(reopen().categories)
    }

    @Test fun failedIndexWriteCannotReuseEarlierPrivateDetails() {
        val source = FakeSource(index)
        fun load(): OfficialServiceEntry {
            val vm = OfficialServicesDirectoryViewModel(source, dispatcher)
            dispatcher.scheduler.runCurrent()
            return vm.categories!!.single().services.single()
        }
        source.response = { DIRECTORY.replace("\"serviceName\"", "\"contactInformation\":\"13800000000\",\"serviceName\"") }
        assertEquals("13800000000", load().contact)
        store.fails = true
        source.response = { DIRECTORY }
        assertEquals("", load().contact)
        source.response = { error("offline") }
        assertEquals("", load().contact)
    }

    @Test fun malformedLabelsDoNotPoisonOtherOfflineDetailsOrShiftTheirOwners() {
        val owner = OfficialServicesAccountSnapshot(1, "A", "_A")
        val good = OfficialServiceEntry("id", "证明", "https://fixture.test/path", description = "材料 2 份",
            contact = "咨询电话：（029）8266-0001、029 82660002")
        val bad = good.copy(name = "入口 https://fixture.test/?ticket=secret", description = "其他说明")
        val badDept = bad.copy(name = "其他", department = "//fixture.test/")
        val zone = OfficialServiceEntry("zone", "专区", "", children = listOf(bad, good))
        val groups = listOf(
            OfficialServiceGroup(bad.name, listOf(bad)),
            OfficialServiceGroup("服务", listOf(bad, badDept, zone.copy(children = listOf(bad)), good, zone)),
        )
        index.publish(index.prepare(owner, groups))
        val current = index.read(owner)!!.single().services
        assertEquals(listOf("证明", "专区"), current.map { it.name })
        assertEquals(good.description, current.first().description)
        val restarted = index.read()!!.single().services
        assertEquals(good.contact, restarted.first().contact)
        assertEquals("", restarted.first().description)
        assertEquals("证明", restarted.last().children.single().name)
        assertTrue(restarted.all { it.isOfflineEntry })
        assertFalse(store.data!!.contains("fixture.test") || store.data!!.contains("secret"))
        assertNull(index.resolveDetail(restarted.last(), groups)) // 同名同 ID 的两个线上专区仍然有歧义
        assertEquals(zone, index.resolveDetail(restarted.last(), listOf(OfficialServiceGroup("目录", listOf(zone)))))
        index.publish(index.prepare(owner, listOf(OfficialServiceGroup("目录", listOf(bad)))))
        assertTrue(index.read(owner)!!.isEmpty())
        assertTrue(index.read()!!.isEmpty())
    }

    @Test fun queryFragmentsAndEncodedAddressesAreNotDirectoryLabels() {
        val valid = OfficialServiceEntry("id", "教务大厅（A/B）", "https://fixture.test", department = "一站式服务")
        for (unsafe in listOf("?ticket=ST-secret", "%2F%2Fexample.test", "token=secret", "example.test", "//example")) {
            val rows = listOf(OfficialServiceGroup(unsafe, listOf(valid)), OfficialServiceGroup("目录",
                listOf(valid.copy(name = unsafe), valid.copy(department = unsafe), valid)))
            val encoded = index.encode(rows)
            assertFalse(encoded.contains(unsafe))
            index.save(encoded)
            assertEquals(valid.name, index.read()!!.single().services.single().name)
            store.data = encoded.replace(valid.department, unsafe)
            assertTrue(index.read()!!.isEmpty())
        }
    }

    @Test fun groupedLandlinesRemainDialableAfterRestartWithoutJoiningTwoNumbers() {
        for (contact in listOf(
            "咨询电话：（029）8266-0001、029 82660002",
            "办公电话：(029) - 8266 0001\n029-82660002",
            "电话：　8266　0001",
        )) {
            val entry = OfficialServiceEntry("id", "服务", "https://example.test/", contact = contact)
            index.save(index.encode(listOf(OfficialServiceGroup("分类", listOf(entry)))))
            val cached = index.read()!!.single().services.single()
            assertEquals(contact, cached.contact)
            assertEquals("02982660001", firstDialableTel(cached.contact))
        }
        assertEquals("（029）82660001、029-82660002", "（029）82660001、82660002".displayDirectoryContact())
        assertNull("029-82660001\n13800000000".directoryLandlines())
        assertNull("82660001\n地址：https://example.test".directoryLandlines())
        assertEquals("13800000000", firstDialableTel("138 0000 0000"))
    }

    @Test fun offlineDetailsRejectEmbeddedLinksCredentialsAndArbitraryContacts() {
        val unsafe = listOf(
            "申请入口：https://example.test/?ticket=secret", "//example.test/path", "ticket=ST-secret",
            "令牌：123456789", "%2F%2Fexample.test", "82660001/访问链接", "13800000000",
        )
        for (value in unsafe) {
            val entry = OfficialServiceEntry("id", "服务", "https://example.test/", description = value, contact = value)
            index.save(index.encode(listOf(OfficialServiceGroup("分类", listOf(entry)))))
            assertFalse(store.data!!.contains(value))
            val cached = index.read()!!.single().services.single()
            assertEquals("", cached.description)
            assertEquals("", cached.contact)
        }
    }

    @Test fun previousOfflineRowsStillLoadAndUnsafeCachedDetailsAreIgnored() {
        val previous = """
            [{"name":"目录","entries":[{
                "key":"v1:${"a".repeat(64)}","name":"服务","department":"教务","clicks":1,
                "campusOnly":false,"children":[]
            }]}]
        """.trimIndent()
        store.data = previous
        val entry = index.read()!!.single().services.single()
        assertEquals("", entry.description)
        assertEquals("", entry.contact)
        assertTrue(entry.needsRefresh)
        store.data = previous.replace(
            "\"clicks\":1",
            """"clicks":1,"description":"https://example.test/","contact":"82660001?ticket=secret"""",
        )
        assertEquals(entry, index.read()!!.single().services.single())
    }

    @Test fun offlineIndexSurvivesRestartAndFailedRefreshButNeverSuppliesUrl() {
        val source = FakeSource(index).apply { cached = DIRECTORY }
        val first = OfficialServicesDirectoryViewModel(source, dispatcher)
        dispatcher.scheduler.runCurrent()
        assertEquals("https://example.test/", first.categories!!.single().services.single().url)
        assertEquals(0, source.writes.size)
        source.response = { EMPTY_DIRECTORY }
        val second = OfficialServicesDirectoryViewModel(source, dispatcher)
        dispatcher.scheduler.runCurrent()
        val leaf = second.categories!!.single().services.single()
        assertEquals("", leaf.url)
        assertFalse(second.canOpen(second.categories, leaf))
        source.response = { DIRECTORY }
        second.refresh()
        dispatcher.scheduler.runCurrent()
        assertEquals(first.categories, second.categories)
    }

    @Test fun replacingDirectoryInvalidatesPendingNavigationEvenIfTargetStillExists() {
        val source = FakeSource(index)
        val vm = OfficialServicesDirectoryViewModel(source, dispatcher)
        dispatcher.scheduler.runCurrent()
        val before = vm.categories!!
        val leaf = before.single().services.single()
        assertEquals(true, vm.canOpen(before, leaf))
        source.response = { DIRECTORY.replace("目录", "新目录") }
        vm.refresh()
        dispatcher.scheduler.runCurrent()
        assertFalse(vm.canOpen(before, leaf))
        assertFalse(vm.canOpen(vm.categories, leaf.copy(url = "https://old.invalid/")))
        assertEquals(true, vm.canOpen(vm.categories, vm.categories!!.single().services.single()))
    }

    @Test fun staleRefreshCannotReplaceIndexAndCacheFailureDoesNotHideLiveData() {
        store.data = "invalid"
        val stale = FakeSource(index).apply {
            response = {
                snapshot = OfficialServicesAccountSnapshot(2, "B", "_B")
                DIRECTORY
            }
        }
        OfficialServicesDirectoryViewModel(stale, dispatcher)
        dispatcher.scheduler.runCurrent()
        assertEquals("invalid", store.data)
        store.fails = true
        val current = OfficialServicesDirectoryViewModel(FakeSource(index), dispatcher)
        dispatcher.scheduler.runCurrent()
        assertEquals("目录", current.categories?.single()?.name)
        assertNull(current.error)
    }

    private class FakeSource(override val offlineIndex: OfficialServiceIndex? = null) : OfficialServicesSource {
        var snapshot = OfficialServicesAccountSnapshot(1, "A", "_A")
        var cached: String? = null
        var onRead: () -> Unit = {}
        var response: () -> String = { DIRECTORY }
        val fetches = mutableListOf<Long>()
        val writes = mutableListOf<Pair<String?, String>>()

        override fun accountSnapshot() = snapshot

        override fun readCache(accountId: String?): String? {
            onRead()
            return cached
        }

        override fun writeCache(accountId: String?, raw: String) {
            writes += accountId to raw
        }

        override suspend fun fetchRaw(accountEpoch: Long): String {
            fetches += accountEpoch
            return response()
        }

        override fun <T> withAccountLock(block: () -> T): T = block()
    }

    private class Expired : RuntimeException("登录已过期"), SessionExpiredFailure

    private companion object {
        const val DIRECTORY =
            """{"code":0,"data":[{"label":"目录","services":[{"serviceName":"服务","serviceUrl":"https://example.test/"}]}]}"""
        const val EMPTY_DIRECTORY = """{"code":0,"data":[]}"""
    }
}
