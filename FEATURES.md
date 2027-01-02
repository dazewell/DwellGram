# DwellGram features

Extra bits I've added on top of [NagramX](https://github.com/risin42/NagramX). Most are on out of the box. Where something has a setting, I've said so.

<!-- House style: an entry is a definition, not a writeup. Max 70 words of prose
     under the ### heading (images and tables don't count); most sit around 35.
     What it does and where it is, then its setting and default. No edge cases,
     no failure behaviour, no rationale. Extending a feature means folding it
     into the existing entry and re-counting, never a second heading. -->

## Chats and privacy

### Direct message search filters <!-- #dm-search-filters -->

Search ordinary one-to-one cloud chats by date range and sender from the search filter menu. Choose Anyone, Me, or the other person, alongside text and message-type filters. Dates include whole local days. Day and month wheels scroll continuously. Filters start clear and reset when search closes.

### Per-chat time zones <!-- #timezones -->

Set a time zone for any personal chat or group from its profile edit view. The chat header and contacts list then show the peer's local time as a clock pill; tap it for a time converter you can drop into the message box as a formatted line. Scheduling a message to a chat with a zone set adds *My time* / *Peer's time* tabs to the picker.

<img height="200" alt="time zone picker sheet listing selectable IANA time zones under a search field" src="docs/images/features/timezones-1.png" />
<img height="200" alt="chat list row showing a peer's name with a clock pill giving their local time" src="docs/images/features/timezones-2.png" />

### Customized privacy <!-- #customized-privacy --> <!-- #hide-last-message --> <!-- #hide-name --> <!-- #require-password --> <!-- #disguise-alerting --> <!-- #disguise-parity -->

Each chat's ⋯ menu has one `Chat privacy` item, all off by default. `Hide last message` previews your own text, status, unread count or message type instead. `Hide name and photo` shows initials, a made-up name or your own text with a plain photo in notifications and the header, list or both. `Require password` locks the chat. `Disguise notifications` changes their text and tap, and adds Mark as read.

<img height="260" alt="Chat privacy sheet with Hide last message and Require password switched on, a custom placeholder text row between them, and the Disguise notifications card below" src="docs/images/features/chat-privacy-sheet.png" />

### Privacy profiles <!-- #privacy-profiles --> <!-- #passcode-autolock-seconds -->

Save sets of auto-lock timeouts under Nagram Settings → Passcode and switch between them, each with its own icon and colour. Activate a profile for now, for a stretch of time, or until a specific moment; long-press the Settings tab for a quick switcher. Telegram's own auto-lock picker gains 5, 10, 15 and 30 second steps, which profiles can use too.

### Passcode setup safety <!-- #passcode-setup-safety -->

A Panic Code that matches an unlock code is a security risk, so setup now requires yours to be unique — it can't match your app passcode or any account's passcode. The setup screens also name which code you're setting (App, Panic, or Account). Codes set before this check existed may clash, so the settings screen will prompt you to re-set your Panic Code.

### Reply threads in private chats <!-- #personal-replies --> <!-- #reply-threads --> <!-- #thread-upwards --> <!-- #thread-in-chat -->

Private chats now show a reply glyph and count next to a message's timestamp, bringing group-style reply threads to 1-to-1 chats. *View Thread* in the message menu, on any reply or replied-to message, swaps the history for its whole thread, landing on the one you picked, without leaving the chat. *View in chat* on a thread message jumps to it in the real history.

<img height="150" alt="private chat message bubble showing a reply glyph and count next to its timestamp" src="docs/images/features/reply-threads.png" />

### Message bookmarks <!-- #bookmarks-300 --> <!-- #bookmarks-multiselect --> <!-- #bookmarks-chat --> <!-- #bookmarks-selection -->

*Bookmark* and *Remove bookmark* sit in the message menu and, for several messages at once, the selection bar's ⋯; up to 300 per chat. *Bookmarks* in the chat's menu, or a row in the bookmarked-chats list, opens that chat's bookmarks as a normal chat; the arrow beside each jumps to it in the chat. Off by default; enable *Bookmark* under N-Settings → Chat → Menu and Buttons → Message Menu.

### Save scope by chat type <!-- #save-scope --> <!-- #save-deleted-types -->

Tap the *Save Deleted Messages* or *Save Edits History* row under N-Settings → Experimental (the switch end still toggles it) to pick which chats it covers: private chats, public or private channels, public or private groups. For deleted messages, the arrow beside each picks which content types it keeps, such as text, photos or voice messages. Everything is on by default. Anything already saved stays viewable.

### Edits history shows what changed <!-- #edits-history-diff -->

Edits History (message menu, with *Save Edits History* on under N-Settings → Experimental) comes from NagramX. Here it ends with the current version, and each version after the first shows its change from the one before: removed words struck through, added words bold and underlined. Copy still copies the version's own text.

### Real edit date after reactions <!-- #reaction-edit-date -->

In private chats, Telegram moves an edited message's edit date to whenever someone adds or removes a reaction, so *edited at* shows the reaction instead. N-Settings → Experimental → *Keep real edit date after reactions* keeps the last real edit date this device saw and shows it. Off by default.

### Ayu Mode shortcut <!-- #ayu-mode --> <!-- #ayu-startup-fix -->

A launcher shortcut (long-press the app icon, or pin it to your home screen) that enables unlocked Ghost toggles before the passcode screen and requests offline status for all signed-in accounts. Locking online sending on still allows later online updates. On by default; switch it off under N-Settings → General → Launcher shortcuts.

### Unofficial shortcut names <!-- #shortcut-variant-prefix -->

DwellGramX puts an X in front of its own launcher shortcut names (*X Ayu Mode*, *X Video memo*, *X Text memo*, *X Camera memo*), including the entries in shortcut pickers, so both builds can sit on one phone. DwellGram keeps the plain names.

### New conversation shortcut switch <!-- #new-conversation-shortcut -->

Telegram's *New conversation* launcher shortcut can be switched off under N-Settings → General → Launcher shortcuts → Built in, for launchers that only show a few shortcuts. On by default.

### Hold messages while Ghost Mode is on <!-- #ghost-hold --> <!-- #memo-skips-hold -->

