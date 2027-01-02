import json
import os
import re
import time
import contextlib
from asyncio import sleep, to_thread, wait_for
import html
import urllib.error
import urllib.request
from pathlib import Path
from sys import argv

from pyrogram import Client
from pyrogram.enums import ParseMode
from pyrogram.errors import FloodPremiumWait, FloodWait
from pyrogram.types import InputMediaDocument

from build_post import CAPTION_LIMIT, FILES, bare_post
from update_notes import visible_length

api_id = os.environ.get("APP_ID")
api_hash = os.environ.get("APP_HASH")
artifacts_root = Path(os.environ.get("ARTIFACTS_PATH") or "artifacts")
build_type = argv[3] if len(argv) > 3 else None
metadata_chat_id = argv[4] if len(argv) > 4 else None
VARIANTS = (
    ("Official", "org.telegram.messenger.beta"),
    ("Unofficial", "nekox.messenger"),
)

# Self-update (#self-update): the hashtag each package's app searches the update
# channel for. Keep in step with UPDATE_TAG in TMessagesProj/build.gradle.
UPDATE_TAGS = {
    "Official": "updateOfficial",
    "Unofficial": "updateUnofficial",
}

# Pyrogram only rides out a FloodWait shorter than the client's sleep_threshold,
# which defaults to 10 seconds (i.e. nothing, once a run of builds has the bot
# throttled). Let it absorb anything up to five minutes on its own; the retry
# wrapper below catches whatever is longer.
SLEEP_THRESHOLD = 300
MAX_FLOOD_WAIT = 900

# The update channel keeps this many builds per package; older APK and update
# posts are deleted after each publish. Anything else in the channel, such as
# the emoji catalog's posts, is never touched.
KEEP_UPDATES = 2

# Telegram refuses to let a bot delete a message older than 48 hours, whatever its rights,
# and refuses the whole batch over one such message. The hour covers the time a run takes.
MAX_DELETE_AGE = 47 * 3600

# First line of every notes post. It marks the post as ours for pruning, and keeps text
# from FEATURES.md or the AI from ever reading as an update post, which starts with a tag.
NOTES_HEADING = "What's new in this build"

# The notes are optional, so a flood wait on them must not hold back the update itself.
NOTES_SEND_TIMEOUT = 60

def find_apk(artifact_path: Path, abi: str) -> Path | None:
    return next((apk for apk in sorted(artifact_path.rglob("*.apk")) if abi in apk.name), None)

def get_caption() -> str:
    # build_post.py writes it in its own step; a build still goes out if that failed.
    path = os.environ.get("POST_FILE")
    try:
        caption = Path(path).read_text(encoding="utf-8").strip() if path else ""
    except (OSError, UnicodeDecodeError):
        caption = ""
    if caption and visible_length(caption) <= CAPTION_LIMIT:
        return caption
    print("::warning::no usable post text; sending the bare one.", flush=True)
    return bare_post(build_type)

def get_document() -> list["InputMediaDocument"]:
    documents = []
    for build_label, _ in VARIANTS:
        apk = find_apk(artifacts_root / build_label, "arm64-v8a")
        if not apk:
            raise FileNotFoundError(
                f"no arm64-v8a APK found for {build_label} under {artifacts_root / build_label}"
            )
        documents.append(InputMediaDocument(media = str(apk)))
    documents[-1].caption = get_caption()
    return documents

class Refused(Exception):
    """Telegram answered no, so nothing was sent. Any other failure may hide a yes."""

def call_bot_api(token: str, method: str, **params):
    # Pyrogram doesn't know rich messages, so these few calls go over HTTP.
    request = urllib.request.Request(
        f"https://api.telegram.org/bot{token}/{method}",
        data=json.dumps(params).encode(),
        headers={"Content-Type": "application/json"},
    )
    for attempt in range(3):
        try:
            with urllib.request.urlopen(request, timeout=120) as response:
                return json.load(response)["result"]
        except urllib.error.HTTPError as e:
            if e.code >= 500:
                raise
            try:
                answer = json.loads(e.read())
            except ValueError:
                answer = {}
            wait = (answer.get("parameters") or {}).get("retry_after")
            if not wait or wait > MAX_FLOOD_WAIT or attempt == 2:
                raise Refused(f"{method}: {answer.get('description') or e.code}") from None
            print(f"flood wait {wait}s, sleeping", flush=True)
            time.sleep(wait + 1)

def get_file_id(token: str, chat_id: int, message_id: int) -> str:
    # A bot learns a file's id only from a message it is given, so the post is forwarded
    # onto itself for a moment.
    copy = call_bot_api(token, "forwardMessage", chat_id=chat_id, from_chat_id=chat_id,
                        message_id=message_id, disable_notification=True)
    try:
        call_bot_api(token, "deleteMessage", chat_id=chat_id, message_id=copy["message_id"])
    except Exception as e:
        print(f"::warning::message {copy['message_id']} in {chat_id} needs deleting by hand: {e!r}", flush=True)
    return copy["document"]["file_id"]

