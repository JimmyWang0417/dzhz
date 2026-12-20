"""Run with python3 .github/scripts/test_toissue_preflight.py (requires PyYAML)."""
import json
import os
import subprocess
import tempfile
import unittest
from pathlib import Path
from unittest.mock import patch

import yaml


WORKFLOW = Path(__file__).parents[1] / "workflows/toissue.yml"
JOBS = yaml.safe_load(WORKFLOW.read_text())["jobs"]
FILTER = compile(JOBS["preflight"]["steps"][0]["run"], str(WORKFLOW), "exec")


class PreflightTests(unittest.TestCase):
    def test_only_convert_can_write(self):
        self.assertEqual(JOBS["preflight"]["permissions"], {"pull-requests": "read"})
        self.assertEqual(JOBS["convert"]["needs"], "preflight")
        self.assertEqual(JOBS["convert"]["if"], "needs.preflight.outputs.dispatch == 'true'")

    def dispatch(self, body, inline=False, *, title="review-comment-12", actor="alice",
                 user_type="User", attempt=1, receipts=None):
        comment = {"body": body, "user": {"login": "alice", "type": user_type}}
        comment.update(pull_request_url="https://api.github.com/repos/o/r/pulls/7", html_url="https://example.com/12")
        responses = [json.dumps(comment), json.dumps([receipts or []])]
        run = {"display_title": title, "actor": {"login": actor},
               "repository": {"full_name": "o/r"}}
        with tempfile.TemporaryDirectory() as directory:
            event = Path(directory) / "event.json"
            output = Path(directory) / "output"
            output.touch()
            event.write_text(json.dumps({"workflow_run": run} if inline else {"comment": comment}))
            with patch.dict(os.environ, GITHUB_EVENT_PATH=str(event), GITHUB_REPOSITORY="o/r",
                            GITHUB_EVENT_NAME="workflow_run" if inline else "issue_comment",
                            GITHUB_RUN_ATTEMPT=str(attempt), GITHUB_OUTPUT=str(output)), \
                    patch.object(subprocess, "check_output", side_effect=responses) as api:
                try:
                    exec(FILTER, {})
                except SystemExit as stop:
                    self.assertEqual(stop.code, 0)
                if inline and title == "review-comment-12":
                    self.assertEqual(api.call_args_list[0].args[0], ["gh", "api", "repos/o/r/pulls/comments/12"])
                else:
                    api.assert_not_called()
            return output.read_text()

    def test_both_entry_points(self):
        for inline in (False, True):
            for text in ("Mention /toissue", "> /toissue", "~~~\n/toissue\n~~~",
                         "```md\n/toissue\n```", "> lazy quote\n/toissue",
                         "    /toissue", "/toissue-extra", "/tally\n\n/toissue"):
                with self.subTest(inline=inline, body=text):
                    self.assertEqual(self.dispatch(text, inline), "")
            for text in ("/toissue", "/toissue bug 1 m\n\n## Bug\n\nDetails",
                         "> Quoted\r\n> text\r\n\r\n  /toissue\tfeature 2 s"):
                with self.subTest(inline=inline, body=text):
                    self.assertEqual(self.dispatch(text, inline), "dispatch=true\n")
            self.assertEqual(self.dispatch("/toissue", inline, user_type="Bot"), "")

    def test_inline_identity_and_recovery(self):
        self.assertEqual(self.dispatch("/toissue", True, title="review-comment-12x"), "")
        self.assertEqual(self.dispatch("/toissue", True, actor="someone-else"), "")
        self.assertEqual(self.dispatch("edited", True), "")
        self.assertEqual(self.dispatch("edited", True, attempt=2), "")
        receipt = {"user": {"login": "github-actions[bot]"},
                   "body": "<!-- toissue:receipt=review-comment:12 -->\npending\n\n[命令](https://example.com/12)"}
        self.assertEqual(self.dispatch("edited", True, attempt=2, receipts=[receipt]), "dispatch=true\n")
        receipt["user"]["login"] = "alice"
        self.assertEqual(self.dispatch("edited", True, attempt=2, receipts=[receipt]), "")


if __name__ == "__main__":
    unittest.main()
