"""Unit tests for upload.py caption assembly and trailing build hashtag."""
import asyncio
import html
import json
import os
import sys
import tempfile
import types
import unittest
from datetime import datetime
from pathlib import Path
from unittest import mock

_THIS_DIR = os.path.dirname(__file__)


def _install_pyrogram_stub():
    if "pyrogram" in sys.modules:
        return
    pyrogram = types.ModuleType("pyrogram")
    pyrogram.Client = object

    errors = types.ModuleType("pyrogram.errors")

    class FloodWait(Exception):
        pass

    class FloodPremiumWait(Exception):
        pass

    errors.FloodWait = FloodWait
    errors.FloodPremiumWait = FloodPremiumWait

    types_mod = types.ModuleType("pyrogram.types")

    class InputMediaDocument:
        def __init__(self, media=None):
            self.media = media
            self.caption = None

    types_mod.InputMediaDocument = InputMediaDocument

    enums = types.ModuleType("pyrogram.enums")

    class ParseMode:
        DISABLED = "disabled"
        HTML = "html"

    enums.ParseMode = ParseMode

    sys.modules["pyrogram"] = pyrogram
    sys.modules["pyrogram.enums"] = enums
    sys.modules["pyrogram.errors"] = errors
    sys.modules["pyrogram.types"] = types_mod


_install_pyrogram_stub()
sys.path.insert(0, _THIS_DIR)
import upload  # noqa: E402