Turn on **Hold Messages** under Settings → Ghost Mode, or from the Send button's long-press menu while Ghost is on (off by default), and most plain text messages, contacts and static locations stay on this device. They wait in the chat's Scheduled list marked "Held — not sent". Turning Ghost Mode or Hold Messages off asks before releasing them; future-scheduled items keep their schedule. Memos and unsupported sends go through normally.

<img height="260" alt="the Hold Messages toggle in its Ghost Mode section with the explanatory footer beneath it" src="docs/images/features/ghost-hold-setting.png" />
<img height="260" alt="a chat's Scheduled list with three held messages, each captioned Held — not sent" src="docs/images/features/ghost-hold-scheduled.png" />
<img height="260" alt="the Send held messages? confirmation shown when Ghost Mode is switched off with messages still held" src="docs/images/features/ghost-hold-turn-off.png" />
<img height="260" alt="a bulletin reading Held — won't send until Ghost Mode is off, shown above the composer straight after a send was held" src="docs/images/features/ghost-hold-bulletin.png" />

### Ghost icon stays put under stories <!-- #ghost-icon -->

With Ghost Mode on, the ghost indicator next to the chat list title stays visible even when contacts' stories collapse the header.

### Your last seen under the Ayu Mode switch <!-- #own-last-seen --> <!-- #ayu-status-refresh -->

With Ghost Mode on, the Ayu Mode switch in the chats ⋮ menu and the Settings tab's long-press menu shows your last seen underneath, as Telegram has it for you, e.g. *seen at 14:05*. The refresh button beside it sends offline again if you are stuck online, or otherwise sets your last seen to now. Settings → Ghost Mode → *Show my last seen*, on by default.

### Ghost send warning <!-- #ghost-send-warning --> <!-- #ghost-type-warning -->

Ghost Mode hides read receipts, typing and online status, but does not hold sends by itself. With Hold Messages off, the first time you type in a chat each Ghost session you get a heads-up, and that chat then stays quiet for the session. With it on, held text, contacts and static locations use the Scheduled-list caption as feedback; unsupported sends still warn before the quiet period starts.

### Clear Message Database removes only this install's media <!-- #clear-db-own-media -->

Clear Message Database now removes only the media this install has database rows for, preventing a second install sharing the Downloads folder from having its media wiped.

### Keep a chat's messages off your watch <!-- #wear-messages -->

Each chat's Notifications screen (open a chat → its name → Notifications) has a **Show on Watch** switch under Message Preview, on by default. Turn it off and that chat's message notifications stop reaching a paired Wear OS watch, while the phone notification is unaffected. It isn't available on secret chats — set it on a forum's main chat to cover every topic.

### Per-chat settings <!-- #special-chats -->

N-Settings → *Per-chat settings* lists this account's chats that have a password, a hidden name or last message, disguised notifications, a notification profile or a time zone, with what is set under each name. Tap one to open it, change its settings or open a person's online tracking. Chats that are only muted aren't listed. With an app passcode set, the page asks for it first.

### Clean up chats <!-- #chat-cleanup -->

The chat list's ⋮ menu or N-Settings → *Clean up chats* lists private chats that are likely junk: deleted accounts, strangers you never wrote to, chats Telegram marked as spam, and bots. Switch between the main list and the Archive at the top. The ones you never wrote in start selected, except bots. Archive and mute them from the main list, delete them, or block and report them. Deleting only clears your side.

### Notification profile per chat <!-- #notification-profiles --> <!-- #notif-profile-muted -->

Each chat has a **Notification profile**: **Loud** (Telegram's usual alerts, the default), **Passive** (shade only: no status-bar icon, lock screen, sound, vibration, popup or watch) or **Muted** (Telegram's own mute, on every device). Set it on the chat's Notifications screen or with the header bell, which replaces the title's mute icon: tap to cycle, long-press to pick. Not on forum topics.

### Chat header and menu order <!-- #chat-menu-order -->

N-Settings → Chats → Chat menu, or a long-press on ⋮ in a chat, places each chat button in the Header (up to two icons), the ⋮ menu or Hidden: drag between sections, or tap to hide or restore. Alerts is the header bell or a ⋮ row. A header button that can't show in a chat appears in ⋮ instead. Changes save immediately and show once you leave.

### Message menu order and settings <!-- #message-menu-settings -->

Long-press an item in a message's menu to open the Message Menu list, also under N-Settings → Chat → Message Menu. Tap an item to show or hide it, drag to move it; *Reset order* restores the order. Long menus keep items past the first 5 under *More*; *Shorten Message Menu* in Chat settings turns that off. Items with their own long-press action, such as *Copy*, keep it.

### Notification schedule per chat <!-- #notif-profile-schedules -->

Give a chat's notification profile a schedule: in the profile picker (long-press the header bell, ⋮ Alerts, or the Notifications screen) tap **Schedule…** and add rules with days, start, end and a profile (Loud or Passive). The rule that started last wins. A manual pick lasts until the next rule starts or ends; **Outside schedule** sets the profile between rules. A clock on the bell shows a schedule is in charge.

### Timed notification profile <!-- #notif-profile-timer -->

In the profile picker (long-press the header bell, ⋮ Alerts, or the Notifications screen) tap the clock beside a profile, then pick a duration from 15 minutes to 8 hours or **Until…** a time in the next 24 hours. The profile overrides any schedule until it ends, then the schedule resumes. Picking another profile or **Cancel timer** ends it early.

### Swipe to next channel within the folder <!-- #next-channel-in-folder -->

Swiping up at the end of a channel normally jumps to the next unread channel, and once the current folder runs out it moves on to other folders and the archive. N-Settings → Chat → Channels → *Swipe to Next Within Folder* keeps it in the folder you opened the channel from. Off by default.

### Pinned actions in the folder menu <!-- #folder-menu-pin -->

Long-press the *Chats* button to pick a folder or use an action such as *Saved Messages* or *Message Triggers*. The actions stay in place at the bottom, and only the folders above them scroll. When there are more folders than fit, the list ends halfway through a row and fades out.

### Count an album as one message <!-- #album-unread-count -->

An unread album of photos, videos or files adds one to your unread numbers instead of one per item: in the chat list, topics, notifications, the app icon badge, home-screen widgets and memo screens. Turn it on in N-Settings → General → Chats → **Count Album as One Message** (off by default).

### Web messages off by default <!-- #web-messages-gate -->

