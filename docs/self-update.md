# Self-update (`#self-update`)

The app's inherited updater (NekoX's `UpdateHelper`) reads a Telegram channel.
It now reads a channel you own, and only staging builds are posted to it.

## How it works

1. **Build.** `staging.yml` passes the `UPDATE_CHANNEL_ID` and
   `UPDATE_CHANNEL_USERNAME` repo variables to Gradle, which bakes them into
   `BuildConfig` together with a per-package tag: `updateOfficial` for
   `org.telegram.messenger.beta`, `updateUnofficial` for `nekox.messenger`. Both
   legs now share one build timestamp from the `resolve` job.
2. **Publish.** `Tools/scripts/upload.py` sends a test build's APK album to
   `HELPER_BOT_TARGET`. For a **staging** build of `dev` only (a push, or a dispatch on `dev`;
   never a `build-apk` test build or a dispatch on another branch) it:
   - sends the album, caption included, to the update channel;
   - sends `HELPER_BOT_TARGET` one rich message with the same two files inside. If Telegram
     refuses it, or the two chats are the same one, that chat gets the album instead;
   - posts the update notes as their own message (see below);
   - posts one message per package:
     `#updateOfficial {"version":"13.1.1-abc1234","version_code":1266,"build_timestamp":…,"message":<notes msg id>,"document":{"arm64-v8a":<APK msg id>}}`.
   A failure here is a warning in the run log; the APK delivery itself never fails on it.
3. **Check.** On resume (at most once per *Check Interval*, 3 hours by default) or on
   *Check for Updates*, the app searches the channel for its own tag and offers
   the newest post whose `version_code` is higher, or equal with a newer
   `build_timestamp`. The APK and notes come from the posts it points at. A
   saved pending update is dropped on launch once the installed build's own
   timestamp has caught up with it (the timestamp rides in the update's `id`).

Update Channel in Settings is **Off** or **Staging**, Off by default. A build
with no channel baked in (local, `ci.yml`, a fork) shows it greyed out as
Unavailable, as before. Emoji packs and link-preview rules still read nothing.

## Update notes

`Tools/scripts/update_notes.py` writes what the offer shows, from the changes
landed since the last successful `dev` build:

- a feature whose `FEATURES.md` entry is new: the whole entry, or the PR title
  while the entry is a bare heading;
- a feature whose entry grew: only the added or reworded sentences;
- anything else: the PR title, after the feature's name when a `#slug` has an
  entry. So PR titles should read well to a user.

A build with a single visible change and no new `FEATURES.md` text shows the AI's
account from the `#rc` post instead. With several changes the titles stay, since
the model mostly describes the newest PR. They also stand in when there is no
usable summary.

Changes tagged only with internal tags (`#infra`, `#docs`, `#ci`…) are left out.
Each notes post starts with "What's new in this build"; pruning knows its own posts
by that line. If the notes can't be built, or posted within a minute, the offer shows the APK caption instead.
A phone that skipped builds sees the notes of the newest one only. Preview them
from a full clone:

```powershell
python Tools/scripts/update_notes.py <older-sha> <newer-sha>
```

## The post with the APKs

`Tools/scripts/build_post.py` writes it before the upload. Both kinds end with their hashtag.

- **`#test`** (a PR build, or any branch but `dev`): PR, commit hash, title, and the commits new since that branch's
  last build. No AI.
- **`#rc`** (a `dev` build): the AI retells the **For users** block of each landed PR (form:
  `.github/PULL_REQUEST_TEMPLATE.md`), one item per `###` heading, and sees nothing else of that
  PR. Kind, name and every path under *Where* are copied from the block, not written by the AI.
  The block is read when the build is posted, so it can still be corrected until then.
  If the AI skips a thing, the block's own first paragraph stands in. A PR whose commits carry
  only internal tags (`#ci`, `#infra`…) is never read. A PR without the block only logs a warning: the AI then works from the PR's whole text, its
  commits, `FEATURES.md` and new `strings_nax.xml` labels, and a path they don't spell out is
  dropped.

The `#rc` post is a rich message: sections that fold, a new feature's screenshots from its
`FEATURES.md` entry, and both APKs. Telegram apps from before June 2026 and the web view of the
channel don't show its text. The caption version of the same text goes with the album.

With no usable AI answer the `#rc` post carries the update notes above. If the script fails,
the APKs go out with the title and links only.

## What you need to do

1. **Create a channel.** Public is strongly recommended: the app resolves it by
   username, so any of your accounts can check without having opened it. A
   private channel works only for accounts that have joined and opened it.
   Making a public channel private later frees its username: run the script
   with only `-ChannelId` to clear the variable. Builds that still carry the
   old name reject it once someone else takes it, since the resolved channel
   must match the built-in id.
   Using the existing `HELPER_BOT_TARGET` chat is fine too; then nothing is copied.
2. **Add the helper bot** (the one behind `HELPER_BOT_TOKEN`) as an admin with
   *Post messages* and *Delete messages of others*. After each publish it removes all
   but the newest two builds. Telegram never lets a bot delete a message older than 48
   hours, so a build replaced later than that stays until you delete it by hand; the
   log says how many. Leave the emoji files and the `#emojiv2` post alone.
3. **Set the variables.** They were created with placeholders (`0` and `-`),
   which keep the feature off. Put the real values in:

   ```powershell
   .\.github\scripts\setup-self-update.ps1 -ChannelUsername <username> -CheckBot
   ```

   That resolves the id, confirms the bot can post, and sets both variables.
   Without a username, pass `-ChannelId -100…` instead. `-Disable` puts the
   placeholders back. Or set them by hand under *Settings → Secrets and
   variables → Actions → Variables*.
4. **Ship one staging build** (merge anything to `dev`, or dispatch
   `staging.yml` on `dev`). Builds made before step 3 have no channel and can't
   update themselves, so install this one by hand once.
5. **Turn it on** in each install: Settings → Update Channel → Staging. An
   install that had Release or Beta picked before is already on.

## Checking it

- The `Upload staging` job log ends with
  `Published self-update metadata for <version> to <chat id>.`
- The channel holds two `#update…` posts after the APKs.
- An installed build from the previous staging run offers the new one from
  *Check for Updates*; the newest one says it is up to date.

Signing is unchanged: Android only installs an update signed with the same
key, so a wrong APK in the channel can't replace an install.
