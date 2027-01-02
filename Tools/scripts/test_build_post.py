"""Unit tests for build_post.py: the two post layouts and what is taken from the model."""
import json
import os
import subprocess
import sys
import tempfile
import unittest
from unittest import mock

sys.path.insert(0, os.path.dirname(__file__))
import build_post as bp  # noqa: E402
from update_notes import visible_length  # noqa: E402

LINKS = ['<a href="https://x/pull/1">PR #1</a>', '<a href="https://x/commit/a"><code>abc1234</code></a>']


def answer(**fields):
    item = {"change": 1, "kind": "improved", "feature": "Composer", "changed": "The counter moved.", "about": "The input field.",
            "where": ["Settings", "Chats"], "how": "On by default."}
    return json.dumps({"items": [item | fields]})


class ParseTests(unittest.TestCase):
    def one(self, sources="Find it in `Settings` → Chats.", **fields):
        return bp.parse_items(answer(**fields), [bp.Source(sources)])[0]

    def test_path_from_the_sources_is_kept(self):
        self.assertEqual(self.one().where, ["Settings → Chats"])

    def test_invented_path_is_dropped_but_not_the_item(self):
        for where in (["Settings", "Privacy"], ["Chat"], ["Chats", "Settings"], "Settings", None):
            with self.subTest(where=where):
                item = self.one(where=where)
                self.assertEqual((item.where, item.changed), ([], "The counter moved."))

    def test_path_must_be_whole_and_from_its_own_change(self):
        where = ["Settings", "Chat"]
        for sources in (["N-Settings → Chat", "Settings → Appearance"], ["Settings", "Settings → Chat"]):
            with self.subTest(sources=sources):
                self.assertEqual(bp.parse_items(answer(where=where), [bp.Source(s) for s in sources])[0].where, [])
        for change in (0, 3, "1", None, True):
            with self.subTest(change=change):
                item = bp.parse_items(answer(where=where, change=change), [bp.Source("Settings → Chat")])[0]
                self.assertEqual(item.where, [])
        self.assertEqual(self.one("under *Settings* > `Chat`.", where=where).where, ["Settings → Chat"])

    def test_fenced_answer_is_read_and_prose_is_refused(self):
        self.assertEqual(len(bp.parse_items(f"```json\n{answer()}\n```", [])), 1)
        for bad in ("Sorry, no.", "{}", '{"items": 1}', "{broken}"):
            with self.subTest(bad=bad), self.assertRaises(ValueError):
                bp.parse_items(bad, [])

    def test_incomplete_or_unknown_items_are_skipped(self):
        for fields in ({"kind": "other"}, {"kind": ["new"]}, {"changed": ""}, {"feature": None}):
            with self.subTest(fields=fields):
                self.assertEqual(bp.parse_items(answer(**fields), []), [])

    def test_hashtags_and_markup_never_reach_the_post(self):
        item = self.one(changed="A <b>bold</b> `#updateOfficial` #rc move, see #12.")
        self.assertEqual(item.changed, "A bold updateOfficial rc move, see #12.")

    def test_about_is_for_improved_features_only(self):
        self.assertEqual(self.one(kind="new").about, "")


BLOCK = """Requested by someone.

## For users

### New: Clean up chats

Lists chats that are *likely* junk.

**Where:**
- Chat list → ⋮ → **Clean up chats**
- N-Settings → `Clean up chats`

**How to use it:**
- Tap a row to select it.

### Fixed: Counter
It no longer covers the text.

## How it works

- Chat list → Nowhere
"""


