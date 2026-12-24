#!/usr/bin/env python3
import unittest

from pr_preview import END, START, badge, pick_pull, upsert_section


class PrPreviewTest(unittest.TestCase):
    def test_section_is_appended_then_replaced_in_place(self):
        first = upsert_section("正文\n", "旧")
        self.assertEqual(first, f"正文\n\n{START}\n旧\n{END}\n")
        self.assertEqual(upsert_section(first + "后面补的", "新"), f"正文\n\n{START}\n新\n{END}\n后面补的")
        self.assertEqual(upsert_section(first, "旧"), first)

    def test_broken_or_empty_body(self):
        self.assertEqual(upsert_section("", "x"), f"{START}\nx\n{END}\n")
        broken = upsert_section(f"正文 {START} 没有结尾", "x")
        self.assertTrue(broken.endswith(f"{START}\nx\n{END}\n"))
        # 再更新一次也不能吃掉中间那段
        self.assertIn("没有结尾", upsert_section(broken, "y"))

    def test_badge_links_to_the_artifact(self):
        self.assertIn("(https://github.com/o/r/actions/runs/9/artifacts/7)", badge("o/r", 9, 7, "1a2b3c4" + "0" * 33))

    def test_pull_from_another_fork_is_not_picked(self):
        pulls = [{"number": 1, "head": {"repo": None}}, {"number": 2, "head": {"repo": {"full_name": "a/dzhz"}}}]
        self.assertEqual(pick_pull(pulls, "a/dzhz")["number"], 2)
        self.assertIsNone(pick_pull(pulls, "b/dzhz"))


if __name__ == "__main__":
    unittest.main()