Bots can send interactive HTML widgets inside messages, and their code runs on your phone. DwellGram keeps them off: a widget message shows **Web message (turned off)**, and the engine that would run it stays disabled. Turn them on in N-Settings → Chats → **Web messages** (off by default), then restart the app.

### SIM-binding diagnostics off by default <!-- #simbind-fix -->

Telegram can ask the app to report whether a SIM is present, its slot, carrier code and network type, to prepare SIM-bound accounts in countries such as India. DwellGram never sends these unless you turn on N-Settings → Experimental → Connection → **Send SIM-binding diagnostics** (off by default). When on, Telegram's server still decides whether reports are sent.

### Online tracking <!-- #status-track -->

Track when someone is online: profile ⋮ → **Online tracking** opens their page, where you switch it on. It shows each day's time online, sessions and a 7-day chart. Once tracked, tapping their last seen in a chat opens it too. An eye on their avatar marks who you track. **Active tracking** checks contacts every minute, even in the background, always on in Ghost Mode. Tracking never sets you online.

## Composer and input

### Composer toolbar <!-- #composer-toolbar --> <!-- #composer-bubbles --> <!-- #toggle-formatting --> <!-- #glass-lone-circle -->

The compose field sits in a glass text pill, with a row of action bubbles below it — Quote, Spoiler, Select All and Clear — enabled when there's text to act on. Near the length limit, an edit shows the characters left inside the field.

Style buttons (Bold, Italic, Monospace, Strikethrough, Underline, Spoiler, Quote, Code) toggle off if re-applied to styled text, here or in the selection popup.

<img height="180" alt="compose field with a phrase selected, so the action bubbles in the row below render enabled rather than greyed out" src="docs/images/features/composer-toolbar-live.png" />

### Inline code while typing <!-- #composer-inline-code -->

Monospace text in the compose field sits on a faint rounded box while you type, so you can see it's inline code before you send. Inline code, typed or sent, uses the app's own Roboto Mono, since some phone font themes turn the system monospace font into a regular one. Always on.

### Send and mic placement and size <!-- #composer-input --> <!-- #composer-send-inline -->

Send and the mic sit at the end of the composer's button row. Set *Send button* to Beside the field (Chat settings → Composer Toolbar → Panel) to raise them next to the message field while you type; under Liquid Glass a crowded row does this too. *Send button size* scales them from 75% to 125%, and their row grows to fit. Defaults: In the button row, 100%.

### Docked composer <!-- #docked-composer -->

The Material Design 3 composer can run as a flat panel edge to edge along the bottom, resting straight on the keyboard instead of floating as an island. The field, reply strip and selection buttons share one corner radius. Pick *Composer style* → Floating or Docked under Chat settings → Composer Toolbar → Panel, where the preview shows it. Defaults to Floating.

### One-row composer at rest <!-- #composer-inline-rest --> <!-- #glass-composer-fold --> <!-- #composer-rest-size -->

With the keyboard down and the compose box empty, the composer folds into one row: Leading buttons, field, Trailing buttons, mic. Opening the keyboard restores two rows. Under Material Design 3 the field and buttons match the full-size send button at any panel scale, with less padding above. Under Liquid Glass, the text pill fits between the button capsules and stretches back out as the keyboard opens.

### Composer toolbar layout editor <!-- #composer-layout --> <!-- #composer-layout-tap-toggle --> <!-- #composer-leading-2slot -->

Arrange the button row under Chat settings → Composer Toolbar → Buttons, with the preview pinned above. Place actions in Leading, Scrolling, Trailing or Hidden; Leading holds two. Tap a row in Hidden or Scrolling to move it between those sections. Hold a live toolbar button for about one second to open the editor. Panel settings are on a separate tab.

<img height="260" alt="layout editor listing draggable toolbar buttons under a Leading zone capped at two slots, a drop hint, and the start of the Scrolling zone" src="docs/images/features/composer-layout-zones.png" />

### Numbered and bullet lists <!-- #composer-lists -->

Start a line in the message field with `1.`, `*` or `-` and a space, and Enter begins the next item for you. Add or remove an item and the numbers below it update; press Enter on an empty item to end the list. Off by default; turn on *Numbered and bullet lists* under Chat settings → Composer Toolbar → Panel → Extensions.

### Attach button stays visible while typing <!-- #composer-attach-pinned -->

The attach paperclip remains visible on the toolbar even when the field is full of text, rather than swapping into the header overflow menu.

### Cursor <!-- #composer-cursor --> <!-- #composer-cursor-word --> <!-- #composer-cursor-select-all --> <!-- #composer-cursor-words --> <!-- #composer-cursor-word-drag -->

Cursor moves the caret and adjusts text selections by dragging, while keeping the whole input highlighted. Double-tap it to select the word at the caret; in word mode, hold the second tap and drag to extend by whole words. Add it under Chat settings → Composer Toolbar → Buttons, where its Cursor group sets letter or word steps and sensitivity from 50% to 200%. Defaults are hidden, letters and 100%.

### Cut, Copy, Paste buttons <!-- #composer-clipboard-actions -->

Cut, Copy, and Paste are available as composer toolbar buttons, added through the layout editor.

### Paste a URL over selected text to link it <!-- #paste-link -->

Select text in the message field and paste a URL, from the Paste menu, the toolbar Paste button, Ctrl+V or your keyboard's clipboard, and the selection becomes a link to it instead of being replaced. Only URLs starting with http://, https:// or tg:// count. Always on.

### Paste a photo into a message you're editing <!-- #edit-paste-photo -->

Paste an image while editing a message, drop it on the field or insert it from your keyboard, and it goes into that message instead of being sent separately. The photo editor opens with your text as the caption; hold Send there to hide the photo with a spoiler. Always on.

### Attach several pasted images <!-- #paste-images -->

Paste an image into the message field and the photo screen opens with your text as the caption. Paste more images into the caption there, up to 10, and Send sends them as one album. Going back drops them. If the app lock closes the screen, the next paste in that chat within an hour brings them back. Adding a second image needs Android 12. Always on.

### Composer toolbar size <!-- #composer-scale --> <!-- #composer-spacing -->

The toolbar row can be scaled from 75% to 125% in 5% steps. Its buttons sit packed close together without shrinking.

### Gap above toolbar <!-- #composer-keyboard-gap --> <!-- #composer-row-gap -->