class UsersBlockTests(unittest.TestCase):
    def sources(self, body=BLOCK):
        return bp.read_users_block(bp.users_block(body))

    def test_block_is_split_into_things_with_all_their_paths(self):
        first, second = self.sources()
        self.assertEqual((first.kind, first.feature, first.where), (
            "new", "Clean up chats", ["Chat list → ⋮ → Clean up chats", "N-Settings → Clean up chats"]))
        self.assertEqual((second.kind, second.feature, second.where), ("fixed", "Counter", []))
        self.assertNotIn("Nowhere", first.text + second.text)
        self.assertEqual(self.sources("## For users\n### New: X\nY.\n**Where:** A → B\n")[0].where, ["A → B"])
        wrapped = "## For users\n### New: X\nWhere it was: top.\n**Where**:\n- A →\n  B\n- C\nDone: yes.\n- D"
        self.assertEqual(self.sources(wrapped)[0].where, ["A → B", "C"])

    def test_model_cannot_change_kind_name_or_paths(self):
        reply = json.loads(answer(where=[], kind="improved", feature="Cleaner"))["items"]
        items = bp.parse_items(json.dumps({"items": reply * 2}), self.sources())
        self.assertEqual([(i.kind, i.feature, len(i.where), i.about) for i in items],
                         [("new", "Clean up chats", 2, ""), ("fixed", "Counter", 0, "")])

    def test_a_thing_the_model_leaves_out_keeps_its_own_words(self):
        for reply in ('{"items": []}', answer(change="1")):
            with self.subTest(reply=reply):
                items = bp.parse_items(reply, self.sources())
                self.assertEqual([i.changed for i in items],
                                 ["Lists chats that are likely junk.", "It no longer covers the text."])

    def test_ways_to_write_the_paths(self):
        for text in ("**Where:**\n1. A → B", "Where:\n- A → B", "- **Where:** A → B", "**Where to find it:**\n\nA → B",
                     "**Where**: `A` → B\n\n**How to use it:** tap C → D."):
            with self.subTest(text=text):
                self.assertEqual(self.sources("## For users\n### New: X\nY.\n" + text)[0].where, ["A → B"])

    def test_a_one_step_path_needs_no_bullet(self):
        text = "## For users\n### New: X\nY.\n**Where:**\nMain screen\nMore words."
        self.assertEqual(self.sources(text)[0].where, ["Main screen"])

    def test_headings_and_rules_between_things(self):
        text = "## For users\nIntro.\n### New — X\nY.\n\n---\n\n### Z\nW.\n\n---\n_Generated_"
        self.assertEqual([(s.kind, s.feature, s.changed) for s in self.sources(text)], [("new", "X", "Y."), ("", "Z", "W.")])

    def test_nothing_missing_and_unfilled_are_told_apart(self):
        self.assertEqual(bp.users_block("## For users\n\n## How it works\nx"), "")
        self.assertEqual(bp.users_block("## What it does\nx"), "")
        self.assertEqual(self.sources("## For users\n\nNothing.\n\n---\nfooter"), [])
        for text in ("Nothing. Tooling only.", "None.", "Nothing user-visible.", "Nothing\n\nGenerated by x"):
            self.assertEqual(self.sources("## For users\n" + text), [], text)
        for text in ("The header is calmer.", "Nothing disappears from the chat list anymore"):
            self.assertIsNone(self.sources("## For users\n" + text), text)

    def test_the_template_as_it_comes_counts_as_unfilled(self):
        root = os.path.join(os.path.dirname(os.path.abspath(__file__)), "..", "..")
        with open(os.path.join(root, ".github", "PULL_REQUEST_TEMPLATE.md"), encoding="utf-8") as f:
            template = f.read()
        self.assertEqual(bp.users_block(bp.re.sub(r"<!--.*?-->", "", template, flags=bp.re.S)), "")
        example = bp.re.search(r"^### New.*?(?=^-->)", template, bp.re.M | bp.re.S).group(0)
        self.assertEqual(len(bp.read_users_block(example)[0].where), 2)


