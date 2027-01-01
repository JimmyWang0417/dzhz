import unittest

from pr_gate_changes import APP, REPO_ROOT, WEB, Module, Plan, included_modules, load_modules, make_plan, read_module, with_dependents

# 一条依赖链加一个旁支：app、web 依赖 core，core 依赖 lib；tool 不依赖谁，但打包时要读 app 的 assets
MODULES = {
    APP: Module("app", frozenset({":core"})),
    WEB: Module("web", frozenset({":core"})),
    ":core": Module("core", frozenset({":shared:lib"}), ":core:jvmTest", ios=True),
    ":shared:lib": Module("shared/lib", jvm_test=":shared:lib:jvmTest", ios=True),
    ":tool": Module("tool", jvm_test=":tool:test", reads=frozenset({"app/assets", "app/build.gradle.kts"})),
    ":ios": Module("ios", frozenset({":core"}), ios=True),
}
FULL = make_plan([], MODULES, full=True)


def plan(*files: str) -> Plan:
    return make_plan(files, MODULES)


class PlanTest(unittest.TestCase):
    def assertPlan(self, actual: Plan, *, guard=True, app=False, wasm=False, ios=False, jvm=()):
        self.assertEqual(
            (actual.guard, actual.app, actual.wasm, actual.ios, actual.jvm_tasks), (guard, app, wasm, ios, tuple(jvm)), actual.reason,
        )

    def assertFull(self, actual: Plan):
        self.assertPlan(actual, app=True, wasm=True, ios=True, jvm=(":core:jvmTest", ":shared:lib:jvmTest", ":tool:test"))

    def test_change_reaches_every_dependent(self):
        self.assertPlan(plan("core/src/A.kt"), app=True, wasm=True, ios=True, jvm=[":core:jvmTest"])
        self.assertPlan(plan("shared/lib/src/A.kt"), app=True, wasm=True, ios=True, jvm=[":core:jvmTest", ":shared:lib:jvmTest"])
        self.assertPlan(plan("tool/src/A.kt", "app/src/B.kt"), app=True, jvm=[":tool:test"])

    def test_change_reaches_modules_that_read_the_file(self):
        self.assertPlan(plan("app/assets/game.js"), app=True, jvm=[":tool:test"])
        self.assertPlan(plan("app/build.gradle.kts"), app=True, jvm=[":tool:test"])
        self.assertPlan(plan("app/assets.kt"), app=True)

    def test_leaf_modules_still_run_the_guard(self):
        self.assertPlan(plan("app/src/A.kt"), app=True)
        self.assertPlan(plan("web/src/A.kt"), wasm=True)
        self.assertPlan(plan("ios/src/A.kt"), ios=True)
        self.assertPlan(plan("guard/src/test/A.kt"))

    def test_harmony_build_is_independent_but_sources_still_run_guard(self):
        workflow = ".github/workflows/harmonyos.yml"
        self.assertPlan(plan(workflow, "harmony/README.md"), guard=False)
        for path in ("harmony/client/src/ohosMain/kotlin/Host.kt", "harmony/client/src/commonMain/resources/guide.md",
                     "harmony/host/entry/src/main/ets/pages/Index.ets", "harmony/tests/build.gradle.kts"):
            with self.subTest(path):
                self.assertPlan(plan(workflow, path))
        self.assertFull(make_plan(["harmony/client/build.gradle.kts"], MODULES, full=True))

    def test_harmony_does_not_mask_other_platforms_or_shared_dependencies(self):
        host = "harmony/client/src/ohosMain/kotlin/Host.kt"
        self.assertPlan(plan(host, "app/src/A.kt"), app=True)
        self.assertPlan(plan(host, "core/src/A.kt"), app=True, wasm=True, ios=True, jvm=[":core:jvmTest"])
        self.assertFull(plan(host, "thirdparty/compose-dzhz-ui"))
        self.assertFull(plan("harmony-tools/build.sh"))
        modules = MODULES | {":reader": Module("reader", jvm_test=":reader:test", reads=frozenset({"harmony/client/src"}))}
        self.assertPlan(make_plan([host], modules), jvm=[":reader:test"])

    def test_documents_and_bots_run_nothing(self):
        for path in ("README.md", "core/README.md", "docs/a.png", "crowdin.yml", "iosApp/project.yml", ".github/scripts/r2_publish.py",
                     ".github/ISSUE_TEMPLATE/bug.yml", ".github/workflows/codeql.yml", ".github/workflows/ios.yml"):
            with self.subTest(path):
                self.assertPlan(plan(path), guard=False)
        self.assertPlan(plan("README.md", "app/src/A.kt"), app=True)

    def test_paths_outside_modules_run_everything(self):
        for path in ("build.gradle.kts", "gradle/libs.versions.toml", "build-logic/src/A.kt", "thirdparty/compose-dzhz-ui", "core.kt",
                     "shared/build.gradle.kts", ".github/workflows/pr-gate.yml", ".github/scripts/pr_gate_changes.py"):
            with self.subTest(path):
                self.assertFull(plan(path, "app/src/A.kt"))
        self.assertFull(FULL)

    def test_bundled_markdown_is_content(self):
        self.assertPlan(plan("tool/src/commonMain/resources/guide.md"), jvm=[":tool:test"])

    def test_outputs(self):
        self.assertEqual(
            FULL.outputs(),
            {"guard": "true", "app": "true", "jvm": "true", "wasm": "true", "ios": "true", "jvm_tasks": ":core:jvmTest :shared:lib:jvmTest :tool:test"},
        )
        self.assertEqual(plan("app/src/A.kt").outputs()["jvm"], "false")


