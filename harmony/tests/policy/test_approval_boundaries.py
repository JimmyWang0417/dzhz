"""H21b. New system capabilities need separate review, never a shell exception."""
import re
import unittest

from check_shell import ROOT


# Only concrete SDK imports and operations. A shared game, ordinary notification,
# file export or calendar update must not be treated as a deferred capability.
RESTRICTED = {
    'H05b': r'@ohos\.net\.http\b|@kit\.RemoteCommunicationKit\b|\bhttp\b[^}]*}\s*from\s*["\']@kit\.NetworkKit',
    'H08b': r'\b(?:relationalStore|sendableRelationalStore)\b',
    'H12b': r'\bbackgroundTaskManager\b|ohos\.permission\.KEEP_BACKGROUND_RUNNING\w*|["\']dataTransfer["\']',
    'H16c': r'\.\s*(?:deleteEvent|deleteEvents|deleteCalendar)\s*\(',
    'H17b': r'\breminderAgentManager\b|ohos\.permission\.PUBLISH_AGENT_REMINDER',
    'H17d': r'\.\s*setDoNotDisturb\w*\s*\(',
    'H18c': r'@kit\.LiveViewKit\b|@hms\.core\.liveview\.',
    'H19b': r'@ohos\.bluetooth\.ble\b|\bble\b[^}]*}\s*from\s*["\']@kit\.ConnectivityKit|ohos\.permission\.ACCESS_BLUETOOTH\b',
    'H19d': r'\bspeechRecognizer\b',
    'H19e': r'@kit\.NearLinkKit\b|@hms\.nearlink\.|ohos\.permission\.ACCESS_NEARLINK\b',
    'H20d': r'["\']?signingConfigs?["\']?\s*:',
}


def violations(text):
    code = re.sub(r'/\*.*?\*/|^\s*//[^\n]*', '', text, flags=re.S | re.M)
    return {item for item, pattern in RESTRICTED.items() if re.search(pattern, code)}