class LayoutTests(unittest.TestCase):
    def rc(self, items):
        return bp.rc_post("13.4.6", lambda room: bp.render_items(items, room), LINKS)

    def test_item_shows_change_feature_and_way(self):
        item = bp.Item("improved", "A & B", "It <moved>.", "A field.", ["Settings → Chats", "⋮ → Chats"], "Off by default.")
        self.assertEqual(bp.render_item(item), (
            "🔧 <b>A &amp; B</b>\nIt &lt;moved&gt;.\n<blockquote><i>A field.</i>\n"
            "👉 <b>Settings → Chats</b>\n👉 <b>⋮ → Chats</b>\nOff by default.</blockquote>"))
        self.assertNotIn("blockquote", bp.render_item(bp.Item("fixed", "A", "B.")))

    def test_long_posts_drop_reminders_then_items_and_keep_the_tag(self):
        def items(count):
            return [bp.Item("improved", f"F{i}", "c" * 200, "a" * 100) for i in range(count)]
        some = self.rc(items(4))
        self.assertIn("F3", some)
        self.assertLess(some.count("a" * 100), 4)
        many = self.rc(items(9))
        self.assertRegex(many, r"…and \d more")
        for post in (some, many, self.rc([bp.Item("new", "F", "😀&" * 160)] * 6)):
            self.assertLessEqual(visible_length(post), bp.CAPTION_LIMIT)
            self.assertTrue(post.endswith("\n\n#rc"))

    def test_test_post_fits_and_names_pr_and_commit(self):
        post = bp.test_post("add <x> #infra", [f"Commit {i} " + "&" * 150 for i in range(40)], True, LINKS)
        self.assertLessEqual(visible_length(post), bp.CAPTION_LIMIT)
        self.assertRegex(post, r"• …and \d+ more</blockquote>")
        self.assertIn("<b>Add &lt;x&gt;</b>", post)
        self.assertTrue(post.startswith("🧪 <b>Test build</b> · " + " · ".join(LINKS)))
        self.assertTrue(post.endswith("\n\n#test"))

    def test_cut_measures_what_telegram_does(self):
        self.assertEqual(bp.cut("word word", 9), "word word")
        self.assertEqual(bp.cut("word word", 8), "word…")
        self.assertLessEqual(visible_length(bp.cut("😀" * 50, 21)), 21)