def send_rich_post(token: str, target: str, album_chat: int, album_ids: list) -> bool:
    # One message with the text and both APKs in it. False when it did not go out.
    try:
        text = Path(os.environ["RICH_FILE"]).read_text(encoding="utf-8").strip()
        if FILES not in text:
            return False
        media = [{"id": f"apk{mid}", "media": {"type": "document", "media": get_file_id(token, album_chat, mid)}}
                 for mid in album_ids]
        files = "".join(f'<tg-document src="tg://document?id={m["id"]}"></tg-document>' for m in media)
        text = text.replace(FILES, files)
        # Telegram fetches the screenshots itself and refuses the whole post if it can't.
        plain = re.sub(r"<details><summary>Screenshots?</summary>.*?</details>", "", text, flags=re.S)
        for version in dict.fromkeys((text, plain)):
            try:
                call_bot_api(token, "sendRichMessage", chat_id=target, rich_message={"html": version, "media": media})
                return True
            except Refused as e:
                print(f"::warning::rich post refused: {e}", flush=True)
    except Exception as e:
        print(f"::warning::rich post not sent: {e!r}", flush=True)
    return False

def get_metadata():
    commit_id = "<code>" + (os.environ.get("COMMIT_ID") or "unknown")[:7] + "</code>"
    commit_message = "<code>" + html.escape(os.environ.get("COMMIT_MESSAGE") or "unknown") + "</code>"
    build_timestamp = "<code>" + (os.environ.get("BUILD_TIMESTAMP") or "-1") + "</code>"
    branch = "<code>" + (os.environ.get("BRANCH") or "unknown") + "</code>"
    return build_timestamp + " " + commit_id + " " + branch + "\n" + commit_message

def retry(func):
    async def wrapper(*args, **kwargs):
        delay = 15
        for attempt in range(4):
            last = attempt == 3
            try:
                return await func(*args, **kwargs)
            except (FloodWait, FloodPremiumWait) as e:
                # Retrying a flood wait immediately (what this used to do) only
                # digs the hole deeper, so wait out what Telegram asked for.
                if last or e.value > MAX_FLOOD_WAIT:
                    raise
                print(f"flood wait {e.value}s, sleeping", flush=True)
                await sleep(e.value + 5)
            except Exception as e:
                if last:
                    raise
                print(e, flush=True)
                await sleep(delay)
                delay *= 3
    return wrapper

@retry
async def send_to_channel(client: "Client", cid: str):
    with contextlib.suppress(ValueError):
        cid = int(cid)
    documents = get_document()
    print("Uploading to Telegram:", flush=True)
    for document in documents:
        print(f"- {document.media}", flush=True)
    sent = await client.send_media_group(
        cid,
        media = documents,
    )
    return sent, documents[-1].caption or ""

@retry
async def copy_album(client: "Client", cid: str, from_chat: int, message_id: int, captions: list):
    with contextlib.suppress(ValueError):
        cid = int(cid)
    return await client.copy_media_group(cid, from_chat, message_id, captions=captions)

@retry
async def send_metadata(client: "Client", cid: str):
    with contextlib.suppress(ValueError):
        cid = int(cid)
    await client.send_message(
        chat_id = cid,
        text = get_metadata(),
    )

def get_update_chat_id() -> int | None:
    # The repo variable holds the bare channel id the app is built with; -100 makes
    # it a Bot API chat id. Unset, 0 or malformed means self-update isn't set up.
    raw = (os.environ.get("UPDATE_CHANNEL_ID") or "").strip()
    if raw.startswith("-100"):
        raw = raw[4:]
    if not re.fullmatch(r"[1-9]\d{0,15}", raw):
        return None
    return int("-100" + raw)

def get_app_version(root: Path = Path(".")) -> tuple[str, int] | None:
    # Mirrors verName/verCode in TMessagesProj/build.gradle, which is what the app
    # compares against: the same code, then the build timestamp to break the tie.
    try:
        gradle = (root / "TMessagesProj" / "build.gradle").read_text(encoding="utf-8")
        props = (root / "gradle.properties").read_text(encoding="utf-8")
    except OSError:
        return None
    code = re.search(r"^def verCode = (\d+)\s*$", gradle, re.M)
    name = re.search(r"^APP_VERSION_NAME=(\S+)\s*$", props, re.M)
    if not code or not name:
        return None
    commit = (os.environ.get("COMMIT_ID") or "")[:7]
    return name.group(1) + (f"-{commit}" if commit else ""), int(code.group(1))