class ReadModuleTest(unittest.TestCase):
    def test_one_include_can_declare_several_modules(self):
        settings = 'includeBuild("build-logic")\ninclude(":a")\ninclude(\n    ":b:c",\n    ":d",\n)\n'
        self.assertEqual(included_modules(settings), [":a", ":b:c", ":d"])

    def test_dependencies_and_test_task(self):
        script = """
            plugins { id("toolbox.kmp.library") } // project(":commented")
            dependencies { api(project(":a")); testImplementation(project(path = ":b:c")) }
            tasks.copy { from(rootProject.file("app/assets")) }
        """
        self.assertEqual(
            read_module(":x", "x", script),
            Module("x", frozenset({":a", ":b:c"}), ":x:jvmTest", frozenset({"app/assets"}), ios=True),
        )
        self.assertEqual(read_module(":y", "y", "plugins { alias(libs.plugins.kotlin.jvm) }").jvm_test, ":y:test")
        self.assertIsNone(read_module(":z", "z", "plugins { alias(libs.plugins.android.library) }").jvm_test)


class RepositoryTest(unittest.TestCase):
    """拿真实的构建脚本读一遍，写法变了、读不出来时在这里报。"""

    modules = load_modules(REPO_ROOT)

    def test_dependencies_point_to_known_modules(self):
        for name, module in self.modules.items():
            with self.subTest(name):
                self.assertLessEqual({d for d in module.dependencies if not d.startswith(":thirdparty")}, self.modules.keys())

    def test_modules_with_jvm_tests_have_a_task(self):
        for name, module in self.modules.items():
            sources = REPO_ROOT / module.path / "src"
            with self.subTest(name):
                if name not in (APP, WEB) and any((sources / test).is_dir() for test in ("jvmTest", "test")):
                    self.assertIsNotNone(module.jvm_test)

    def test_modules_with_ios_sources_are_compiled_for_ios(self):
        for name, module in self.modules.items():
            with self.subTest(name):
                if (REPO_ROOT / module.path / "src/iosMain").is_dir():
                    self.assertTrue(module.ios)

    def test_files_read_across_modules_exist(self):
        for name, module in self.modules.items():
            for path in module.reads:
                with self.subTest(name, path=path):
                    # 根目录下的 .properties、.jks 是本机配置，不进仓库
                    self.assertTrue((REPO_ROOT / path).exists() or "/" not in path)

    def test_known_chains(self):
        """手写名单时漏过的几条。"""
        self.assertIn(":feature:agent-rive", with_dependents({":feature:agent"}, self.modules))
        merge = make_plan(["app/src/main/assets/games/merge/index.js"], self.modules)
        self.assertTrue(merge.wasm)
        self.assertIn(":feature:game:jvmTest", merge.jvm_tasks)
        self.assertIn(":shared:model:jvmTest", make_plan(["plugin/api/src/main/java/A.kt"], self.modules).jvm_tasks)


if __name__ == "__main__":
    unittest.main()