Sets the space between the message field and the toolbar row below it. Set it from 0 to 12 dp under Chat settings → Composer Toolbar → Gap above toolbar. Defaults to 2 dp.

### Interface style <!-- #interface-style --> <!-- #composer-transparency --> <!-- #rounded-navigation --> <!-- #message-menu-blur --> <!-- #glass-header-glare --> <!-- #blur-consistency-fix -->

NagramX Settings → General → Interface Style picks Liquid Glass or Material Design 3 for the whole interface. Under MD3, Rounded navigation (off by default) highlights the whole selected tab. Blur strength (50% by default) sets how see-through every frosted panel is. It also holds typography, icons and layout options. Under Glass, on Android 13+, chats bend behind the chat-list header's lower edge; Glare effects adds a highlight there.

### Quick schedule button <!-- #quick-schedule -->

The calendar icon is a one-tap schedule shortcut, instead of long-pressing Send.

### Remembered send action <!-- #remember-send-action -->

Long-press Send or drag it in any direction to open send options. Silent, send-when-online and schedule choices repeat on later sends, with a badge showing the remembered action. Choose Send to send normally and clear the choice. Remember is on by default; long-press its menu switch for per-type and reset-on-leave options in Chat Settings → Remembered send action.

### Template messages <!-- #template-messages -->

Saved messages you can send in a couple of taps. Add the Templates button in Chat Settings → Composer Toolbar, then tap it in a chat and pick one: with an empty field it sends right away, otherwise it goes in at the cursor. Hold a template to insert it instead. Write and order them in Chat Settings → Template messages.

### Double-tap edit keeps the caret on the tapped word <!-- #double-tap-edit-cursor -->

When a double-tap edit action opens a sent text message for editing, the cursor lands on the tapped word instead of the end of the field. Tapping the blank line between paragraphs puts it at the nearest paragraph. Captions and the long-press edit menu keep their current behavior.

### Floating input controls <!-- #input-satellites -->

The floating send-column layout is gone. The glass-fill helper stays with the close button in reply, edit, forward, and link-preview panels.

### Message input text size <!-- #input-text-size --> <!-- #composer-emoji-scale -->

The text you type in the compose box has its own size, separate from chat bubbles. Set it with the Message input text size slider under Chat settings → Composer Toolbar → Panel, where the preview shows sample text at the chosen size. Custom animated emoji scale with it. Defaults to 18.

### Physical keyboard hotkeys <!-- #keyboard-hotkeys -->

Matches Telegram Desktop bindings for BT/USB keyboards. Does nothing on software keyboards. Can be disabled in settings. Style shortcuts toggle off when re-run on already-styled text, same as the Composer toolbar buttons above.

| Shortcut | Action |
|---|---|
| `Esc` | Cancel reply/edit, close search, go back |
| `Up` (empty input) | Edit last sent message |
| `Ctrl+F` | Search in current chat / chat list |
| `Ctrl+W` | Close current chat |
| `Ctrl+PgDn` / `Ctrl+PgUp` | Next / previous chat |
| `Ctrl+Alt+Home` / `End` | First / last chat |
| `Ctrl+Shift+↓` / `↑` | Next / previous folder |
| `Ctrl+0` | Saved Messages |
| `Ctrl+1`..`8` | Pinned chat 1–8 |
| `Ctrl+9` | Archive |
| `Ctrl+J` | Contacts |
| `Ctrl+L` | Lock app (when passcode is set) |
| `Ctrl+M` | Minimize app |
| `Ctrl+R` | Mark current chat as read |
| `Alt+Enter` | Schedule message (Enter confirms the picker) |
| `Alt+↑` / `↓` | Step reply target older / newer; past newest clears |
| `Alt+;` | Emoji search: type to filter, arrows to pick, Enter inserts, Ctrl+Enter sends, Esc closes |
| `↑` / `↓` / `Enter` (suggestions open) | Navigate the inline `:emoji` / `@` / `#` / `/` autocomplete; keep typing to filter, Enter inserts the highlighted one |
| `Ctrl+B` / `I` / `U` / `K` | Bold / italic / underline / link |
| `Ctrl+Shift+X` / `M` / `P` / `N` | Strikethrough / monospace / spoiler / plain |
| `Ctrl+Shift+.` | Quote (works at cursor without a selection too) |

### Cite <!-- #cite -->

Select text in a message and tap *Cite* to drop it into your input box as a quote block, right where your cursor is. Unlike a regular Reply, it just becomes part of what you're typing, letting you cite multiple messages and answer each one in place in a single draft.

<img height="180" alt="composer preview of quoted text pulled in from a message via Cite" src="docs/images/features/cite.png" />

### Audio reply timestamps <!-- #voice-reply-timestamp -->

Reply to a voice message or audio track while it plays and the current position, like *1:23*, goes into your draft, so the other side knows which part you mean. It only appears once playback passes the first minute of a message longer than a minute. Always on.

### Wider voice messages <!-- #voice-message-width --> <!-- #voice-message-touch-fix -->

Voice messages stretch across most of the chat width, even for short recordings. Outgoing messages leave extra room for selection checkboxes. Transcriptions use the same width as playback. Playback controls stay on the button and waveform, leaving the space below for reactions and swipe to reply. Always on.

### Scheduled message triggers <!-- #reschedule --> <!-- #eventschedule --> <!-- #reschedule-order -->

Selected scheduled messages show pick numbers, which *Send Now* follows; *Reschedule* spreads them from a base time and interval, in pick or current order. *Send on event*, in the schedule picker or *Reschedule*, sends early when a chosen message type or text arrives, up to 5 minutes later. It works in the background, with a permanent notification while armed. Presets save setups. Chats nav ⋯ → *Message Triggers* lists them.

<img height="260" alt="bulk Reschedule sheet with a base time, per-message interval, and a delay slider" src="docs/images/features/reschedule.png" />
<img height="260" alt="Send on event trigger editor with By message type and Or by text collapsible sections" src="docs/images/features/trigger-editor.png" />
<img height="260" alt="Message Triggers list showing armed triggers with their message-type and text conditions" src="docs/images/features/message-triggers-list.png" />
<img height="260" alt="the Presets card listing one saved preset by name with a summary of its conditions, above a Save current as preset row" src="docs/images/features/trigger-presets-card.png" />

