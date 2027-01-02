"""What's-new text for the in-app update offer (#self-update).

Turns the changes landed between two dev commits into Telegram HTML: the FEATURES.md
entry of a new feature, only the added or reworded sentences of an extended one, and a one-line
title for a change its entry doesn't mention. A build with one such change and no
FEATURES.md text shows the AI summary from build_post.py, if there is one. See docs/self-update.md.

Usage: update_notes.py <base sha, may be empty> <head sha>
The AI summary, if any, comes in the AI_SUMMARY environment variable.
"""
import html
import os
import re
import subprocess
import sys
from collections import Counter
from dataclasses import dataclass

# Tags that never describe something a user sees (AGENTS.md, process-rules.yml).
INTERNAL_TAGS = {"ci", "docs", "build", "chore", "infra", "deps", "test", "release", "slug", "tag", "rc"}

# Telegram caps a message at 4096 UTF-16 units of visible text; stay clear of it.
MAX_LENGTH = 4000
MAX_TITLE = 200
# Over the limit, the oldest bullets past this many go before any feature text does.
KEEP_BULLETS = 10
NOTHING_TO_SAY = "Small fixes and improvements."

# Same shape process-rules.yml harvests.
TAG = re.compile(r"(?:^|[^A-Za-z0-9_])#([a-z][a-z0-9-]*|[0-9][a-z0-9-]*[a-z][a-z0-9-]*)", re.M)
MARKER = re.compile(r"<!--\s*#([a-z0-9-]+)\s*-->")


@dataclass
class Entry:
    title: str
    slugs: frozenset
    prose: str
    images: tuple = ()


@dataclass
class Change:
    """One landed PR, with the FEATURES.md entries on either side of it."""
    title: str
    slugs: list
    before: list
    after: list
    commit: str = ""
    number: str = ""  # the PR's, when the subject carries one


def clean_prose(body: str) -> str:
    body = re.sub(r"<!--.*?-->", "", body, flags=re.S)
    body = re.sub(r"<img\b[^>]*>", "", body)
    lines = [line.strip() for line in body.split("\n") if not line.lstrip().startswith("|")]
    return re.sub(r"\n{3,}", "\n\n", "\n".join(lines)).strip()


def parse_features(text: str) -> list:
    entries = []
    for block in re.split(r"^(?=#{1,3} )", text.replace("\r\n", "\n"), flags=re.M):
        if not block.startswith("### "):
            continue
        heading, _, body = block.partition("\n")
        title = re.sub(r"<!--.*?-->", "", heading[4:]).strip()
        entries.append(Entry(title, frozenset(MARKER.findall(heading)), clean_prose(body),
                             tuple(re.findall(r'<img\b[^>]*\bsrc="([^"]+)"', body))))
    return entries


def find_entry(entries: list, wanted: Entry):
    for entry in entries:
        if entry.slugs & wanted.slugs:
            return entry
    return next((entry for entry in entries if entry.title == wanted.title), None)


def split_sentences(paragraph: str) -> list:
    return [s for s in re.split(r"(?<=[.!?])\s+(?=[A-Z*`\"(])", paragraph) if s]


def added_prose(old: Entry | None, new: Entry) -> str:
    """The sentences of `new` that `old` doesn't have, paragraphs kept."""
    if old is None or not old.prose:
        return new.prose
    known = {s for p in old.prose.split("\n") for s in split_sentences(p)}
    paragraphs = []
    for paragraph in new.prose.split("\n"):
        fresh = [s for s in split_sentences(paragraph) if s not in known]
        if fresh:
            paragraphs.append(" ".join(fresh))
    return "\n".join(paragraphs)


def clean_title(message: str) -> str:
    lines = [line.strip() for line in message.splitlines() if line.strip()]
    if len(lines) > 1 and lines[0].startswith("Merge pull request "):
        lines = lines[1:]
    title = lines[0] if lines else ""
    title = re.sub(r"\s*\(#\d+\)$", "", title)
    title = re.sub(r"(\s+#[a-z0-9-]+)+$", "", title)
    if len(title) > MAX_TITLE:
        title = title[:MAX_TITLE].rstrip() + "…"
    return title[:1].upper() + title[1:]


def pr_number(message: str) -> str:
    subject = message.split("\n")[0].strip()
    found = re.search(r"\(#(\d+)\)$", subject) or re.match(r"Merge pull request #(\d+) ", subject)
    return found.group(1) if found else ""


def to_html(markdown: str) -> str:
    # Code spans are cut out first, so a * inside one isn't read as emphasis.
    parts = re.split(r"`([^`\n]+)`", markdown)
    for i, part in enumerate(parts):
        part = html.escape(part, quote=False)
        if i % 2:
            parts[i] = f"<code>{part}</code>"
            continue
        part = re.sub(r"\[([^\]]+)\]\([^)\s]*\)", r"\1", part)
        part = re.sub(r"\*\*(\S(?:[^*\n]*\S)?)\*\*", r"<b>\1</b>", part)
        parts[i] = re.sub(r"\*(\S(?:[^*\n]*\S)?)\*", r"<i>\1</i>", part)
    return "".join(parts)


def visible_length(text: str) -> int:
    plain = html.unescape(re.sub(r"<[^>]+>", "", text))
    return len(plain.encode("utf-16-le")) // 2