class UploadCaptionTests(unittest.TestCase):
    def setUp(self):
        self._env_backup = dict(os.environ)
        for key in (
            "COMMIT_ID", "COMMIT_URL", "COMMIT_MESSAGE", "BRANCH", "BRANCH_URL",
            "PR_NUMBER", "PR_TITLE", "PR_URL", "AI_SUMMARY",
        ):
            os.environ.pop(key, None)
        os.environ["COMMIT_ID"] = "abc123def"
        os.environ["COMMIT_MESSAGE"] = "fix workflow routing #infra"

    def tearDown(self):
        os.environ.clear()
        os.environ.update(self._env_backup)

    def _set_build_type(self, value):
        upload.build_type = value

    def test_test_build_uses_beaker_and_test_hashtag(self):
        self._set_build_type("test")
        os.environ["PR_NUMBER"] = "316"
        os.environ["PR_TITLE"] = "update staging resolver"
        caption = upload.get_caption()
        self.assertIn("🧪", caption)
        self.assertNotIn("🚀", caption)
        self.assertTrue(upload.get_hashtag().endswith("#test"))

    def test_staging_build_uses_rocket_and_rc_hashtag(self):
        self._set_build_type("staging")
        caption = upload.get_caption()
        self.assertIn("🚀", caption)
        self.assertTrue(upload.get_hashtag().endswith("#rc"))

    def test_unknown_build_type_falls_back_to_staging_symbols(self):
        self._set_build_type("unexpected")
        caption = upload.get_caption()
        self.assertIn("🚀", caption)
        self.assertTrue(upload.get_hashtag().endswith("#rc"))

    def test_hashtag_survives_long_commit_and_generated_summary(self):
        self._set_build_type("test")
        os.environ["PR_NUMBER"] = "316"
        os.environ["PR_TITLE"] = "x" * 500
        os.environ["COMMIT_MESSAGE"] = "line one\n" + ("very long commit body " * 200)
        os.environ["AI_SUMMARY"] = "<b>✨ Features</b>\n\n" + "\n".join(
            f"• change {i} with extra descriptive filler text" for i in range(60)
        )
        caption = self._build_caption()
        self.assertLessEqual(upload.tg_len(caption), 1024)
        self.assertTrue(caption.rstrip().endswith("#test"), caption[-80:])
        self.assertTrue(caption.endswith("\n\n#test"), caption[-20:])

    def test_hashtag_survives_pathologically_long_staging_caption(self):
        self._set_build_type("staging")
        os.environ["COMMIT_MESSAGE"] = "y" * 5000
        os.environ["AI_SUMMARY"] = "z" * 5000
        caption = self._build_caption()
        self.assertLessEqual(upload.tg_len(caption), 1024)
        self.assertTrue(caption.rstrip().endswith("#rc"), caption[-80:])
        self.assertTrue(caption.endswith("\n\n#rc"), caption[-20:])

    def test_hashtag_survives_html_heavy_commit_content(self):
        self._set_build_type("test")
        os.environ["PR_NUMBER"] = "316"
        os.environ["PR_TITLE"] = "a <script>alert(1)</script> & <b>title</b>" * 20
        os.environ["COMMIT_MESSAGE"] = "<weird> & </weird>" * 200
        caption = self._build_caption()
        self.assertLessEqual(upload.tg_len(caption), 1024)
        self.assertTrue(caption.rstrip().endswith("#test"), caption[-80:])
        self.assertNotRegex(caption, r"&[a-zA-Z]*$")

    def test_no_pr_uses_commit_subject_fallback(self):
        self._set_build_type("staging")
        os.environ["COMMIT_MESSAGE"] = "a plain dev push\n\nbody text"
        caption = upload.get_caption()
        self.assertIn("a plain dev push", caption)

    def _build_caption(self):
        # Mirrors get_document() budget logic without requiring APK files.
        limit = 1024
        hashtag = upload.get_hashtag()
        overhead = upload.tg_len(upload.get_caption(commit_msg_budget=0)) + upload.tg_len(hashtag)
        content_budget = max(0, limit - overhead)
        escaped_commit_message = html.escape(upload.get_commit_info()[2])
        msg_reserve = min(upload.tg_len(escaped_commit_message), content_budget // 2)
        generated_summary = upload.get_ai_summary(max_inner=max(0, content_budget - msg_reserve))
        room = limit - overhead - upload.tg_len(generated_summary)
        base_caption = upload.get_caption(commit_msg_budget=max(0, room))
        return base_caption + generated_summary + hashtag


class SelfUpdateTests(unittest.TestCase):
    def setUp(self):
        self._env_backup = dict(os.environ)

    def tearDown(self):
        os.environ.clear()
        os.environ.update(self._env_backup)

    def test_update_chat_id_accepts_bare_and_prefixed_ids(self):
        for raw in ("1234567890", "-1001234567890", " 1234567890 "):
            os.environ["UPDATE_CHANNEL_ID"] = raw
            self.assertEqual(upload.get_update_chat_id(), -1001234567890)

    def test_update_chat_id_rejects_placeholders(self):
        for raw in ("", "0", "-", "abc", "-100"):
            os.environ["UPDATE_CHANNEL_ID"] = raw
            self.assertIsNone(upload.get_update_chat_id())

    def test_metadata_round_trips_after_the_tag(self):
        text = upload.get_update_metadata("updateOfficial", "13.1.1-abc1234", 1266, 1700000000, 41, 42)
        self.assertTrue(text.startswith("#updateOfficial "))
        payload = json.loads(text[len("#updateOfficial"):].strip())
        self.assertEqual(payload["document"], {"arm64-v8a": 41})
        self.assertEqual(payload["message"], 42)
        self.assertEqual(payload["version_code"], 1266)
        self.assertEqual(payload["build_timestamp"], 1700000000)
        self.assertFalse(payload["can_not_skip"])

    def test_app_version_matches_the_repo_build_files(self):
        os.environ["COMMIT_ID"] = "abc123def456"
        root = Path(_THIS_DIR).parent.parent
        version = upload.get_app_version(root)
        self.assertIsNotNone(version)
        self.assertTrue(version[0].endswith("-abc123d"))
        self.assertGreater(version[1], 0)

    def _message(self, mid, name):
        return types.SimpleNamespace(id=mid, document=types.SimpleNamespace(file_name=name))

    def test_variants_match_by_file_name(self):
        messages = [
            self._message(10, "DwellGram-Official-abc1234-v13.1.1(1266)-arm64-v8a.apk"),
            self._message(11, "DwellGramX-Unofficial-abc1234-v13.1.1(1266)-arm64-v8a.apk"),
        ]
        matched = upload.match_variants(messages)
        self.assertEqual(matched["Official"].id, 10)
        self.assertEqual(matched["Unofficial"].id, 11)

    def test_swapped_album_is_refused(self):
        messages = [
            self._message(10, "DwellGramX-Unofficial-abc1234-v13.1.1(1266)-arm64-v8a.apk"),
            self._message(11, "DwellGram-Official-abc1234-v13.1.1(1266)-arm64-v8a.apk"),
        ]
        with self.assertRaises(ValueError):
            upload.match_variants(messages)

    def _publish(self, notes, notes_fail=False, notes_delay=0):
        """Runs publish_update against a fake channel; returns (sent texts, changelog ids)."""
        upload.build_type = "staging"
        os.environ.update(UPDATE_CHANNEL_ID="1234567890", BRANCH="dev",
                          BUILD_TIMESTAMP="1783300000", COMMIT_ID="abc1234")
        os.environ.pop("UPDATE_NOTES_FILE", None)
        with tempfile.TemporaryDirectory() as tmp:
            if notes is not None:
                path = Path(tmp) / "notes.html"
                path.write_text(notes, encoding="utf-8")
                os.environ["UPDATE_NOTES_FILE"] = str(path)
            texts = []

            class FakeClient:
                async def send_message(self, chat_id, text, parse_mode=None):
                    if parse_mode == "html" and notes_delay:
                        await asyncio.sleep(notes_delay)
                    if parse_mode == "html" and notes_fail:
                        raise RuntimeError("can't parse entities")
                    texts.append(text)
                    return types.SimpleNamespace(id=20 + len(texts))

                async def get_messages(self, chat_id, ids):
                    return []

            album = [self._message(10, "DwellGram-Official-abc1234.apk"),
                     self._message(11, "DwellGram-Unofficial-abc1234.apk")]
            for message in album:
                message.chat = types.SimpleNamespace(id=-1001234567890)
            cwd = os.getcwd()
            os.chdir(Path(_THIS_DIR).resolve().parents[1])
            try:
                asyncio.run(upload.publish_update(FakeClient(), album, "caption"))
            finally:
                os.chdir(cwd)
        updates = [t for t in texts if t.startswith("#update")]
        return texts, [json.loads(t.split(" ", 1)[1])["message"] for t in updates]

    def test_offer_points_at_the_notes(self):
        texts, changelog = self._publish("✨ <b>News tab</b>\nA tab.")
        self.assertEqual(texts[0], "<b>What's new in this build</b>\n\n✨ <b>News tab</b>\nA tab.")
        self.assertEqual(changelog, [21, 21])

    def test_notes_length_counts_what_telegram_shows(self):
        heading = len(upload.NOTES_HEADING) + 2
        texts, changelog = self._publish("&amp;" * (4096 - heading))
        self.assertEqual(changelog, [21, 21])
        texts, changelog = self._publish("&amp;" * (4097 - heading))
        self.assertEqual(changelog, [11, 11])

    def test_stuck_notes_do_not_hold_back_the_update(self):
        with mock.patch.object(upload, "NOTES_SEND_TIMEOUT", 0.05):
            texts, changelog = self._publish("<b>ok</b>", notes_delay=5)
        self.assertEqual(changelog, [11, 11])

    def test_offer_falls_back_to_the_caption(self):
        for notes, fail in ((None, False), ("", False), ("x" * 4097, False),
                            ("see #updateOfficial", False),
                            ("#update<i>Official</i> {}", False), ("&#35;updateOfficial {}", False), ("<b>ok</b>", True)):
            with self.subTest(notes=(notes or "")[:20], fail=fail):
                texts, changelog = self._publish(notes, fail)
                self.assertEqual(len(texts), 2)
                self.assertEqual(changelog, [11, 11])

    def test_prune_takes_notes_but_no_other_post(self):
        def post(mid, text=None, name=None):
            document = types.SimpleNamespace(file_name=name) if name else None
            return types.SimpleNamespace(id=mid, text=text, document=document)

        notes = upload.NOTES_HEADING + "\n\nText."
        # 3 is left over from a run that failed before its update posts; 4 is someone else's
        # message that an old update post points at.
        messages = [post(1, text="hand-written post"), post(2, name="emoji.zip"), post(3, text=notes),
                    post(4, text="not ours"), post(5, text=upload.get_update_metadata(
                        upload.UPDATE_TAGS["Official"], "1", 1, 1, 2, 4))]
        for build in range(5):
            at = 10 * (build + 1)
            messages += [post(at, name="a.apk"), post(at + 1, name="b.apk"), post(at + 2, text=notes)]
            for i, tag in enumerate(upload.UPDATE_TAGS.values()):
                messages.append(post(at + 3 + i, text=upload.get_update_metadata(
                    tag, "1", 1, 1, at + i, at + 2)))
        self.assertEqual(upload.find_prunable(messages),
                         [3, 5, 10, 11, 12, 13, 14, 20, 21, 22, 23, 24, 30, 31, 32, 33, 34])

    def test_prune_spares_other_apks_and_the_build_the_app_offers(self):
        def build(at, timestamp):
            apk = types.SimpleNamespace(file_name="a.apk")
            return [types.SimpleNamespace(id=at, text=None, document=apk)] + [
                types.SimpleNamespace(id=at + 1 + i, document=None, text=upload.get_update_metadata(
                    tag, "1", 1, timestamp, at, at)) for i, tag in enumerate(upload.UPDATE_TAGS.values())]

        test_apk = types.SimpleNamespace(id=15, text=None, document=types.SimpleNamespace(file_name="test.apk"))
        in_order = build(10, 100) + [test_apk] + build(20, 200) + build(30, 300)
        self.assertEqual(upload.find_prunable(in_order), [10, 11, 12])
        # The newest build posted first; two older ones landed after it.
        self.assertEqual(upload.find_prunable(build(10, 300) + build(20, 100) + build(30, 200)), [])

    def test_prune_skips_posts_telegram_will_not_delete(self):
        now = 1_783_300_000
        messages = []
        for build, hours in enumerate((72, 49, 46, 20, 5, 1)):
            at = 10 * (build + 1)
            date = datetime.fromtimestamp(now - hours * 3600)  # naive local, as pyrogram has it
            messages.append(types.SimpleNamespace(
                id=at, text=None, date=date, document=types.SimpleNamespace(file_name="a.apk")))
            for i, tag in enumerate(upload.UPDATE_TAGS.values()):
                messages.append(types.SimpleNamespace(
                    id=at + 1 + i, document=None, date=date,
                    text=upload.get_update_metadata(tag, "1", 1, 1, at, at)))
        deleted = []

        class FakeClient:
            async def get_messages(self, chat_id, ids):
                return [m for m in messages if m.id in ids]

            async def delete_messages(self, chat_id, ids):
                deleted.extend(ids)

        with mock.patch.object(upload.time, "time", return_value=now):
            asyncio.run(upload.prune_updates(FakeClient(), -100, 62))
        self.assertEqual(deleted, [30, 31, 32, 40, 41, 42])

    def test_test_builds_publish_nothing(self):
        upload.build_type = "test"
        os.environ["UPDATE_CHANNEL_ID"] = "1234567890"

        class NoClient:
            def __getattr__(self, name):
                raise AssertionError(f"client.{name} called for a test build")

        asyncio.run(upload.publish_update(NoClient(), []))

    def test_staging_off_dev_publishes_nothing(self):
        upload.build_type = "staging"
        os.environ["UPDATE_CHANNEL_ID"] = "1234567890"
        os.environ["BRANCH"] = "2026-11-07_some-feature"

        class NoClient:
            def __getattr__(self, name):
                raise AssertionError(f"client.{name} called for a non-dev build")

        asyncio.run(upload.publish_update(NoClient(), []))


if __name__ == "__main__":
    unittest.main()