### Cancel on reply <!-- #follow-up -->

Schedule a message with *Cancel on reply* on, and it is not sent if they answer first. You can limit it to message types or text; in groups, anyone's message counts. A cancelled message stays in Scheduled Messages, faded and moved about a year ahead, and a banner in the chat leads to it until you reschedule or delete it. If your phone is offline, the message is still sent.

### Self-destruct on interaction <!-- #self-destruct -->

*Self-destruct*, in your own message's menu in private chats and groups, deletes it once someone reacts, replies directly, or time runs out. You keep a copy marked deleted, unless deleting only for you. It can wait up to 5 minutes, replace the text or photo, or add a signature (off by default). Tap its line to change it. Chats nav ⋯ → *Self-Destruct Messages* lists armed ones. Needs a connection.

### Upcoming scheduled message banner <!-- #scheduled-message-banner -->

When scheduled messages in a chat are due within five minutes, a line at the top of the chat shows how many there are and when the next one sends. It also shows messages cancelled by a reply. Tap it to open Scheduled Messages at the message it is about. On by default; turn it off under N-Settings → Chat.

### Send in their morning <!-- #send-in-morning -->

In chats with a time zone set, when it is night there (22:00 to 07:00) and you have typed something, a button above the message box reads *03:12 for Anna · Send at 09:00*. Tap it to schedule the text for that time, or ignore it and send as usual. Long-press it to choose another morning time for all chats. On by default; turn it off under N-Settings → Chat.

### Countdown after scheduling <!-- #scheduled-countdown -->

After you schedule or reschedule a message, a bulletin says how long until it sends, such as *Sends in 3 days, 11 hours and 2 minutes*. When you schedule several at once, like an album or a forwarded set, it counts to the first. Always on.

### Remember the schedule offset <!-- #schedule-remember -->

Tap the bookmark icon in the schedule picker to remember your schedule offset — new messages then default to that offset instead of 10 minutes ahead. Reschedule and Edit schedule pickers get the same delay slider, but keep opening on the message's existing time unless you drag it. Turn the bookmark off to revert to normal behavior.

### Schedule picker shortcuts <!-- #schedule-quick-picks --> <!-- #schedule-wheel-bounds -->

The schedule picker's month wheel, left of the days, jumps whole months, keeping the day and time. The day wheel stays inside that month, and no wheel loops past its ends. `:00` `:30` `:59` pills sit beside the minutes. Pills above the wheels offer the next round hour, midnight, noon and other set times within 24 hours, in the peer's zone on the *Peer's time* tab. Always on.

### Status and unread count in the scheduled header <!-- #scheduled-header-status --> <!-- #scheduled-header-unread -->

The Scheduled messages header keeps the chat's subtitle: online, last seen or typing for a person, members and online count for a group, subscribers for a channel. A pill after the title counts the chat's unread messages, grey when muted. Always on.

### Tidier scheduled selection bar <!-- #scheduled-selection-toolbar -->

When you select messages in the scheduled view, the top bar keeps just Send Now, Reschedule, and Delete, tucking Copy and Forward into the overflow menu.

<img height="90" alt="scheduled-view selection toolbar showing Send Now, Reschedule, Delete and an overflow menu" src="docs/images/features/scheduled-selection-toolbar.png" />

### Forward scheduled messages <!-- #scheduled-forward --> <!-- #scheduled-reply-fix -->

Telegram's forward API cannot forward a message that hasn't been sent yet. The selection bar's ⋯ → Forward re-sends the picked scheduled messages instead, so they arrive as new scheduled messages, keeping their replies to the originals across cloud chats. Media must be in the app's cache to be re-sent. Polls, locations, and contacts cannot be forwarded this way.

### Repost as Copy <!-- #repost-reply --> <!-- #repost-spread --> <!-- #scheduled-reply-fix --> <!-- #send-when-online-spread -->

*Repost as Copy* comes from NagramX — turn it on in settings (it's off by default) and it re-sends a message without a "Forwarded from" header. Copies keep the original reply and quote, and offer to delete the originals once sent. A scheduled *NoQuote* forward replying to something is re-sent as a copy too; several are spaced three minutes apart, or sent one by one with *Send when online*.

<img height="150" alt="Reposted as a copy confirmation bar with a Delete action for the original messages" src="docs/images/features/repost-copy.png" />

### Stash <!-- #stash -->

*Stash*, in the message menu or the selection bar's ⋯, moves messages into this chat's Scheduled list: pick a time and they're re-sent there without a sender, several spaced three minutes apart. Then, like *Repost as Copy*, a bar offers to *Delete* the originals for 15 seconds, following you into Scheduled while you check; letting it go keeps them. Off by default; turn it on under N-Settings → Chat → Message Menu.

### Share as image <!-- #message-image -->

Select messages, then ⋯ → *Share as image* for a picture of real bubbles, albums included. Tap a photo's thumbnail to leave it out. For part of a message, select its text and pick *Share as image* there. Toggle sender name, reactions and reply, choose background and theme, then copy, send or share. The message menu and text toolbar items are under N-Settings → Chat → Message Menu.

### Pin or number several messages at once <!-- #bulk-actions -->

Select messages to *Pin all* (applies your pin choice to the whole selection) or *Reply with numbers* to create an indexed table of contents via numbered replies.

<img height="260" alt="chat with several messages replied-to in sequence, each carrying a small index number" src="docs/images/features/bulk-actions.png" />

### Fullscreen message input <!-- #fullscreen-input --> <!-- #collapsing-header -->

Tap the chevrons, or swipe up on the composer toolbar, to grow the input up to the chat header. Swiping is on by default, under N-Settings → Chat → Composer Toolbar.

*Collapse chat header*, in N-Settings → Chat, off by default, thins the header to one line meanwhile: name, time zone pill and a short status like *1½h ago*. Buttons and the pinned message move into ⋮; a playing track keeps its pause.

<img height="260" alt="message input expanded to fill the space between the chat header and the keyboard, with a text formatting row along the bottom" src="docs/images/features/fullscreen-input-on.png" />

### Messages stay put when the keyboard opens <!-- #keyboard-hold -->

Turn on *Keep chat still when keyboard opens* under N-Settings → Chat, and the keyboard and the emoji panel no longer scroll the chat. If they would cover the message you're replying to or editing, the chat moves up just enough to keep it in view. At the very bottom of a chat, when you're not replying, it still moves up. Off by default.

### Don't lose typed text on an accidental back <!-- #discard-guard --> <!-- #attach-caption-guard -->

A swipe-back gesture while composing a scheduled or edited message will hold and prompt for confirmation so you don't accidentally discard it. Unsaved text in these states also survives an app-lock or if you minimize and return to the app. Captions typed for photos, videos or files come back in the message box after an app-lock (every photo's, with *Caption each photo separately* on); the attachment must be picked again.