class ApprovalBoundaries(unittest.TestCase):
    def test_restricted_apis_are_not_hidden_by_exceptions(self):
        host = ROOT / 'host'
        main = host / 'entry/src/main'
        paths = [*main.rglob('*.ets'), main/'module.json5', host/'build-profile.json5',
                 host/'entry/build-profile.json5']
        for path in paths:
            with self.subTest(file=path.relative_to(host)):
                expected = {'H19b'} if path in (main/'ets/pages/BleGatt.ets', main/'module.json5') else set()
                if path in (main/'ets/pages/NearLink.ets', main/'module.json5'):
                    expected.add('H19e')
                if path in (main/'ets/pages/BackgroundTransfer.ets', main/'ets/pages/WebLocationLease.ets', main/'module.json5'):
                    expected.add('H12b')
                self.assertNotRegex(path.read_text(), r'\brequest\s*\.\s*agent\b')
                if path in (main/'ets/pages/PluginNotice.ets', main/'module.json5'):
                    expected.add('H17b')
                if path == main/'ets/pages/ScheduleNotice.ets':
                    expected = {'H18c'}
                if path == main/'ets/pages/OfflineSpeech.ets':
                    expected = {'H19d'}
                self.assertEqual(violations(path.read_text()), expected)

    def test_h08b_native_rdb_is_only_used_by_approved_bindings(self):
        src = ROOT / 'client/src'
        native = re.compile(r'OH_Rdb_|native_rdb_ndk|database/rdb/|com\.xjtu\.toolbox\.harmony\.rdb\b|\bReplayRdb\b')
        uses = {p.name for p in src.rglob('*')
                if p.suffix in ('.kt', '.def', '.c', '.h', '.cpp') and native.search(p.read_text())}
        self.assertEqual(uses, {'replayRdb.def', 'ReplayRdb.ohos.kt', 'ReplayDownloads.ohos.kt'})
        binding = (src / 'ohosMain/kotlin/ReplayDownloads.ohos.kt').read_text()
        self.assertIn('db = ReplayRdb(partition, scope.coroutineContext.job)', binding)
        self.assertIn('accounts.withIdentityLock(commit)', binding)
        self.assertIn('lmsReplayTaskActivity(it.videoUrl) == it.activityId', binding)
        self.assertNotIn('JsonDownloadTaskStore(', binding)

    def test_background_transfer_manifest_is_limited_to_entry_ability(self):
        import json
        main = ROOT / 'host/entry/src/main'
        module = json.loads((main/'module.json5').read_text())['module']
        permissions = [p for p in module['requestPermissions'] if 'KEEP_BACKGROUND_RUNNING' in p['name']]
        self.assertEqual(permissions, [{'name': 'ohos.permission.KEEP_BACKGROUND_RUNNING'}])
        modes = {a['name']: a['backgroundModes'] for a in module['abilities'] if 'backgroundModes' in a}
        self.assertEqual(modes, {'EntryAbility': ['dataTransfer', 'location']})
        self.assertNotIn('ohos.permission.LOCATION_IN_BACKGROUND', [p['name'] for p in module['requestPermissions']])
        location = (main/'ets/pages/WebLocationLease.ets').read_text()
        self.assertEqual(re.findall(r"startBackgroundRunning\(context, \['(\w+)'\]", location), ['location'])

    def test_ble_is_a_foreground_transport_only(self):
        import json
        main = ROOT / 'host/entry/src/main'
        permissions = json.loads((main/'module.json5').read_text())['module']['requestPermissions']
        bt = [p for p in permissions if 'BLUETOOTH' in p['name']]
        self.assertEqual([p['name'] for p in bt], ['ohos.permission.ACCESS_BLUETOOTH'])
        self.assertEqual(bt[0]['usedScene'], {'abilities': ['EntryAbility'], 'when': 'inuse'})
        binding = (main/'ets/pages/BleGatt.ets').read_text()
        native = (ROOT/'client/src/ohosMain/kotlin/BleGatt.ohos.kt').read_text()
        self.assertNotRegex(binding + native, r'GameKind|OnlineQrPayload|gomoku|xiangqi|6e6f740[12]|BleFraming')
        self.assertIn('this.gatt.stop()', (main/'ets/pages/Index.ets').read_text())

    def test_nearlink_is_a_foreground_transport_only(self):
        import json
        main = ROOT / 'host/entry/src/main'
        permissions = json.loads((main/'module.json5').read_text())['module']['requestPermissions']
        nl = [p for p in permissions if 'NEARLINK' in p['name']]
        self.assertEqual([p['name'] for p in nl], ['ohos.permission.ACCESS_NEARLINK'])
        self.assertEqual(nl[0]['usedScene'], {'abilities': ['EntryAbility'], 'when': 'inuse'})
        binding = (main/'ets/pages/NearLink.ets').read_text()
        native = (ROOT/'client/src/ohosMain/kotlin/NearLink.ohos.kt').read_text()
        self.assertNotRegex(binding + native, r'GameKind|OnlineQrPayload|gomoku|xiangqi|6e6f740[12]|BleFraming')
        self.assertIn('this.nearLink.stop()', (main/'ets/pages/Index.ets').read_text())

    def test_each_boundary_fails_independently(self):
        samples = {
            'H05b': "import { http as transport } from '@kit.NetworkKit'",
            'H08b': "import { relationalStore as db } from '@kit.ArkData'",
            'H12b': "backgroundTaskManager.startBackgroundRunning(context, ['dataTransfer'], destination)",
            'H16c': "calendar.deleteEvents(ids)",
            'H17b': 'reminderAgentManager.publishReminder(request)',
            'H17d': "notifications.setDoNotDisturbDate(date)",
            'H18c': "import { liveViewManager } from '@kit.LiveViewKit'",
            'H19b': '{"name": "ohos.permission.ACCESS_BLUETOOTH"}',
            'H19d': "import { speechRecognizer as asr } from '@kit.CoreSpeechKit'",
            'H19e': "import { manager } from '@kit.NearLinkKit'",
            'H20d': '{"signingConfigs": [{}]}',
        }
        self.assertEqual(set(samples), set(RESTRICTED))
        for item, sample in samples.items():
            with self.subTest(item=item):
                self.assertEqual(violations(sample), {item})

    def test_approved_neighbors_remain_available(self):
        self.assertFalse(violations("""
            import { connection } from '@kit.NetworkKit'
            import { preferences } from '@kit.ArkData'
            calendar.addEvent(event)
            calendar.updateEvent(event)
            notificationManager.publish(request)
            notificationManager.cancel(id)
            // No calendar.deleteEvent(id)
            fileOperation(context, 'exportFile', token, name)
        """))

    def test_community_credentials_stay_in_their_own_device_only_assets(self):
        common = ROOT.parent / 'shared/data/src/commonMain/kotlin/com/xjtu/toolbox/community'
        session = (common / 'SecureGithubSession.kt').read_text()
        self.assertIn('secureKeyValueStore(STORE_NAME)', session)
        self.assertNotRegex(session, r'\b(?:keyValueStore|println|print)\s*\(')
        for match in re.finditer(r'Log\.\w+\(([^)\n]*)\)', session):
            self.assertNotRegex(match.group(1), r'(?i)token|secret|credential')
        assets = (ROOT / 'client/src/ohosMain/kotlin/AssetStore.ohos.kt').read_text()
        self.assertIn('namespace = partition.prefix', assets)
        self.assertIn('partition.allows(key)', assets)
        self.assertIn('ASSET_ACCESSIBILITY_DEVICE_UNLOCKED', assets)
        self.assertIn('ASSET_SYNC_TYPE_NEVER', assets)
        self.assertIn('removeMatching(ASSET_TAG_DATA_LABEL_CRITICAL_1, namespaceBytes)', assets)
        self.assertIn('removeMatching(ASSET_TAG_DATA_LABEL_CRITICAL_2, assetName(group))', assets)
        self.assertNotRegex(assets, r'\b(?:keyValueStore|println|print|Log\.\w+)\s*\(')

    def test_platform_bindings_do_not_select_specific_plugins_or_browser_sessions(self):
        main = ROOT / 'host/entry/src/main'
        for folder, pattern in [(main / 'ets', '*.ets'), (ROOT / 'client/src', '*.kt')]:
            for path in folder.rglob(pattern):
                self.assertNotRegex(path.read_text(), r'(?i)top\.dzhz\.plugin\.|\bpomodoro\w*\b', str(path))
        shared = ROOT.parent / 'core/src/commonMain/kotlin/com/xjtu/toolbox/plugin'
        for path in shared.glob('*.kt'):
            # The upstream demo catalog includes a sample ID. Guard executable bindings.
            self.assertNotRegex(path.read_text(), r'(?i)top\.dzhz\.plugin\.pomodoro|\bpomodoro\w*\b|\bBundledPluginRelease\b|(?:id|pluginId)\s*==\s*"top\.dzhz\.plugin\.', str(path))
        host = (ROOT / 'client/src/ohosMain/kotlin/PluginHost.ohos.kt').read_text()
        self.assertIn('supportedApi = 0', host)
        self.assertNotIn('releaseForArchive', host)
        browser = (ROOT / 'client/src/ohosMain/kotlin/PhoneBrowser.kt').read_text()
        self.assertNotIn('officialBrowserCookies', browser)
        self.assertNotIn('mobileAccounts', browser)
        self.assertNotRegex((main / 'module.json5').read_text(),
                            r'ohos\.permission\.(?:ACCESS_NOTIFICATION_POLICY|GET_DONOTDISTURB_STATE)')