def clean_summary(summary: str) -> str:
    """The model's HTML cut down to simple formatting, or "" if it isn't the list we asked for."""
    text = re.sub(r"<br\s*/?>", "\n", summary.replace("\\n", "\n"))
    text = re.sub(r"<(?!/?(?:b|i|u|s|code)>)/?[a-zA-Z][^>]*>", "", text)
    text = re.sub(r"\n{3,}", "\n\n", text).strip()
    still_open = []
    for closing, tag in re.findall(r"<(/?)(b|i|u|s|code)>", text):
        if not closing:
            still_open.append(tag)
        elif not still_open or still_open.pop() != tag:
            still_open = ["broken"]
            break
    if still_open:
        text = re.sub(r"</?(?:b|i|u|s|code)>", "", text)
    if "```" in text or "**" in text:
        return ""
    return text if "•" in text and visible_length(text) <= MAX_LENGTH else ""


def visible_changes(changes: list) -> list:
    return [c for c in changes if not c.slugs or not set(c.slugs) <= INTERNAL_TAGS]


def build_notes(changes: list, limit: int = MAX_LENGTH, summary: str = "") -> str:
    """`changes` run oldest to newest. `summary` is the AI's account of the newest one."""
    described, bullets = [], []
    visible = visible_changes(changes)
    for change in visible:
        # The slug a change uses most is the feature it is about.
        ranked = [slug for slug, _ in Counter(change.slugs).most_common() if slug not in INTERNAL_TAGS]
        touched = []
        for slug in ranked:
            entry = next((e for e in change.after if slug in e.slugs), None)
            if entry and entry not in touched:
                touched.append(entry)
        news = []
        for entry in touched:
            old = find_entry(change.before, entry)
            if added_prose(old, entry):
                news.append((entry, ""))
            elif old is None:
                # Landed as a bare heading, its prose still to come: the title stands in.
                news.append((entry, change.title))
        if news:
            described.extend(news)
        elif change.title:
            named = touched and ranked[0] in touched[0].slugs
            bullets.append((touched[0].title if named else "", change.title))

    sections = []
    if changes:
        base, final = changes[0].before, changes[-1].after
        seen = []
        # Read the text off the final state: a later change may have reworded it again.
        for found, title in described:
            entry = find_entry(final, found)
            if entry is None or entry in seen:
                continue
            seen.append(entry)
            old = find_entry(base, entry)
            text = added_prose(old, entry) or title
            if text:
                is_new = old is None or not old.prose
                sections.append((is_new, to_html(entry.title), to_html(text)))
        sections.sort(key=lambda s: not s[0])

    # The model mostly describes the newest PR, so with more than that to tell, or with feature
    # text it would repeat, the titles are the complete list.
    if bullets and not sections and len(visible) == 1 and visible[0] is changes[-1]:
        summary = clean_summary(summary)
        if summary:
            return summary

    # Over the limit: old bullets, then the prose from the last section up, then the
    # other bullets, then whole sections.
    kept, with_text, shown = len(sections), len(sections), len(bullets)
    while True:
        notes = render(sections[:kept], with_text, bullets[len(bullets) - shown:], len(bullets) - shown)
        if visible_length(notes) <= limit or not (kept or shown):
            return notes
        if with_text and shown <= KEEP_BULLETS:
            with_text -= 1
        elif shown:
            shown -= 1
        else:
            kept -= 1


def render(sections: list, with_text: int, bullets: list, hidden: int) -> str:
    blocks = []
    for i, (is_new, title, text) in enumerate(sections):
        heading = f"{'✨' if is_new else '🔧'} <b>{title}</b>"
        blocks.append(f"{heading}\n{text}" if i < with_text else heading)
    if bullets or hidden:
        lines = ["🐛 <b>Fixes and tweaks</b>"]
        for feature, title in bullets:
            prefix = f"<b>{to_html(feature)}:</b> " if feature else ""
            lines.append(f"• {prefix}{to_html(title)}")
        if hidden:
            lines.append(f"• …and {hidden} more")
        blocks.append("\n".join(lines))
    return "\n\n".join(blocks) or NOTHING_TO_SAY


def git(*args) -> str:
    return subprocess.run(["git", *args], check=True, capture_output=True, encoding="utf-8").stdout


def features_at(commit: str) -> list:
    return parse_features(git("show", f"{commit}:FEATURES.md"))


def load_changes(base: str, head: str) -> list:
    reachable = base and subprocess.run(
        ["git", "merge-base", "--is-ancestor", base, head], capture_output=True).returncode == 0
    commits = git("rev-list", "--reverse", "--first-parent", f"{base}..{head}").split() if reachable else []
    if not commits:
        # First build, a re-run, or an unreachable base: describe the head alone.
        commits = [git("rev-parse", head).strip()]
    changes = []
    for commit in commits:
        message = git("log", "-1", "--format=%B", commit)
        # A squash lists its commits in the body; a merge keeps them on its second parent.
        body = message + git("log", "--no-merges", "--format=%B", f"{commit}^1..{commit}")
        changes.append(Change(clean_title(message), TAG.findall(body),
                              features_at(f"{commit}^1"), features_at(commit),
                              commit, pr_number(message)))
    return changes


if __name__ == "__main__":
    sys.stdout.reconfigure(encoding="utf-8", newline="\n")
    print(build_notes(load_changes(sys.argv[1], sys.argv[2]), summary=os.environ.get("AI_SUMMARY", "")))