## Media and camera

### Caption each photo separately <!-- #album-caption -->

Each photo or video in the attach sheet keeps its own caption; the sheet's caption field edits the first one's. One caption shows under the album; several show only when each photo is opened. Turn on *Caption each photo separately* under N-Settings → Chat → Media; off by default.

### Recording mode hint <!-- #media-tooltip-repeat -->

The hint that explains how to switch between voice and round-video recording appears only a few times, then stays out of your way.

### Video message playback modes <!-- #video-playback-modes -->

A button in the player bar cycles how round video messages play — play once, play all, or repeat one.

### Back-to-back voice auto-play <!-- #back-to-back-voice -->

With *Back-to-Back Only*, the next voice or round video message plays only if nothing else sits between it and the one that ended — a text, photo or your own reply stops playback. Service messages and dates don't count. N-Settings → Chat → Media → *Play Next Voice Message*: Always (default), Back-to-Back Only, or Never.

### Keep playing while recording <!-- #watch-while-recording -->

Voice messages, music and round video messages keep playing when you start recording a voice or video message, and a round video keeps its floating circle on screen. Use headphones, or the mic picks up the sound. N-Settings → Chat → Media → *Keep playing while recording*, off by default.

### Mute video messages <!-- #video-mute -->

A mute button next to the playback-mode toggle silences round video messages.

### Closed captions on video messages <!-- #video-cc -->

A CC button above the transcribe button provides live, line-by-line captioning over the video. Providers that return timings (Groq, Cloudflare) get captions that line up exactly with the speech; others get evenly-paced text. Captions only ever come from a transcription you explicitly ask for, so they never trigger unasked transcriptions or use surprise API credit.

<img height="260" alt="round video message playing with its caption line rendered in a bubble below it" src="docs/images/features/video-cc-playback.png" />

### External microphone toggle in video message popup <!-- #external-mic -->

When camera mode is set to Ask, the camera choice popup has an External Microphone toggle to record through a headset instead of the built-in mic.

### Infinite video message <!-- #infinite-video -->

*Infinite Recording* stitches 60-second round video message segments end to end instead of stopping at the usual cap. Toggle it from the camera overlay while recording — off by default, and unavailable during slow mode, paid messages, secret chats, or view-once. N-Settings → Chat → Camera → Video Messages → *Infinite Recording cap* sets the limit to 10 (default), 15, 20, 30, 60 minutes, or Unlimited.

### Retry for stopped video messages <!-- #video-retry -->

Tapping a video message while it uploads stops the upload instead of deleting the recording. It stays in the chat with retry arrows in the middle, even after a restart, and another tap sends it again. A video message that failed on its own gets the same arrows. To delete one, hold it and choose from the menu. Works for round and spoiler video messages, always on.

### Spoiler video messages <!-- #spoiler-video-messages -->

A Spoiler button sits beside flash in the round video recorder, and in the Video Memo pill. Turn it on while recording or in the preview, and the take goes out as a square video hidden until tapped. Every new recording starts with it off, and it can't be combined with Infinite Recording or view-once. N-Settings → Chat → Camera → Video Messages → *Show spoiler button*, on by default.

### Warning before a round video message hits its limit <!-- #video-limit-warning -->

Round video recordings warn you before they end. Configured via N-Settings → Chat → Camera → Video Messages, you get a light warning buzz 5 seconds before the cutoff, and a medium cutoff buzz when it actually lands.

### Send a gallery video as a video message <!-- #gallery-round-video -->

Select one video in the attachment gallery and choose *Send as video message* from ⋯, or hold Send in the gallery or full-screen viewer. Drag or pinch to frame the circle, trim up to 59 seconds and tap to pause. *Play Once* is available in the same chats as for recorded video messages.

### Video Messages settings <!-- #round-video-unify -->

Chats and story replies use the same video message recorder. N-Settings → Chat → Camera → *Video Messages* groups camera, recording, vibration and quality settings. Turn on *Use Camera2* to choose the output resolution, camera resolution and bitrate. They default to 480p, High and 1.2 Mbps.

### Smoother video message zoom <!-- #video-zoom -->

The round video camera has zoom stops under the circle, with the selected stop inset inside the strip. Tap one to jump, or hold and slide to fine-tune on a ruler. The flip button sits above the view-once button. Turn on N-Settings → Chat → Camera → Video Messages → *Use Camera2* (off by default) to use supported rear lenses.

### Front flash brightness for video messages <!-- #front-flash-brightness -->

Turn on the flash while recording a round video with the front camera and a pill grows up above the flash button. Drag it to set how bright the screen flash is, from 30% to full. It starts at full and keeps your last setting for the next recording.

### Scrub the video message preview <!-- #video-scrub -->

The preview you get after recording a round video message has a playback cursor you can drag to scrub through the video.

<img height="90" alt="post-recording preview strip with a discard button, a filmstrip carrying a draggable playback cursor at its midpoint, and a send button" src="docs/images/features/video-scrub-preview.png" />

### Bigger recorder pause and once buttons <!-- #recorder-controls -->

The pause button and the view-once "(1)" toggle are larger and lifted slightly higher off the send button to prevent accidental sends.

### Consistent recorder control colors <!-- #recorder-colors-fix -->

The camera flip, zoom, flash and infinite recording controls in the video message recorder share the Pause and view-once colors. The front-flash brightness slider uses the same palette.

### Video message gestures <!-- #video-hold-send -->

Tap a hands-free video message to pause or resume. Hold until it buzzes and release to send, or slide off to cancel. Swipe vertically to zoom or horizontally to switch cameras. N-Settings → Chat → Camera → Video Messages → *Recording gestures*, on by default.

### Compact video message recording <!-- #compact-video-recording --> <!-- #compact-video-resize --> <!-- #compact-video-position -->