def get_update_metadata(tag: str, version: str, version_code: int, build_timestamp: int,
                        document_id: int, message_id: int) -> str:
    # BaseRemoteHelper reads the text after the leading hashtag as JSON.
    payload = {
        "version": version,
        "version_code": version_code,
        "build_timestamp": build_timestamp,
        "can_not_skip": False,
        "message": message_id,
        "document": {"arm64-v8a": document_id},
    }
    return f"#{tag} " + json.dumps(payload, separators=(",", ":"))

def match_variants(messages) -> dict:
    # The album keeps the VARIANTS order; check it by file name anyway, since
    # handing a package the other package's APK is the one thing that must not happen.
    if len(messages) != len(VARIANTS):
        raise ValueError(f"expected {len(VARIANTS)} album messages, got {len(messages)}")
    matched = {}
    for (build_label, _), message in zip(VARIANTS, messages):
        name = getattr(getattr(message, "document", None), "file_name", None) or ""
        if f"-{build_label}-" not in name and not name.endswith(f"-{build_label}.apk"):
            raise ValueError(f"album message {message.id} ({name!r}) is not the {build_label} APK")
        matched[build_label] = message
    return matched

def get_update_notes() -> str | None:
    # What's-new text from update_notes.py, already Telegram HTML. None means the offer
    # shows the album caption instead, so a problem here never costs anyone an update.
    path = os.environ.get("UPDATE_NOTES_FILE")
    if not path:
        return None
    try:
        notes = Path(path).read_text(encoding="utf-8").strip()
    except (OSError, UnicodeDecodeError):
        return None
    if not notes:
        return None
    notes = f"<b>{NOTES_HEADING}</b>\n\n{notes}"
    # The app finds update posts by hashtag, so the text Telegram will show must not carry one.
    shown = html.unescape(re.sub(r"<[^>]+>", "", notes))
    if any(f"#{tag}".lower() in shown.lower() for tag in UPDATE_TAGS.values()):
        return None
    return notes if visible_length(notes) <= 4096 else None

async def send_update_notes(client: "Client", chat_id: int) -> int | None:
    notes = get_update_notes()
    if notes is None:
        print("::warning::no update notes; the offer will show the APK caption.", flush=True)
        return None
    try:
        posted = await wait_for(
            client.send_message(chat_id, notes, parse_mode=ParseMode.HTML), NOTES_SEND_TIMEOUT)
        return posted.id
    except Exception as e:
        print(f"::warning::update notes not posted, using the APK caption: {e!r}", flush=True)
        return None

def is_update() -> bool:
    # Only staging builds of dev become updates. A PR test build is never offered, and
    # neither is a dispatch on a feature branch, which resolve_build also calls staging.
    return build_type == "staging" and os.environ.get("BRANCH") == "dev"

async def deliver(client: "Client", token: str, target: str):
    # A dev build's album goes to the update channel, where the app looks for the APKs, and
    # the target gets one rich post with the same files. If anything stops that, the target
    # gets the album with its caption, like every other build.
    album_chat = get_update_chat_id()
    if is_update() and album_chat is not None and str(album_chat) != target and os.environ.get("RICH_FILE"):
        try:
            sent, caption = await send_to_channel(client, album_chat)
        except Exception as e:
            print(f"::warning::the update channel did not take the album: {e!r}", flush=True)
        else:
            if not await to_thread(send_rich_post, token, target, album_chat, [m.id for m in sent]):
                try:
                    await copy_album(client, target, album_chat, sent[0].id, [""] * (len(sent) - 1) + [caption])
                except Exception:
                    # The run fails, but the app can still have the build.
                    await publish_update(client, sent, caption)
                    raise
            return sent, caption
    return await send_to_channel(client, target)

async def publish_update(client: "Client", sent, caption: str = "") -> None:
    if not is_update():
        return
    chat_id = get_update_chat_id()
    if chat_id is None:
        print("UPDATE_CHANNEL_ID not set; skipping self-update metadata.", flush=True)
        return
    try:
        version = get_app_version()
        build_timestamp = int(os.environ.get("BUILD_TIMESTAMP") or "0")
        if version is None or build_timestamp <= 0:
            raise ValueError(f"missing version ({version}) or build timestamp ({build_timestamp})")
        if sent[0].chat.id != chat_id:
            # The fork re-parses copied captions from plain text, which would drop the
            # changelog's formatting; hand it the original HTML caption instead.
            captions = [""] * (len(sent) - 1) + [caption]
            sent = await client.copy_media_group(chat_id, sent[0].chat.id, sent[0].id, captions=captions)
        matched = match_variants(sent)
        # The app shows the text of the message the metadata points at: the notes post, or
        # failing that the last album message, which carries the caption.
        changelog_id = await send_update_notes(client, chat_id) or sent[-1].id
        newest_id = changelog_id
        for build_label, _ in VARIANTS:
            posted = await client.send_message(
                chat_id,
                get_update_metadata(UPDATE_TAGS[build_label], version[0], version[1], build_timestamp,
                                    matched[build_label].id, changelog_id),
                parse_mode=ParseMode.DISABLED,
            )
            newest_id = max(newest_id, posted.id)
        print(f"Published self-update metadata for {version[0]} to {chat_id}.", flush=True)
    except Exception as e:
        # The APKs are already delivered; a broken update post must not fail that.
        print(f"::warning::self-update metadata not published: {e}", flush=True)
        return
    try:
        await prune_updates(client, chat_id, newest_id)
    except Exception as e:
        # Pruning is housekeeping; the next publish retries it.
        print(f"::warning::old update posts not pruned: {e}", flush=True)

