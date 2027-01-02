"""Unit tests for upload.py: the caption it sends and the self-update posts."""
import asyncio
import io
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
    def _caption(self, text, build_type="test"):
        upload.build_type = build_type
        with tempfile.TemporaryDirectory() as tmp:
            path = Path(tmp) / "post.html"
            if text is not None:
                path.write_text(text, encoding="utf-8")
            env = {"POST_FILE": str(path), "COMMIT_ID": "abc123def", "REPO": "o/r",
                   "PR_NUMBER": "316", "PR_TITLE": "update <staging> resolver"}
            with mock.patch.dict(os.environ, env):
                return upload.get_caption()

    def test_written_post_is_sent_as_is(self):
        self.assertEqual(self._caption("<b>Post</b>\n\n#rc\n"), "<b>Post</b>\n\n#rc")

    def test_missing_empty_or_long_post_falls_back_to_a_findable_one(self):
        for text in (None, "", "x" * 1025):
            with self.subTest(text=(text or "")[:5]):
                caption = self._caption(text)
                for part in ("pull/316", "abc123d<", "Update &lt;staging&gt; resolver"):
                    self.assertIn(part, caption)
                self.assertTrue(caption.endswith("\n\n#test"))
        self.assertTrue(self._caption(None, "staging").endswith("\n\n#rc"))


class DeliverTests(unittest.TestCase):
    """Where a dev build's album and rich post go, and what happens when Telegram says no."""
    RICH = f"<h2>News</h2>{upload.FILES}<details><summary>Screenshot</summary><img src=\"u\"/></details>end"

    def _deliver(self, refuse=lambda method, params: False, error=upload.Refused, album_fails=False, target="-100999", **env):
        upload.build_type = env.pop("build_type", "staging")
        sent_to, copied, calls = [], [], []

        class FakeClient:
            async def copy_media_group(self, chat_id, from_chat, message_id, captions=None):
                copied.append((chat_id, from_chat, message_id, captions))

        async def send(client, chat_id):
            sent_to.append(chat_id)
            if album_fails and chat_id == -100123:
                raise RuntimeError("no rights")
            return [types.SimpleNamespace(id=10), types.SimpleNamespace(id=11)], "caption"

        def api(token, method, **params):
            calls.append((method, params))
            if refuse(method, params):
                raise error("no")
            return {"message_id": 50, "document": {"file_id": f"f{params.get('message_id')}"}}

        with tempfile.TemporaryDirectory() as tmp:
            path = Path(tmp) / "rich.html"
            path.write_text(self.RICH, encoding="utf-8")
            env = {"RICH_FILE": str(path), "BRANCH": "dev", "UPDATE_CHANNEL_ID": "123", **env}
            with mock.patch.dict(os.environ, env), mock.patch.object(upload, "send_to_channel", send), \
                    mock.patch.object(upload, "call_bot_api", api):
                asyncio.run(upload.deliver(FakeClient(), "token", target))
        return sent_to, copied, calls

    def test_dev_build_is_one_rich_post_with_both_files(self):
        sent_to, copied, calls = self._deliver()
        self.assertEqual((sent_to, copied), ([-100123], []))
        self.assertEqual([m for m, _ in calls],
                         ["forwardMessage", "deleteMessage"] * 2 + ["sendRichMessage"])
        self.assertEqual([p["message_id"] for m, p in calls if m == "deleteMessage"], [50, 50])
        post = calls[-1][1]
        self.assertEqual(post["chat_id"], "-100999")
        self.assertEqual([m["media"]["media"] for m in post["rich_message"]["media"]], ["f10", "f11"])
        self.assertIn('src="tg://document?id=apk10"', post["rich_message"]["html"])
        self.assertNotIn(upload.FILES, post["rich_message"]["html"])

    def test_refused_screenshots_are_left_out(self):
        _, copied, calls = self._deliver(
            refuse=lambda method, params: "<img" in params.get("rich_message", {}).get("html", ""))
        self.assertEqual(copied, [])
        self.assertTrue(calls[-1][1]["rich_message"]["html"].endswith("end"))

    def test_any_refusal_still_delivers_the_album(self):
        for method in ("forwardMessage", "sendRichMessage"):
            with self.subTest(method=method):
                _, copied, _ = self._deliver(refuse=lambda m, _: m == method)
                self.assertEqual(copied, [(-100999, -100123, 10, ["", "caption"])])
        sent_to, _, calls = self._deliver(album_fails=True)
        self.assertEqual((sent_to, calls), ([-100123, "-100999"], []))

    def test_a_lost_answer_is_not_sent_again_as_a_rich_post(self):
        _, copied, calls = self._deliver(refuse=lambda m, _: m == "sendRichMessage", error=TimeoutError)
        self.assertEqual([m for m, _ in calls].count("sendRichMessage"), 1)
        self.assertEqual(len(copied), 1)

    def test_a_forward_left_behind_does_not_cost_the_post(self):
        _, copied, calls = self._deliver(refuse=lambda m, _: m == "deleteMessage", error=TimeoutError)
        self.assertEqual((copied, calls[-1][0]), ([], "sendRichMessage"))

    def test_only_a_real_no_counts_as_refused(self):
        for code, expected in ((400, upload.Refused), (502, upload.urllib.error.HTTPError)):
            answer = upload.urllib.error.HTTPError("https://x/botSECRET/y", code, "m", {}, io.BytesIO(b'{"description":"d"}'))
            with self.subTest(code=code), mock.patch.object(upload.urllib.request, "urlopen", side_effect=answer), \
                    self.assertRaises(expected) as caught:
                upload.call_bot_api("SECRET", "sendRichMessage")
            self.assertNotIn("SECRET", repr(caught.exception))

    def test_everything_else_goes_straight_to_the_target(self):
        for env in ({"build_type": "test"}, {"BRANCH": "x"}, {"UPDATE_CHANNEL_ID": "0"}, {"RICH_FILE": ""},
                    {"target": "-100123"}):
            with self.subTest(env=env):
                sent_to, _, calls = self._deliver(**env)
                self.assertEqual((sent_to, calls), ([env.get("target", "-100999")], []))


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