A round video can record as a small circle docked in a corner, so you can keep using the chat. Pinch it with two fingers to resize it, or drag both fingers to move it to another corner; both are remembered. The button above the flip button collapses or expands it mid-recording. The *Compact Recording* toggle in the camera choice popup (off by default, remembered) starts recordings from it collapsed.

### Don't lose an unsent video message <!-- #video-draft-guard --> <!-- #video-pause-grace -->

A round video message you've recorded but haven't sent survives backing out of the chat, switching apps mid-recording, or the chat locking behind a passcode — the clip waits in the preview, trimmed the way you left it, for up to a day. After a teardown it returns as the trim strip and send button, not the round preview. A pause under two seconds (wireless Android Auto) won't stop recording.

### Video and text memo shortcuts <!-- #video-note-shortcut --> <!-- #text-memo-shortcut --> <!-- #text-memo-photos --> <!-- #text-memo-big-video --> <!-- #memo-shortcut-picker -->

Turn on *Video memo shortcut* or *Text memo shortcut* under N-Settings → General → Launcher shortcuts (off by default) and long-pressing the icon offers *Video memo*, a hands-free round video on the chosen *Camera*, or *Text memo*, a message box with photos and videos up to 1 GB that keeps unsent text as the chat's draft. Both go to Saved Messages or your *Recipient*, even locked. Shortcut Maker-style apps list them too.

### Text and video memo signature <!-- #text-memo-signature --> <!-- #text-memo-signature-editor -->

Turn on *Text memo signature* under N-Settings → General → Launcher shortcuts → Memo signature to sign text and captions from Text memo, or *Video memo signature* to sign video memos: a reply to the memo (to an Infinite Recording series' first clip), or a spoiler memo's caption. Both are off by default. *Edit signature* opens a formatting editor with a preview. *Reset to default* restores the italic quote “sent from memo”.

### Memo recipient status <!-- #memo-recipient-status --> <!-- #camera-memo-status -->

A text memo shows *online* next to its label, and an unread badge, when your *Recipient* is online or has messages you haven't read. A video memo recorded while the app is locked shows both at the top of the screen. Switch either off with *Show online status* and *Show unread messages* under N-Settings → General → Launcher shortcuts → Recipient and status. Both on by default.

### Camera memo screen <!-- #camera-memo --> <!-- #video-memo-screen --> <!-- #camera-memo-zoom --> <!-- #camera-memo-controls -->

Pick the video memo's screen from two previews under N-Settings → General → Launcher shortcuts: *Chat*, the usual round recorder, or *Camera screen*, a 4:3 viewfinder with zoom stops, flash, infinite recording and view-once. Tap a zoom stop to jump; hold or slide to fine-tune. The shortcut then reads *Camera memo* with a dark icon. *Chat* by default.

### Custom file names for saved media <!-- #custom-file-names -->

Turn on *Custom File Names* (N-Settings → General → Storage) to save videos, voice, and round messages under the message's send date and time — `20260101_173812.mp4` by default — instead of Telegram's generic `video.mp4`. The setting's dialog lets you customize the pattern with `{date}`, `{time}`, and `{name}` (the sender's original filename), with a live preview as you type. Saved photos are unaffected.

### Black corners on saved round videos <!-- #round-video-black-corners -->

Round videos you save to disk (select them, then *Save to downloads*) come out pure black outside the circle, instead of whatever corners the sender's app baked in. The saved copy is re-encoded; the one in Telegram stays as it was. N-Settings → General → Storage → *Black Corners on Saved Round Videos*, on by default, Android 10 and up.

### App name on recorded round videos <!-- #round-video-wordmark -->

Round videos you record carry the app's own name, DWELLGRAM or DWELLGRAMX, curved along the bottom-right edge of the circle where Telegram's recorder put TELEGRAM. Always on.

### Send a muted gallery video as a real video <!-- #silent-video -->

Muting a video in the gallery editor before you send it used to force it into a low-quality looping GIF. Now the quality button stays live after you mute — tap it once and the clip becomes an ordinary silent video instead, sent at a quality you pick from the usual SD/HD sheet, with a real duration and scrubber. Unmute and mute again to go back to GIF.

## Transcription

### Whisper transcription controls <!-- #whisper-transcription -->

The Whisper (Workers AI) provider settings have options to skip silent audio and disable previous context to prevent repeated or made-up phrases.

### Groq transcription provider <!-- #groq-transcription-provider -->

A fast, free voice-to-text option that runs Whisper on Groq. Audio uploads have a 25 MB ceiling on the free tier.

### On-device transcription provider <!-- #on-device-transcription -->

Transcribe voice and round video messages offline with Telegram's speech models, free and private. Pick On-device under Voice-to-Text Conversion › Provider, or from Retry with…. Without Premium, Auto uses it when no cloud key is set, and a cloud provider you pick always wins over it. Secret chats always transcribe on the device.

### Search voice messages by what was said <!-- #transcript-search -->

Searching in a chat or from the chat list also finds voice and round video messages by the words in their transcripts, with the matching part highlighted. It covers messages already transcribed on this phone; searching never starts a transcription. Secret chats, a search across all of a forum's topics, and Saved Messages tag searches aren't covered.

### Retry or switch a transcription provider <!-- #transcribe-retry -->

If multiple providers are configured, the Retry option on a transcription becomes "Retry with…". You can also long-press the transcription button on a voice or round video message to stop a running attempt and open the provider list.

<img height="220" alt="Retry with... menu listing the configured transcription providers" src="docs/images/features/transcribe-retry.png" />

## Appearance

### Extera themes <!-- #extera-themes -->