def parse_update_post(text: str):
    # Returns (tag, referenced message ids, rank) for an update post this script wrote,
    # or None for anything else in the channel. The app offers the highest rank.
    for tag in UPDATE_TAGS.values():
        prefix = f"#{tag} "
        if text.startswith(prefix):
            try:
                payload = json.loads(text[len(prefix):])
                refs = [int(v) for v in payload["document"].values()] + [int(payload["message"])]
                rank = (int(payload["version_code"]), int(payload["build_timestamp"]))
            except (ValueError, KeyError, TypeError, AttributeError):
                return None
            return tag, refs, rank
    return None

def is_apk_post(message) -> bool:
    name = getattr(getattr(message, "document", None), "file_name", None) or ""
    return name.endswith(".apk")

def is_notes_post(message) -> bool:
    return (getattr(message, "text", None) or "").startswith(NOTES_HEADING + "\n")

def find_prunable(messages, keep: int = KEEP_UPDATES) -> list[int]:
    # Every package must still have `keep` builds left; the cutoff is the oldest
    # message any kept update post points at, so a kept build never loses its
    # APK or changelog. Only APK posts, this script's update posts and its notes posts
    # below the cutoff are returned. A notes post is told by its own heading, not by who
    # points at it, so nobody else's message goes and one left by a failed run does.
    # APKs go only if an update post names them: the channel may also be the chat that test
    # builds are sent to. "Newest" is the app's order, since an older build can post later.
    posts, named = {}, set()
    for m in messages:
        parsed = parse_update_post(getattr(m, "text", None) or "")
        if parsed:
            tag, refs, rank = parsed
            posts.setdefault(tag, []).append((rank, m.id, refs))
            named.update(refs)
    if len(posts) < len(UPDATE_TAGS) or any(len(p) < keep for p in posts.values()):
        return []
    cutoff = None
    for entries in posts.values():
        entries.sort(reverse=True)
        oldest_kept = min(min(refs + [mid]) for _, mid, refs in entries[:keep])
        cutoff = oldest_kept if cutoff is None else min(cutoff, oldest_kept)
    return sorted(
        m.id for m in messages
        if m.id < cutoff and (
            (is_apk_post(m) and m.id in named)
            or parse_update_post(getattr(m, "text", None) or "")
            or is_notes_post(m)
        )
    )

async def prune_updates(client: "Client", chat_id: int, newest_id: int) -> None:
    messages = []
    for start in range(1, newest_id + 1, 200):
        batch = await client.get_messages(chat_id, list(range(start, min(start + 200, newest_id + 1))))
        messages.extend(m for m in batch if m and not getattr(m, "empty", False))
    prunable = set(find_prunable(messages))
    oldest = time.time() - MAX_DELETE_AGE
    doomed = [m.id for m in messages if m.id in prunable and m.date and m.date.timestamp() > oldest]
    for i in range(0, len(doomed), 100):
        await client.delete_messages(chat_id, doomed[i:i + 100])
    print(f"Pruned {len(doomed)} old update posts from {chat_id}; "
          f"{len(prunable) - len(doomed)} are too old for a bot to delete and need deleting by hand.", flush=True)

def get_client(bot_token: str):
    return Client(
        "helper_bot",
        api_id=api_id,
        api_hash=api_hash,
        bot_token=bot_token,
        sleep_threshold=SLEEP_THRESHOLD,
        parse_mode=ParseMode.HTML,
    )

async def main():
    bot_token = argv[1]
    chat_id = argv[2]
    client = get_client(bot_token)
    await client.start()
    sent, caption = await deliver(client, bot_token, chat_id)
    await publish_update(client, sent, caption)
    if metadata_chat_id:
        await send_metadata(client, metadata_chat_id)
    await client.stop()

if __name__ == "__main__":
    from asyncio import run
    run(main())