class RepoTests(unittest.TestCase):
    """new_commits and write_post against a small real repository."""

    def setUp(self):
        tmp = tempfile.TemporaryDirectory()
        self.addCleanup(tmp.cleanup)
        self.addCleanup(os.chdir, os.getcwd())
        os.chdir(tmp.name)
        self.git("init", "-q", "-b", "dev")
        self.commit("start #docs", "13.0", "### Composer <!-- #composer -->\n\nA field.\n")
        self.git("update-ref", "refs/remotes/origin/dev", "HEAD")

    def git(self, *args):
        return subprocess.run(["git", "-c", "user.name=t", "-c", "user.email=t@t", *args],
                              check=True, capture_output=True, text=True).stdout.strip()

    def commit(self, message, version=None, features=None):
        if version:
            with open("gradle.properties", "w") as f:
                f.write(f"APP_VERSION_NAME={version}\n")
        if features:
            with open("FEATURES.md", "w") as f:
                f.write(features)
        self.git("add", "-A")
        self.git("commit", "-q", "--allow-empty", "-m", message)
        return self.git("rev-parse", "HEAD")

    def post(self, head, last, reply=None):
        env = {"REPO": "o/r", "COMMIT_ID": head, "LAST_SHA": last, "BUILD_TYPE": "staging"}
        model = mock.Mock(side_effect=[reply] if reply else ValueError("down"))
        with mock.patch.dict(os.environ, env), mock.patch.object(bp, "ask_model", model):
            caption, summary, self.rich = bp.write_post("staging")
            return caption, summary, model

    def test_commits_since_the_last_build_or_the_whole_branch(self):
        first, second = self.commit("add x #composer"), self.commit("fix x #composer")
        self.assertEqual(bp.new_commits(first, second), (["Fix x"], True))
        for last in ("", second, "0" * 40):
            with self.subTest(last=last):
                self.assertEqual(bp.new_commits(last, second), (["Fix x", "Add x"], False))

    def test_model_text_reaches_the_post_and_the_offer(self):
        last = self.git("rev-parse", "HEAD")
        head = self.commit("move the counter #composer")
        post, summary, model = self.post(head, last, answer(where=[], about="", how=""))
        self.assertIn("🔧 <b>Composer</b>\nThe counter moved.", post)
        self.assertEqual(summary, "• <b>Composer:</b> The counter moved.")
        self.assertIn("Feature list entry, unchanged: Composer\nA field.", model.call_args.args[0])

    def test_a_users_block_is_all_the_model_gets(self):
        last = self.git("rev-parse", "HEAD")
        head = self.commit("clean up #composer (#12)")
        with mock.patch.object(bp, "gh_get", return_value={"title": "T", "body": BLOCK.replace("\n", "\r\n")}):
            post, _, model = self.post(head, last, answer())
            self.assertIn("👉 <b>Chat list → ⋮ → Clean up chats</b>\n👉 <b>N-Settings → Clean up chats</b>", post)
            prompt = model.call_args.args[0]
        self.assertIn("=== Change 2 ===\nWritten for users:\n### Fixed: Counter", prompt)
        for other in ("Nowhere", "Feature list entry, unchanged", "Requested by"):
            self.assertNotIn(other, prompt)
        with mock.patch.object(bp, "gh_get", return_value={"title": "T", "body": "## For users\nNothing."}):
            self.post(head, last, answer())[2].assert_not_called()

    def test_without_the_model_the_title_stands_in(self):
        last = self.git("rev-parse", "HEAD")
        post, summary, _ = self.post(self.commit("move the counter #composer"), last)
        self.assertIn("<b>Composer:</b> Move the counter", post)
        self.assertEqual(summary, "")
        self.assertIn("<p>• <b>Composer:</b> Move the counter</p>", self.rich)

    def test_rich_post_has_the_files_links_and_tag(self):
        last = self.git("rev-parse", "HEAD")
        head = self.commit("move <it> #composer (#12)")
        self.post(head, last, answer(where=[]))
        for part in ("<h4>🔧 Composer</h4>\n<p>The counter moved.</p>", "What is this feature?", "How to use it",
                     '/pull/12">PR #12</a>: Move &lt;it&gt;</li>', head[:7]):
            self.assertIn(part, self.rich)
        self.assertEqual(self.rich.count(bp.FILES), 1)
        self.assertTrue(self.rich.endswith("<footer>#rc</footer>"))

    def test_screenshots_are_of_the_feature_as_it_is_now(self):
        last = self.git("rev-parse", "HEAD")
        image = '<img src="{}.png" />\n'.format
        os.makedirs("docs")
        for name in ("docs/a", "docs/b"):
            open(f"{name}.png", "w").close()
        entry = "### Composer <!-- #composer -->\n\nA field.\n" + image("docs/a")
        head = self.commit("one #composer", features=entry + image("docs/missing"))
        self.post(head, last, answer(where=[]))
        self.assertEqual(self.rich.count("<img"), 1)
        self.assertIn(f"https://raw.githubusercontent.com/o/r/{head}/docs/a.png", self.rich)
        later = self.commit("two #composer", features=entry + image("docs/b"))
        self.post(later, head, answer(where=[]))
        self.assertEqual(self.rich.count("<img"), 1)
        self.assertIn("docs/b.png", self.rich)
        os.remove("docs/b.png")
        self.post(self.commit("three #infra"), head, answer(where=[]))
        self.assertIn(f"/{later}/docs/b.png", self.rich)
        self.post(later, head, answer(where=[], change=None))
        self.assertNotIn("<img", self.rich)

    def test_a_branch_without_a_pr_is_never_the_everyday_build(self):
        head = self.commit("try x #composer")
        with mock.patch.dict(os.environ, {"BRANCH": "2027-01-01_x"}):
            post, _, model = self.post(head, "")
            bare = bp.bare_post("staging")
        for text in (post, bare):
            self.assertTrue(text.endswith("\n\n#test"))
        self.assertIn("<b>Try x</b>", post)
        model.assert_not_called()

    def test_upstream_sync_is_news_though_tagged_internal(self):
        last = self.git("rev-parse", "HEAD")
        post, _, model = self.post(self.commit("merge Telegram 13.1 #infra", "13.1"), last)
        self.assertIn("⬆️ <b>Telegram 13.1</b>", post)
        self.assertNotIn("Small fixes", post)
        model.assert_not_called()


if __name__ == "__main__":
    unittest.main()