Extera Light and Extera Dark bring [exteraGram](https://github.com/exteraSquad/exteraGram)'s look to DwellGram. The design is exteraSquad's. Only the palettes were rebuilt here — reverse-engineered rather than copied, and shipped as Monet-token theme assets — so the look, and the credit for it, stay theirs.

<img height="260" alt="chat rendered in the Extera Light theme" src="docs/images/features/extera-light.png" />
<img height="260" alt="the same chat rendered in the Extera Dark theme" src="docs/images/features/extera-dark.png" />

### Gboard themes <!-- #gboard-themes --> <!-- #gboard-composer-shades --> <!-- #gboard-folder-strip -->

Gboard Light and Gboard Dark are Extera Light and Extera Dark with the composer and emoji panel painted in Gboard's keyboard background color, so the composer runs into the keyboard without a seam. With the MD3 composer, the input field takes the letter keys' color. Gboard Light's pages, sheets and chat wallpaper are pure white, with grey incoming bubbles. Pick them under Chat Settings; Android 12 and newer.

### Monet wallpaper pattern <!-- #monet-pattern-tile -->

You can apply a chat pattern over your live Material You color. Turn it off by opening the tile and clearing the pattern.

<img height="260" alt="chat background pattern tinted with the current Material You accent color" src="docs/images/features/monet-pattern.png" />

### Ribbon app icons <!-- #ribbon-icons -->

Three launcher icons drawn for the fork, not recoloured stock art: a strip folded into a chat bubble, with a cut end at the top right and a folded tail. *Ribbon* is amber on graphite, *Ribbon Dawn* warm cream, *Ribbon Amber* dark on amber. Pick one under Chat Settings → App Icon; all three carry a themed-icon layer. DwellGramX (Unofficial) starts on Ribbon Amber; DwellGram (Official) starts on Blue.

### Fixed app icon matches the build's default <!-- #app-icon-fallback -->

On DwellGramX (Unofficial), the app's fixed system-level icon — the one Android shows in the app switcher, permission dialogs and the notification header — is the *Ribbon Amber* art the build also starts on. DwellGram (Official) keeps its usual Blue icon. This icon is fixed at build time, so it does not follow your Chat Settings → App Icon choice.

### Centered chat title <!-- #title-pill-fix -->

The chat title and its status line sit centered in the action bar, in a pill that hugs the text rather than spanning the bar. Forum topics get the same rounded ends as any other chat. N-Settings → General → Interface Style → *Use Centered Title*, off by default, with options for everywhere, chats only, or settings screens only.

### Shorter last-seen time <!-- #seen-at -->

In English, a person's status reads **seen 1½h ago 14:05** or **seen 2mo ago Oct 03 14:05** instead of "last seen …". The age is in minutes for the first hour, half hours for the first day, then calendar days and months. As time passes, only the changed digits roll over, in the time zone pill too. Long statuses are cut in the middle. Always on.

### Pinned message and player in one row <!-- #combined-pinned-player -->

When music, a voice message or a round video plays in a chat with a pinned message, the two bars share one row: a shortened pinned message on the left, the player on the right, its progress line across both. Chat Settings → Combine pinned message with player, off by default.

### Open a voice message from the player <!-- #voice-player-message -->

Tapping the compact player while a voice message plays returns to that message, even after switching chats. Music playback still opens the full player.

### Connection status as icon <!-- #connection-icon -->

With N-Settings → General → *Connection Status as Icon* on, Waiting for network, Connecting, Connecting to proxy and Updating stop replacing header text. The chat list keeps its title and shows a small pulsing icon after it. In a chat, the status line stays and a ringed badge on the avatar's top-left corner, mirroring the auto-delete timer, shows the state. Off by default.

### Chat photo header background <!-- #header-avatar-bg -->

A chat can show its photo behind the Material Design 3 chat header and pinned bar. The chat's ⋮ menu → *Header background* opens a sheet to position the photo and set opacity, blur, tint, gradient and scrim. Status bar icons follow the photo; *Header text* and *Pinned bar text* (also the player's) pick light or dark text per theme. Off by default; in Glass the sheet links to Interface Style.

### Stacked bulletins <!-- #bulletin-stacking -->

Another bulletin that appears while the Stash bar or the scheduling countdown is up sits above it instead of replacing it, and each bar can be swiped away on its own. Always on.

### Pinned settings <!-- #pinned-settings -->

Long-press most settings in N-Settings and choose *Pin to Settings* to put a shortcut to one on the main Settings screen, under N-Settings. Tap it to jump to the setting, long-press to unpin; tap the *Pinned settings* header to fold the list. Up to eight pins, and nothing shows until you pin one.

### Settings backup <!-- #settings-backup -->

*Export Settings* in N-Settings also saves per-chat settings such as chat privacy, notification profiles, group time zones and header backgrounds, plus privacy profiles and trigger presets. *Import Settings* restores them for each signed-in account and leaves chats missing from the file alone. *Include per-chat settings* in the export dialog is on by default. The app passcode, secret chats and cloud backup are not covered.

### Search all N-Settings <!-- #settings-search -->

The search on the Settings tab and the one inside N-Settings find the settings of every N-Settings screen, including switches in folded groups. Tap a result to go to that setting; a folded group opens by itself. Capital letters don't matter. Switches inside popup menus aren't listed, but the menus themselves are. Always on.

### News tab <!-- #news-tab -->

Telegram's News feed of channel posts gets a tab right of Chats, in place of Contacts; while it shows, Settings stays where the Calls tab would go. Sponsored posts never appear. N-Settings → General → Interface Style → *Show News Tab*, off by default. It appears only on accounts Telegram offers News to, by default Premium ones.

### Delete a downloaded emoji set <!-- #emoji-pack-delete -->

Long-press a downloaded set under N-Settings → Chat → Emoji sets to delete it from the device, then tap the row to download a fresh copy. Deleting the set in use switches back to the default emoji. Always available.

## Updates

### Self-update from staging builds <!-- #self-update --> <!-- #update-interval -->

The app offers each new staging build with what's new. Tap × on the chat list's update banner to hide it for 3 hours to 7 days or skip that build; a newer build or *Check for Updates* brings it back. Tap the version at the bottom of Settings for *Check for Updates*, *Update Channel* and *Check Interval*, 3 hours by default. Off by default; set *Update Channel* to Staging.

<!-- Retired entries, plus sync-reconciliation and superseded feature slugs that have no catalog entry of their own.
     The behaviour still ships; it is documented in README instead of here.
     Slugs kept so old commits stay greppable and the catalog check keeps passing. -->
<!-- #nagram-sync -->
<!-- #tab-outline -->
<!-- #dazegram-icons -->
<!-- #update-checks-off -->
<!-- #metadata-channel-off -->
<!-- #solid-themes -->
<!-- prose reference to PR 662 in an #interface-style commit body, read as a tag -->
<!-- #662-style -->
<!-- The Transcription entries above were split from one commit tagged #transcribe-retry;
     #whisper-transcription and #groq-transcription-provider are new slugs for that split. -->
