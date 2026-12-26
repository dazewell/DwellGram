# UI → code map

"When the user taps X, the code that runs is Y." Re-verify the citation
before relying on it — see the README.

## Panel blur uses separate captured and static sources

The chat-list factories need three sources: Glass, frosted, and static colour.
The single-source factory constructor uses the capture even with blur off;
the explicit factories now select static colour instead
(`DialogsActivity.java:2868-2876`; `BlurredBackgroundDrawable.java:783-787`).
Glass navigation and folder/search panels use the account/theme blur gate and
configured strength (`BlurredBackgroundProviderImpl.java:26-32,138-153`).
The chat header, tag strip and gift-note composer also consume the strength
(`BlurredBackgroundProviderImpl.java:333,423,515`).

Main navigation requests its capture using the active height and margin, then
converts into each child root's coordinates (`MainTabsActivity.java:1460-1476`).
Hardcoding the old 56dp/8dp capture misses the top 12dp of Material's 64dp panel
with a 12dp margin, in both Rounded and plain navigation.

Chats uses its own capture pipeline, so it retains the parent capture callback
itself and notifies navigation after source geometry is captured
(`DialogsActivity.java:14715-14716,14756-14760,14773-14777`). The parent recording
expands the available child source parts; without this notification, an initial
recording with no parts can remain colour-only. The callback is cleared on both
view clearing and fragment destruction (`DialogsActivity.java:3177-3185`).

Strength maps to tint alpha in one place (`NaConfig.kt:1802-1806`), linearly
from 1.0 at 0 to 0.10 at 100 (50 = 0.55). Without Liquid Glass, Chats records rows at 1/8 scale; its suppressor is
scroll-aligned so a see-through panel does not shimmer while scrolling (`DialogsActivity.java:2856-2857`).
The MD3 navigation part gets a 12dp blur instead of 40dp, since only thin row
text passes under it (`DialogsActivity.java:14750-14754`; `DownscaleScrollableNoiseSuppressor.java:503-513`). **Disproven:** an
"opaque" Material navigation at strength 50 is not a capture bug; a device probe
showed fill alpha 191 with an eligible, attached GlassSourceRenderNode, and the
40dp blur of mostly white rows reads as solid under a 75% tint.

*(Established 2026-12-12, `#blur-consistency-fix`; black band, scroll shimmer and navigation transparency confirmed on device 2026-12-15.)*

## The chat's panels sample `GlassCaptureSourceCanvas`, not upstream's noise suppressor

On Android 12 and later with chat blur on (otherwise the panels draw the
wallpaper source and nothing is captured), every frosted or glass panel in a
chat (header, composer, strips, buttons) draws
one of two sources over one shared capture, refreshed in
`invalidateBlurCaptures` (`ChatActivity.java:55123`). The fork swapped the capture
class there (`ChatActivity.java:3014`): upstream's
`DownscaleScrollableNoiseSuppressor` shrinks the list 4-8 times on a grid fixed
to the screen, so the last slow pixels of a fling change which texels a bright
bubble lands on and the whole blur pulses. `GlassCaptureSourceCanvas` moves its
grid with the scroll (`GlassCaptureSourceCanvas.java:192`).

An overscroll is a second cause. The system stretches the list as one picture
with plain linear sampling, so shrinking it aliases, and the look jumps when the
stretch ends and rows are drawn one by one again. Capturing in full size while
an edge is stretched avoids both (`ChatActivity.java:55141`).

The stretched picture also ends at the list's bounds, and at the screen's top
while the list has clip bounds. Rows drawn one by one go on past both, so a long
bubble under the header blinked dark along the status bar at each bounce.
`drawListImpl` drops the clip and adds the rows' outer parts
(`ChatActivity.java:20606`).

The frosted node is cut to whole downsampled pixels inside the root. The chat
has wallpaper under it, so the cut would show as a sharp strip at the edges;
`setCoveredOverscan` moves the top and bottom cuts off screen and widens the
node over the rest at the right edge
(`GlassCaptureSourceCanvas.java:132`), which needs the list to go at least one
downsampled pixel past the screen (`ChatActivity.java:3016`).

A capture node that leaves the render tree loses its recording. The suppressor
had its own recovery in `GlassEngine`; here the canvas reports it through
`setOnDisplayListLost` (`GlassCaptureSourceCanvas.java:114`), or the panels could
come back without blurred messages after a covered chat returns.

*(Established 2026-12-24, `#blur-consistency-fix`; the steady header confirmed on device the same day, the bounce blink from the code.)*

## Interface Style writes the existing Liquid Glass flag and gates MD3 panels

NagramX Settings → General's Interface Style row opens
`InterfaceStyleActivity` from `NekoGeneralSettingsActivity`
(`NekoGeneralSettingsActivity.java:182-183`). The page does not own a second
style enum: `InterfaceStyleController.isMaterialDesign3()` derives MD3 from the
existing Liquid Glass setting and support gate
(`InterfaceStyleController.java:17-18`). The page writes Liquid Glass with
`LiteMode.toggleFlag(...)` and reloads the interface
(`InterfaceStyleActivity.java:454-460`).

The shared Blur strength row is visible in both styles because composer glass
already consumes it (`InterfaceStyleActivity.java:323-325,610-617`;
`ComposerGlassProvider.java:91,105`; `NaConfig.kt:1630-1635`). MD3 is one
switch: every MD3 surface reads `InterfaceStyleController.isMaterialDesign3()`
directly, and the five per-area Apply to toggles that used to sit under it were
removed (`#interface-style`, md3-single-switch); their old pref keys are left
unread, and a backup carrying them is skipped by `SettingsBackupHelper`'s type
check. Rounded navigation is MD3's only sub-option; it shows in the Main tabs
section while MD3 is selected and the bar isn't hidden
(`InterfaceStyleActivity.java:357-359`; `NaConfig.kt:1624-1629`).
`COMPOSER_STYLE_AVAILABLE` now gates only the docked layout
(`InterfaceStyleController.java:21-26`). The Panel colors row, Match
Classic and Day header color, shows only on MD3 with Classic or Day selected as
the day theme and defaults off (`InterfaceStyleActivity.java:327-331`;
`NaConfig.kt:1636-1641`); its render path is the next entry.

MD3 panel dividers are gone (removed 2026-11-26). The hairlines under the
chat-list header, the chat header and the docked composer took four draw-order
fixes, and the chat-list one was also hiding a rounding bug. The player panel's
`-14` layout margin is converted by `LayoutHelper.createFrame` as `dp(-14)`, and
`dp()` rounds up (`LayoutHelper.java:101`; `AndroidUtilities.java:2692-2697`),
so on a fractional density it is a pixel smaller than `dp(14)`. The surface
subtracted `dp(14)` and stopped one pixel short of the panel. It now uses
`dp(-14)` (`DialogsActivity.java:6907-6914`). When a formula mirrors a layout
margin, round it the way the layout did.

Chat/action-bar surfaces use the existing account-aware
`topPanelChatActivity(...)` colour logic, but `ChatActivity` calls the
chat-only `chatHeaderPanel(...)` wrapper so MD3 can also remove glass
stroke/shadow without changing Community/Admin/SearchTags users of the generic
provider (`BlurredBackgroundProviderImpl.java:197-220`;
`ChatActivity.java:5394`). `ActionBar` still stays in glass mode for title and
status layout, but the chat-only setup flag makes MD3 draw the main glass
drawable full-bounds and suppress the separate back/menu pills
(`ActionBar.java:207,242-245`, `:2387-2464`).

Dialogs MD3 is owned by `DialogsActivity.ContentView`, not by each row.
`getDialogsTopSurfaceColorKey()` selects the pre-Glass theme role for normal and
Search modes, while `drawChild(...)` paints one translucent frosted surface
above scrolling rows and below the top controls when the RenderEffect source is
available; unsupported or blur-disabled paths retain the opaque fallback.
`updateContextViewPosition()` supplies its animated tab extent, trimmed by the
same `dp(5)` the list's top padding subtracts, and not by the search field's
tab lift, since rows start there in both states at rest (during animations the surface is the shorter of the two) (`DialogsActivity.java:2181-2194`)
(`DialogsActivity.java:592-601`, `:949-990`, `:6849-6918`). That trim leaves a
gap above a visible player or location panel: its flat background starts at the
panel's `dp(21)` top padding less its `-14` layout margin, 5 dp past the trimmed
surface with folder tabs and 7 dp without them. While a panel shows, the surface extends to the panel top instead
(`DialogsActivity.java:5072`, `:5881`, `:6907-6914`). Like
ChatActivity's MD3 panel, it drops the card's 11dp side padding, so the player
runs full width (`DialogsActivity.java:5071-5072`). The
search/folder rows do not install their own MD3 backgrounds; search-type tabs
keep only a full-bounds child clip, the search field keeps its rounded control
background, and the independently animated temporary panel reuses the same
dialogs provider (`DialogsActivity.java:4970-4991`, `:5072-5078`,
`:5422-5434`; `SearchTabsAndFiltersLayout.java:15-59`;
`BlurredBackgroundProviderImpl.java:75-95`).
Chat-side strips use the same chat-header flag through `ChatActivity` and the
component flat hooks (`ChatActivity.java:8629-8638`, `:9907-9913`,
`:11165-11168`, `:52168-52176`;
`ChatActivityTopPanelLayout.java:37-89`;
`DialogsActivityTopPanelLayout.java:36-82`; `TopicsTabsView.java:485-498`).
Pinned-message content uses explicit MD3 keylines at creation and at both
runtime image/no-image updates. Its close, list, progress and action states
also derive their drawn trailing edge from the header avatar keyline while
retaining the clickable icons' 36×48dp targets; Liquid Glass keeps the original
geometry (`ChatActivity.java:12723-12730`, `:12832-12955`,
`:30986-31014`).

Chat header and tag-search providers use the same shared blur-strength alpha
for translucent MD3 surfaces and fall back to opaque theme roles below the
RenderEffect/API/blur gate (`BlurredBackgroundProviderImpl.java:235-292`;
`NaConfig.kt:1589-1592`). The filter-tab tonal pill remains a separate
follow-up slice.

*(Established 2026-09-22, during `#interface-style`.)*

## What still draws Glass under MD3, by provider

MD3 is only "Liquid Glass off" (`InterfaceStyleController.java:17-19`). That
flag drops the refraction shader and nothing else
(`ChatActivity.java:3092-3100`; `MainTabsActivity.java:437`), so any surface
whose provider never reads an `apply*()` gate keeps the frosted pill, white
stroke and shadow. The MD3 surfaces are the ones whose provider branches on a
gate: `dialogsTopPanel`, the chat header chain, `emojiViewButton` and
`mainTabsBottomNavigation` (`BlurredBackgroundProviderImpl.java:40-55`,
`:75-95`, `:107-120`, `:235-292`), plus `ComposerGlassProvider` and
`Md3ButtonColorProvider`. The main FAB is never glass.

Converting a surface to MD3 drops the stroke and the glass tint, not the blur.
On API 31+ with chat blur on, an MD3 surface is frosted at the Blur strength
alpha (`BlurredBackgroundProviderImpl.java:44-45`, `:79-80`, `:252-253`;
`ComposerGlassProvider.java:89-91`). It is opaque when blur is off, and in a
chat, also when no frosted source existed at chat open: blur can be turned on
mid-chat, and the factories then wrap the raw wallpaper
(`ChatActivity.java:3112-3113`; `ComposerMd3Surface.java:236-246`). The
composer's opaque `ROLE_COMPOSER` fill is not the reference to follow, because
under MD3 `ComposerMd3Surface` paints the frosted island instead.

`messageMenuBackground`, `scrimMenuBackground` and `bulletin` are gated on
`isMaterialDesign3()` and go flat under MD3 Buttons
(`BlurredBackgroundProviderImpl.java:213-214` message menu, `:225`/`:234-235`
scrim menu, `:524` bulletin) — they are not examples of the "no gate" factories
below, despite having sat in that list (`#interface-style`). Their caller lists
are kept since they're still useful:

- `messageMenuBackground` (`:204-219`): the message menu
  (`ChatActivity.java:5379`, `:35004`; `ProfileActivity.java:4151`) and the
  reactions bar (`messageMenuReactionsBackground`, `ChatActivity.java:36127`).
- `scrimMenuBackground` (`:221-240`): about 17 call sites, including the
  app-wide `ItemOptions.java:1635`, `ScrimOptions`, `ContentPreviewViewer`,
  `AvatarPreviewer` and the poll and to-do item menus.
- `bulletin` (`:520-540`): `ChatActivity.java:33527` and
  `GiftMessageBottomSheet.java:479`.

These factories have no gate. Their callers are what still looks like Glass:
- The plain `topPanelChatActivity` (`:223-225`, `:240-242`, never flat) has
  one caller left, `SearchTagsList.java:125`, and only for a premium layout
  that already exists when the factory is set. That is the profile shared-media
  path (`SharedMediaLayout.java:3827`), not the chat's tag strip, which gets a
  gated provider at `ChatActivity.java:10005`.
- Done (S2): the screens with the chat-style header use `chatHeaderPanel`
  and pass their real frosted-source flag. Recent actions and the
  deleted-messages and history screens also pass the flat 4th `setupGlass`
  argument, as `ChatActivity.java:5479` does
  (`ChannelAdminLogActivity.java:1159`, `NekoDelegateFragment.java:182`).
  Create and Edit community don't (`CommunityCreateActivity.java:108`,
  `CommunityEditActivity.java:163`). They are back-only bars over a hero
  avatar 36dp below the status bar, which a 56dp flat bar would cover, so under
  MD3 the back pill just loses its rim and shadow. The Recent actions bottom
  bar uses `ComposerGlassProvider.channelButtons` (`ComposerGlassProvider.java:191`,
  `ChannelAdminLogActivity.java:1494`). That bar is ROLE_BUTTON, opaque under
  Buttons, and keeps `bottomPanelChatActivity` otherwise. Using
  `chatHeaderPanel` rather than `chatHeaderSurface` is deliberate: Match Classic
  and Day header stays chat-only, as it is for the report-mode chat, because
  these screens don't push its foreground colours. A menu built before
  `setupGlass` keeps glass margins of -5dp a side (`ActionBarMenu.java:659-669`),
  so a flat bar shifts it by -5dp rather than 0 (`ActionBar.java:292-294`).
  Otherwise the end icon sits 5dp too close to the edge, which is easy to see on
  a single search icon. That leaves it in the stock slot, centred 24dp from the
  edge, while Back's is 27dp. On the plain-title deleted-messages and history bars
  that still read as touching the edge, so they add 4dp of menu end padding
  (`NekoDelegateFragment.java:183-187`). It is padding rather than translation
  because `ActionBar.java:1324` rewrites the translation when search opens or
  closes.
- `topPanel` (`:69-83`): profile shared media (`SharedMediaLayout.java:3727`,
  `:3776`, `:3827`) and bookmarks (`BookmarkManagerActivity.java:635`).
  `inputFieldDialogActivity` (`:443-445`) is an alias for it, kept only for any
  caller that isn't gated. (The Calls/forum-topics banners and the attach
  sheet's audio search field/`SelectAudioAlert`, both formerly listed here,
  are done — see the S7 entry below.)
- `mainTabs` (`:21-35`): no caller is left ungated as of S9 below. Its two
  remaining direct callers, `MainTabsActivity.java:484` and
  `MainTabsPreviewCell.java:114`, already branch on `isMaterialDesign3()`
  themselves and use it as their own glass-off side; `StarGiftPreviewSheet`'s
  tab selector is a `GlassTabsView` subclass (`StarGiftPreviewSheet.java:918`),
  not a `mainTabs()` caller, and its model/backdrop/pattern pill was gated
  separately under S8 (`StarGiftPreviewSheet.java:422`, PR #672).
- Done (S6, #interface-style): the attach sheet tab bar and the statistics
  tabs call a new gated overload, `sheetTabsBottomNavigation`
  (`BlurredBackgroundProviderImpl.java:62-67`), falling back to `mainTabs()`
  when Bottom navigation is off and otherwise returning
  `mainTabsBottomNavigation()`'s material; radius and padding stay each
  bar's own. Each `GlassTabView`'s selector also follows the switch:
  `setNavigationIndicator()` picks `NAVIGATION_INDICATOR_ROUNDED` when
  Rounded navigation is on, else `NAVIGATION_INDICATOR_MD3`, else unchanged
  Glass - the same three-way choice `MainTabsActivity` makes for the real
  tabs. The MD3 indicator's alpha (`GlassTabView.java:174`) and its
  attach-sheet-open-animation scale clamp (`:190-193`) are shared with the
  real nav's own provider; the Rounded indicator draws nothing itself
  (`GlassTabView.dispatchDraw()`'s `NAVIGATION_INDICATOR_ROUNDED` guard) -
  the highlight is drawn by the container, below. Statistics also forces
  `MainTabsLayout.setFillWidth()` under MD3 or Rounded, the same mechanism
  the real nav uses to fit labels under the indicator's text-size budget.

  Rounded navigation's whole-tab sliding highlight is reused, not rebuilt,
  wherever the container already supports it. Statistics' `tabsView` is a
  real `MainTabsLayout` driven by its own `ViewPagerFixed`
  (`StatisticActivity.java`), so it calls `setRoundedNavigation()` directly
  and a new `updateRoundedSelector()` mirrors
  `MainTabsActivity.updateRoundedSelector()` (`MainTabsActivity.java:996-1013`)
  call-for-call off this fragment's own `ViewPagerFixed` hooks (tabs index
  1:1 with pager positions here, no `indexToPosition` indirection).
  `MainTabsLayout` gained one addition for this, `setRoundedSelectorHeight()`
  (`MainTabsLayout.java:98-112`; 0 keeps the real nav's own floating-64dp-panel
  formula; Statistics overrides to its own fixed 48dp tab height, the same
  2x4dp inset off a different base).

  The attach sheet has no `MainTabsLayout`/`ViewPagerFixed` to reuse (a
  tap-only `RecyclerView` of variable-width buttons), so
  `com.dazewell.gram.helpers.AttachRoundedSelector` mirrors the real nav's
  material (18% `key_glass_tabSelected`, a stadium) and its slide (540ms
  `CubicBezierInterpolator.EASE_OUT_QUINT`, `ViewPagerFixed.scrollToPosition()`'s
  own duration/easing) without the container to drive it from. Hooked at
  `ChatAttachAlert.showLayout()` (every tab switch's one chokepoint) and
  drawn inside `buttonsRecyclerView.dispatchDraw()`, not the wrapper, so its
  existing outline clip applies to the highlight too (its edge fade doesn't -
  that's a separate `drawChild` saveLayer per child, drawn after). Every
  frame re-resolves "the selected button" via
  `ChatAttachAlert.findSelectedAttachButton()` (`:1201-1209`, reads
  `GlassTabView.isTabSelected()` rather than `AttachButton`/`AttachBotButton`'s
  different id schemes), never holding a `View` across the slide, since the
  row can scroll or the adapter can rebind mid-animation. The attach sheet's
  own open-animation alpha/scale (`ChatAttachAlert.java`'s `ATTACH_ALERT_PROGRESS`
  property; `GlassTabView.java:542-554` `attachScale`) feeds the highlight's
  own paint alpha and a matching `canvas.scale`, with an explicit
  `buttonsRecyclerView.invalidate()` alongside them - setting a child's alpha
  or scale invalidates that child, not the parent that draws the highlight.
- Done (S9, #interface-style): the Telegram 13.2.2 sync (#676) added a third,
  previously-ungated `mainTabs()` caller - `MediaActivity`'s own-stories tab
  bar (posted/archived, the Stories/media screen opened from a profile),
  `MediaActivity.java:336` (was `mainTabs(getResourceProvider())`, now
  `sheetTabsBottomNavigation(currentAccount, ...)`). It is a real
  `MainTabsLayout` of two `GlassTabView`s, so it gets the same treatment as
  Statistics' bar above rather than the attach sheet's tap-only one:
  `setRoundedNavigation()`/`setRoundedSelectorHeight()` called directly
  (`MediaActivity.java:317-326`), `setNavigationIndicator()` per tab
  (`:330`), and a `updateStoriesRoundedSelector()` mirroring
  `StatisticActivity.updateRoundedSelector()` off this screen's own
  continuous drag signal, `SharedMediaLayout.onTabProgress(float)`
  (`MediaActivity.java:393-408`, called from `:677`) rather than a
  `ViewPagerFixed` hook - there are only ever the two stories tabs, indexed
  1:1 with that progress value, so no `indexToPosition` lookup is needed; it
  clears back to the resting `findSelectedTab()` draw at either end
  (`:398-400`), same as `StatisticActivity.onScrollEnd()`. This bar's parent
  is `WRAP_CONTENT`-width (`MediaActivity.java:340`'s `LayoutHelper.createFrame`),
  unlike Statistics' `MATCH_PARENT` wrapper, so `setFillWidth()` needs its own
  `setMaxWidth()` cap (`:307`) rather than reusing Statistics' - without it,
  `MainTabsLayout.onMeasure()`'s equal-cell split under MD3 would divide the
  bar's whole `AT_MOST` width (the screen) between the two tabs instead of a
  320dp pill. Checked the other two `mainTabs()` callers the same sync
  touched, `MainTabsPreviewCell` and `MainTabsActivity` - both already branch
  on `isMaterialDesign3()` themselves before calling `mainTabs()` as
  their own glass-off side, so neither bypasses the gate; see the corrected
  `mainTabs` bullet above for why `StarGiftPreviewSheet` was never one of
  these callers either.
- The chat's @mention and bot-command panels moved to
  `ComposerGlassProvider.ROLE_SUGGESTIONS` (`ChatActivity.java:4287`), gated on
  MD3.
- Done (S8): `premiumButton` and `shadow` are gated on `isMaterialDesign3()` in
  place (PR #671). The gift note sheet's input island and under-keyboard
  panel moved to a new `giftNoteComposerPanel`, gated on `isMaterialDesign3()`
  instead (dazewell's call: the gift note sheet's input panel is the chat
  composer under another name) — split out of `bottomPanelChatActivity`
  rather than gating it in place, because `ComposerGlassProvider
  .channelButtons()`'s fallback to `bottomPanelChatActivity()` (the Recent
  actions bottom bar, `:138-140` above) depends on that factory staying
  plain glass whenever Buttons is off, regardless of Composer's setting;
  `bottomPanelChatActivity` itself is back to its pre-S8, ungated form.
  `giftNoteComposerPanel` is the gift note sheet's input island and
  under-keyboard panel (`GiftMessageBottomSheet.java:171`, `:173`, a panel,
  so it still frosts at `interfaceStyleBlurAlpha()` when chat blur is on and
  the API is ≥ 31). The confirm pills on Settings → Name colour
  (`PeerColorActivity.java:1842`), Premium preview
  (`PremiumPreviewFragment.java:935`) and the gift-selection sheet
  (`SelectGiftsBottomSheet.java:226`, buttons, so fully opaque instead), and
  the resale filter chips (`ResaleGiftsFragment.java:287`, `:310` — `shadow`
  sets no background, so only its rim is dropped; the shadow stays, because
  the chips' own fill is nearly the same white as the screen behind them and
  the shadow is their only edge). Every bare
  `BlurredBackgroundColorProviderThemed(resourcesProvider,
  key_windowBackgroundWhite)` site repo-wide was swapped to
  `Md3ButtonColorProvider` plus `Md3ButtonColorProvider.elevate()` (PR #672):
  My Profile's Add-post/Save buttons (`ProfileActivity.java:3630`), the
  gifts-tab pill (`ProfileGiftsContainer.java:1294`), the wallet card's send
  pill (`ProfileWalletCardDialog.java:232`), and the gift customization
  model/backdrop/pattern tab selector (`StarGiftPreviewSheet.java:422`).
  `SendGiftSheet.java:264`'s outgoing-message bubble preview and the Stories
  sites (`PeerStoriesView.java:549`, `CaptionContainerView.java:157`, `:165`)
  use the same themed-white construction but are message/Stories previews,
  not buttons, so they were left out.
- Done (S7, #interface-style): `BlurredBackgroundProviderImpl` gained two new
  overloads of `topPanel` — `attachSheetSearchPanel(currentAccount, rp,
  frostedSourceAvailable)` (panel/frost-rule) for the attach sheet's Audio
  search field (`ChatAttachAlertAudioLayout.java:519`) and `SelectAudioAlert`'s
  search field (`SelectAudioAlert.java:238`), and `attachSheetPill(rp)`
  (opaque, never frosted) for the gallery fast-scroll circle/tag bubble
  (`ChatAttachAlert.java:4204`). `attachMenuSearch` is gated in place instead
  (both its callers — `ChatAttachAlertContactsLayout.java:549`,
  `ChatAttachAlertQuickRepliesLayout.java:445` — are in scope). The attach
  header's own local `colorProvider` (`ChatAttachAlert.java:4210-4243`, never
  shared) gets an `isMaterialDesign3()` branch after its existing bot-webapp
  override, which still wins unconditionally. The File layout's search sits
  inside that same header `ActionBar` (`ChatAttachAlertDocumentLayout.java`
  uses the stock `ActionBarMenuItem` search-expand, not a separate provider),
  so it needed no code of its own. `ChatAttachAlertAudioLayout`'s
  `topPanelLayout` is the call/live-location banner (`FragmentContextView`),
  not search chrome. It was first matched to `dialogsTopPanel` +
  `setFlatBackground`, PR #662's flat treatment of the identical banner in
  `CallLogActivity`/`TopicsFragment` — wrong here: dazewell's device test on
  #674 found a flat `actionBarDefault` band looks out of place among the
  attach sheet's other pill-shaped panels. It stays a rounded pill
  (`setRadius(dp(24))`, `setPadding(dp(7))`, unconditional, no
  `setFlatBackground` call) and shares `attachSheetSearchPanel` with the
  search field above it, so both change together under the same gate.
- Done (#interface-style, MD3 simple-action-bar slice): `simpleActionBar`
  and `frostedSheet` (`BlurredBackgroundProviderImpl.java:422-449`,
  `:451-472`) are gated in place on `isMaterialDesign3()`, same call as
  `attachMenuSearch` — every caller is a floating pill (back/menu/done, a
  tab bar, a filter chip, a map button, a balance pill) on a simple-ActionBar
  screen, so none is left ungated. `currentAccount` is threaded through
  `BaseFragmentSimpleGlass`'s constructor (its only 2 instantiation sites,
  `BaseFragment.java:1534` and `BottomSheet.java:1102`) rather than through
  every caller. The frost-or-opaque decision uses a new
  `hasFrostedGlassSource()` on that class — the *structural* fact ("was a
  frosted source built for this screen"), not `getFrostedGlassSource() !=
  null`'s live Lite Mode recheck, because every caller captures the provider
  once at setup and never again: baking in a live flag would freeze "never
  frost" for a screen's whole lifetime if Lite Mode's blur flag happened to
  be off at the exact moment it opened. `SharedMediaLayout`'s two calls
  (`:3514`/`:3520`, behind `simpleActionBar != null`, i.e. only when the host
  uses the simple-ActionBar header — `ProfileActivity`, `MediaActivity`,
  `HashtagActivity` and `LocationActivity` all can) read the same structural
  fact off the factory the layout actually draws with
  (`iBlur3FactoryLiquidGlass.getFrostedSource() != …getStaticSource()`, same
  class), since its `profileActivity` field is typed as the plain
  `BaseFragment` regardless of the real host. `ProfileActivity.java:8401`'s
  `headerMenuGlassColors` is in scope too — it feeds `headerButtonsGlassColors`
  (`:6305-6326`, the *separate*, still out-of-scope hard-coded-white-stroke
  slice) through `getHeaderSimpleFactor()`'s blend, but only changes that
  blend's output once the header has scrolled into its collapsed
  simple-screen look (factor > 0); at factor 0 (full photo header) the
  blend is unaffected.

`topPanel`, `mainTabs`, `inputFieldDialogActivity`, the 2-arg
`topPanelChatActivity` and `scrimMenuBackground` are shared across unrelated
screens. Gate one in place only if every caller should change. Otherwise add
an overload, the way `dialogsTopPanel` and `chatHeaderPanel` were added.

`photoViewer` (`:360-372`) and `photoViewerMenu` (`:374-381`) have a
transparent fill and sit over arbitrary media, so their remaining callers
(delete button, video-cover-edit, mute button, poll-attach-mode controls, the
paint tool's own sub-toolbar, the poll-mode back button, and the
text-selection popup) stay glass by design. The photo editor's own caption
box, its mention and emoji backdrops, the move-caption pill and the tools
pill moved to `photoViewerComposer` (`:387-403`, gated on `isMaterialDesign3()`),
and the send button's halo dropped its stroke via
`photoViewerSendButtonRing` (`:409-416`), both under MD3.
`PhotoViewer.java`, `CaptionContainerView.java` and `CaptionPhotoViewer.java`
caller lines move; re-grep before citing them.

*(Established 2026-11-24, MD3 coverage investigation; photo editor corrected
2026-11-26, `#interface-style`. Caller lines from grep.)*

**Done (S5, #interface-style):** the attach sheet's caption islands
(`ChatAttachAlert.java:3098`, `:3104`, `:3522`), the forward picker's comment
field (`DialogsActivity.java:5141`, `:5143`) and the share sheet's
caption/picker-bottom/timestamp islands (`ShareAlert.java:1857`, `:1863`,
`:1869`, `:1877`) now call the gated `BlurredBackgroundProviderImpl.sheetCaptionInput`
(a new overload; `inputFieldDialogActivity`/`topPanel` untouched) or
`inputFieldShareAlert` (gated in place - every caller is a ShareAlert island).
Both reuse `ComposerMd3Surface.sheetCaptionProvider` so the MD3 look matches
the chat composer's own frost exactly.

*(Established 2026-11-26, S5/#interface-style PR.)*

## The chat-list header is one full-width pane of the folder strip's glass

`DialogsActivity.ContentView.drawBlurRect` paints the title/status band
(`DialogsActivity.java:1016-1041`). Under Liquid Glass on Android 13+ it hands
its own rect to `ChatListHeaderGlass`, which draws a `BlurredBackgroundDrawable`
from the strip's factory (`ChatListHeaderGlass.java:38-55`). The pane overscans
the top and sides, so only its bottom edge refracts, and its tint follows Blur
strength. Pickers (`onlySelect`), the ActionBar's own calls (selection mode),
Android 12 and Liquid Glass off keep `iBlur3SourceGlassFrosted` plus a scrim.
Android 11 and older, or blur off, paint a flat colour. `ChatListHeaderGlare`
adds a 1.5dp bottom highlight, only with Liquid Glass, Glare effects and a
hardware canvas (`ChatListHeaderGlare.java:24-36`).

The lens must replace the frost, not sit on it. The first attempt (PR 578)
layered a tinted refracted strip over the scrimmed header, and device
screenshots showed a heavy band along the edge even when narrowed and
feathered. That the double tint caused it is inferred from the code, not traced.
MD3 skips all of this and the strip's own drawable.

*(Established 2026-10-29, `#glass-header-glare`; reworked 2026-12-21.)*

## Match Classic and Day header color: literal pre-12.4.0 colours, handed only to two consumers

12.4.0 (`918447ef5b`) made Classic's `key_actionBarDefault` white and its icons
black, so the old blue cannot come from any palette key.
`InterfaceStyleSolidHeader` holds the pre-12.4.0 values and a
render gate on `Theme.getActiveTheme()`, not `getCurrentTheme()`, which is the
day-theme choice and stays "Blue" under auto-night (`InterfaceStyleSolidHeader.java:78-88`;
`Theme.java:6586-6587,6621-6622`). Classic accents go through the palette's own
hue shift, `Theme.changeColorAccent(ThemeInfo, ...)` (`InterfaceStyleSolidHeader.java:122-129`).

Chat header: the surface comes from `chatHeaderSurface(...)`, used only by the
header and its status-bar composite (`ChatActivity.java:5406,19166`;
`BlurredBackgroundProviderImpl.java:211-213,229-230`). `chatHeaderPanel(...)` is
**not** header-private: the pinned/join strip and the hashtag and topic tabs use it
too (`ChatActivity.java:8658,9932,11213-11214`). Foregrounds go through
`ChatAvatarContainer.getThemedColor` for avatar containers whose `parentFragment`
is set, which only ChatActivity does (`ChatAvatarContainer.java:2040-2043`).
They are also pushed onto the ActionBar after `setupGlass` and again from
`selectedBackgroundDelegate` (`ChatActivity.java:5410,46490-46494`). The mute and
lock icons are shared static drawables, so the header gets private copies that pick
their colour as they draw (`ChatActivity.java:21781,21785`) and ignore outside tints:
a key-only description recolours the title's side drawables with the subtitle key
(`ChatActivity.java:46608`, `ThemeDescription.java:411`). The auto-delete timer draws its ring and label
from `key_actionBarDefaultTitle` through its own provider (`TimerDrawable.java:160,168`),
so it gets a scoped one (`ChatAvatarContainer.java:456-457`). A provider-level hook on `themeDelegate` is
the wrong chokepoint: `MessagePreviewView` reads the same title keys through it.
All of these route through `HeaderBgForeground` (`#header-avatar-bg`), which resolves
Classic first and then, when the chat's header photo has a *Header text* or *Pinned bar text*
set for the current theme (light or dark), swaps in that neutral set. Lookups read the set last pushed, never the drawer's
live wish, so reads between pushes match the screen. The pinned strip's text and
buttons are coloured once when the strip is built and then only by ThemeDescriptions,
never as the pinned message changes, so the strip hands its views over at the end of
that build (`ChatActivity.java:13123`).
A `ThemeBind` bind keeps the provider it was given (`ThemeBind.java:260`) and re-resolves
through it later, undoing any colour pushed after it, so every subtitle bind takes
`HeaderBgForeground.wrapChatSubtitle` (`HeaderBgForeground.java:135`), the same mapping
as the typing dots.

Anything painted *behind* the MD3 chat header but under its title and icons goes
in ActionBar's flat branch, right after `glassDrawable.draw` and before
`super.dispatchDraw` (`ActionBar.java:2412-2416`); the per-chat photo background
(`#header-avatar-bg`) hangs off that as the `naxHeaderBg` field. Glass never
takes the branch. Two traps there: `rebuildAllFragmentViews` swaps in a new
ActionBar while the ChatActivity lives on (`ActionBarLayout.java:3366-3381`), so
per-header state belongs to the ActionBar's attach/detach, not the fragment; and
the action-mode bar is created INVISIBLE at alpha 1 (`ActionBar.java:890`), so
`getActionModeFactor()` (`:818`) reads 1 until selection mode has been shown once.
The pinned/call/translate strips under the header are one `ChatActivityTopPanelLayout`,
a sibling of the ActionBar in `contentView` (`ChatActivity.java:8663-8665`); its
equivalent spot is after `backgroundDrawable.draw` (`ChatActivityTopPanelLayout.java:141`),
in panel coordinates, so map to the header with the two views' `getX/getY` difference.
Under the photo the strip paints the header's surface, not its own, or the Classic blue
header and white strip split the photo into two tints; its auto text then follows the
Classic header too (`HeaderBgDrawer.java:330-333,486-493`, `HeaderBgForeground.java:102-107`).
Its status bar icons are decided in `ChatActivity.isLightStatusBar()` (`ChatActivity.java:48406`),
which falls back to `shouldHaveLightStatusBarIcons`, set from the wallpaper and header composite
(`:19174`); `LaunchActivity.checkSystemBarColors` (`LaunchActivity.java:1152`) re-asks the top fragment,
so anything that changes the pixels behind the status bar calls that.

Chat list: DialogsActivity has no provider, so its `getThemedColor` override
maps the top-bar keys (`DialogsActivity.java:593-607`). The title keys are left
out because the item-options popup reads `key_actionBarDefaultTitle` through the
same method (`DialogsActivity.java:14115`); titles are pushed by
`applyChatListTopBar` from createView and `cellDelegate`
(`DialogsActivity.java:5664,12584`). FilterTabsView gets a scoped provider and
DialogStoriesCell, which otherwise bypasses the fragment when its provider is
null, routes through it (`DialogsActivity.java:3752`;
`DialogStoriesCell.java:2249-2256`). My Story's "+" disc is `key_telegram_color`, so the stories table maps it to white (`DialogStoriesCell.java:1937`; `InterfaceStyleSolidHeader.java:71`). The frosted branch is skipped and the
paint follows the search blend (`DialogsActivity.java:962-967,977-978`), and
`isLightStatusBar()` follows the surface, or white while searching (`:13182-13185`). The main list is a tab of MainTabsActivity, which asks the visible tab only once it has a view and otherwise falls back to its own white action bar (`ViewPagerActivity.java:217-219`), so createView asks for a re-check (`InterfaceStyleSolidHeader.java:204-211`). The NagramX title span and the ActionBar subtitle overlay read the logo key through their own providers, so both get the scoped one (`TypefaceHelper.java:161-162`; `DialogsActivity.java:3271-3272`). The downloads icon is a child view drawn from `Theme.getColor` with no provider, so `setItemsColor` never reaches it and it maps its own colour (`DownloadProgressIcon.java:63-67`).

Selection mode keeps its 12.4.0 look. In chats the MD3 action mode is drawn straight on the header surface, so `chatHeaderSurface` stays themed while action mode shows, and ActionBar refreshes its cached glass colour on show and hide (`ActionBar.java:944,1117`). In the chat list the tabs switch to `profile_tab*` keys meant for white (`DialogsActivity.java:10463`), so the surface blends to white by `progressToActionMode` as it does for search (`:600`), and frosts again while selecting, matching the header above it (`:967`).

Both fragments need the re-push because their header ThemeDescriptions are
key-only: `ActionBarLayout.setThemeAnimationValue` writes every description
from the shared palette, then runs the delegates (`ActionBarLayout.java:3100-3131`).

*(Established 2026-09-25, during `#interface-style`.)*

## MD3 chat-list filter tabs strengthen only FilterTabsView's selected pill

`FilterTabsView.drawSelector(...)` is the folder-tab row's selected-indicator
draw path. The MD3 chat-list top-bar gate leaves the existing 28dp stadium,
theme colour, sizing and animation in place, but raises the borderless selected
pill alpha through `InterfaceStyleController.filterTabSelectorAlpha(...)` when
`isMaterialDesign3()` is true; `tabStyleStroke` still keeps the existing
full-opacity stroked chip (`FilterTabsView.java:1644-1663`;
`InterfaceStyleController.java:13-15,58-63`).

Dialogs search tabs opt into the same alpha through their own
`ViewPagerFixed.TabsView` flag. The flag defaults off, so the shared bubble
selector keeps hashtag/search and bookmark tabs on their existing
`tabStyleStroke` behavior (`DialogsActivity.java:7824-7826`;
`ViewPagerFixed.java:1509,1545-1546,2066-2082`). Other tab strips keep their
own `tabStyleStroke` behavior independently (`ScrollSlidingTextTabStrip.java:772-777`).

*(Established 2026-09-22, during `#interface-style`.)*

## Bottom navigation floats as an MD3 panel through the Liquid Glass pill's own slot

MD3 bottom navigation reaches the real global navigation through
`MainTabsActivity.createView()` and the shared geometry helper
(`MainTabsActivity.java:352-374`, `:438-472`; `MainTabsHelper.java:14-36`).
MD3 reuses the Liquid Glass attachment: the background sits on `tabsView`,
drawn `getMainTabsMargin()` in from it, so the panel is 64dp tall with or
without titles. That margin is 12dp under MD3 (`MainTabsHelper.java:110-113`),
and every consumer already measures to it: list padding, the Dialogs FAB,
bulletins and the blur-capture rect (`MainTabsActivity.java:221-223`;
`DialogsActivity.java:3118-3119`, `:14727-14728`), so they clear the lifted
panel with no code of their own. Negative side margins put the panel 9dp from
the screen, capped at the pill's 344dp; with few tabs it narrows so the edge
indicators keep the same gap from the panel's side as from its top
(`MainTabsHelper.java:72-97`; `MainTabsLayout.java:191-204`). With titles the
label is fixed at the 10sp pass, 2dp under a 56×32 indicator
(`MainTabsLayout.java:148-149`; `GlassTabView.java:155-164`, `:175-182`).
Panel, long-press card and indicator are rounded rectangles of 18, 14 and 10dp,
each 4dp inside the one around it, so they nest at the edge tabs
(`MainTabsHelper.java:28-36`; `MainTabsActivity.java:469`). A stadium around
the 56×32 icon-only indicator, inside a near-square card, read as ovals on
device and was dropped for these (`4b6b7c61da`). Tabs are padded symmetrically so ItemOptions,
which centres the card on the tab, centres it on the panel
(`MainTabsActivity.java:1511-1533`). There is no display-corner nesting: by
geometry, 18dp corners 12dp above the inset clear a display corner up to about
44dp even with no nav inset, but that is not device-checked.
`mainTabsBottomNavigation()` frosts at the Blur strength alpha while blur is
enabled for the account and is opaque otherwise, with the composer's shadow and
a dark-only light edge that `BlurredBackgroundDrawable` hides with the Glare
switch like every other stroke (`BlurredBackgroundProviderImpl.java:37-55`;
`BlurredBackgroundDrawable.java:701-702`). `mainTabs()` stays the attach and
statistics provider. The wrapper passes touches in the side gaps through to the
list (`MainTabsActivity.java:438-448`). Liquid Glass keeps its stadium pill and
tab geometry.

Rounded navigation, MD3's only sub-option, shown in Main tabs while MD3 is selected and the bar isn't hidden
(`InterfaceStyleActivity.java:357-359`; `InterfaceStyleController.java:51-53`),
keeps this slot, lift and provider and changes shape and labels. Its whole-tab
highlight is a different stadium from the dropped one. The panel radius
becomes half its height, tabs abut 4dp inside it at 80dp each within the same cap
(`MainTabsHelper.java:50-52`, `:76-79`, `:86-88`), and a tab-wide stadium one
inset inside the panel is the highlight, the long-press card and the drag
selector (`MainTabsLayout.java:98-111`, `:360`, `:386`;
`MainTabsActivity.java:1521-1528`). The layout draws that highlight itself and
slides it from the current page's tab towards the next page's by the current
page's offset, clamped to one page (`getPositionAnimated()` turns back on an
overdrag), on taps and swipes, resting on the selected tab once the pager stops; `GlassTabView`
draws none in this mode (`MainTabsActivity.java:833`, `:864`, `:992-1021`;
`MainTabsLayout.java:392-393`; `GlassTabView.java:170`). Titled tabs stay 48dp,
so the highlight reaches 4dp past them each way. It is drawn before
`super.dispatchDraw`, because a tab drawing past its own 48dp is cut flat by
`tabsView`'s default `clipToPadding` whatever `clipChildren` says, as the first
build showed. Icon-only tabs grow to 56dp so all of it is tappable
(`MainTabsHelper.java:55-60`). Labels keep the glass position and larger
passes, in regular weight, medium when selected (`GlassTabView.java:160`,
`:276-283`; `MainTabsLayout.java:149`).

*(Established 2026-09-22, during `#interface-style`; rounded navigation 2026-09-26, `#rounded-navigation`.)*

## Interface Style's Main Tabs preview is the real bar, built outside MainTabsActivity

The preview row under Interface Style → Main Tabs is `MainTabsPreviewCell`, the
real `MainTabsLayout` and `GlassTabView`s configured as `MainTabsActivity.createView()`
configures them (`MainTabsPreviewCell.java:48-72`, `:74-119`; `MainTabsActivity.java:352-374`,
`:453-472`). None of the three needs the activity: `MainTabsLayout` takes a context
and a resources provider, the tabs come from `GlassTabView.createMainTab`/`createAvatar`,
and the observers, counters and badges all live in the activity. Leaving the factory's
`setSourceRootView` unset means no `ViewPositionWatcher` is subscribed. The backdrop
is a `windowBackgroundWhite` colour source, the colour the real bar's glass source paints
first (`MainTabsActivity.java:185`, `:217`): the bar never sits over the wallpaper.
A colour or bitmap source gets no refraction, which is applied only to
`BlurredBackgroundDrawableRenderNode` (`BlurredBackgroundDrawableViewFactory.java:96-102`),
so in the preview Liquid Glass and MD3 with Bottom navigation off draw near-identical pills.

Two traps shaped it. A Chats tab plays its fill animation whenever it is first
selected, `animated` or not (`GlassTabView.java:430-442`), so the cell is built once and
`update()` pushes settings through the bar's own setters; rebuilding per bind replays it
on every toggle. `rebuildFragments(0)` skips the top fragment (`ActionBarLayout.java:3374-3376`),
so Hide titles and Hide contacts rebind the page themselves (`InterfaceStyleActivity.java:404-405`).

A matching hero (chat header, list row, composer) was rejected: `HeaderBgDrawer` is
private and `ChatActivity`-bound (`HeaderBgDrawer.java:108`), `ChatActivityEnterView` needs a
`ChatActivity` (`ChatActivityEnterView.java:2799`), and every surface provider reads the
`InterfaceStyleController` statics, so showing the unselected style means duplicating them.

*(Established 2026-10-04, during `#interface-style`.)*

## Interface Style's Folder preview is the real FilterTabsView with made-up folders

The row under Interface Style → Folder is `FolderTabsPreviewCell`, a real `FilterTabsView`
built with the same scoped provider as the chat list (`FolderTabsPreviewCell.java:52`;
`DialogsActivity.java:3749`). It needs no fragment or `DialogFilter`: `addTab` takes plain
values (`FilterTabsView.java:1417`). Two traps. The delegate is dereferenced unchecked while a
tab is added (`FilterTabsView.java:152`), so a stub goes in before the first `addTab`
(`FolderTabsPreviewCell.java:57`). A `Tab` blanks its title for the Icon type when created
(`FilterTabsView.java:140`), so a title type change rebuilds the tabs and only the stroke
setting can be a redraw (`FolderTabsPreviewCell.java:106-136`). Never call `toggleAllTabs`: it
reads the real folders of `UserConfig.selectedAccount` (`FilterTabsView.java:2219`). Glass gets the
blurred pill, flat MD3 a plain surface (`FolderTabsPreviewCell.java:122-130`;
`DialogsActivity.java:5417-5423`).

*(Established 2026-10-04, during `#interface-style`.)*

## Interface Style rows with no real-view preview: action bar, chat decoration, blur

Three rows have no preview because the real surface cannot be hosted without a fragment.
The action-bar decoration is painted in `ActionBar.drawChild` against the title view's text
bounds (`ActionBar.java:469`, `:487-491`, `:502`), so only a look-alike is possible, and the
page's own bar already shows it. The chat decoration is drawn on the chat's backdrop by
`SizeNotifierFrameLayout.checkSnowflake` (`SizeNotifierFrameLayout.java:562-569`), again
look-alike only. Blur strength is a live `SlideIntChooseView`
(`InterfaceStyleActivity.java:79`, `SlideIntChooseView.java:48`), and a preview needs content
scrolling behind a blurred surface. A switch or slider style preview duplicates the
`ConfigCellTextCheck` switches and the blur seekbar the page already draws, since both read
the style on every draw (`Switch.java:625-626`, `SeekBarView.java:458`).

*(Established 2026-10-04, `#interface-style`; costed by recon, nothing built.)*

## MD3 Composer paints one island from ChatInputViewsContainer

The MD3 composer reaches the real chat through one draw hook.
`ChatActivity` gives its own `ChatInputViewsContainer` a `ComposerMd3Surface`
only while `isMaterialDesign3()` is true, attaches its frost, and binds the enter
view, the channel buttons and the selection bar to it (`ChatActivity.java:5413-5416`,
`:9361-9363`). `dispatchDraw` then hands the frame to the surface instead of
drawing the island and under-keyboard glass. It still sets both drawables'
bounds, because the in-app keyboard clip and touch capture read them, and touch
capture also covers the painted island (`ChatInputViewsContainer.java:43`,
`:338-357`, `:360-368`, `:468`). `DialogsActivity` and `GiftMessageBottomSheet` never get a
surface, so they keep their glass.

The surface paints one island: the 44dp text row and the tools row
plus 2dp all round, radius 13dp, with a soft shadow in
`key_chat_messagePanelShadow` and, in dark themes, a faint light edge
(`ComposerMd3Surface.java:81`, `:408-717`). It sits 9dp from each screen side;
its children are padded 4dp in from the container, so the stock 38dp send
circle clears the island's side and top by the same 5dp (`:99-103`). The channel
run, the selection bar and the plain pill (search, the bottom overlay text)
each give the island a rect, and the cross-fade weights ease between them
(`:436-472`). Resting on the nav bar it docks as a sheet: it keeps its width
and top, runs down to the screen's bottom edge and its bottom corners go
square, so no edge crosses the display's rounded corners. `dockFactor()` measures the lift as the container's bottom inset less
the resting system-bar and cutout inset `WindowInsetsStateHolder` builds it from.
The shape switches between sheet and island on a 300ms ease-out `AnimatedFloat`
with hysteresis: it starts floating about 5dp into the lift, so the morph
plays alongside the keyboard, and docks again halfway back down that 48dp
(`ComposerMd3Surface.java:332-350`, `:478-484`; `WindowInsetsStateHolder.java:91-92`). Like the MD3 chat header it is
frosted when the chat has a frosted source and blur is enabled for the account,
keeping 70% of the Blur strength setting, and opaque otherwise (`:183-249`). It
gets its own factory over that source because the shared frosted factory can
hand out drawables with the Liquid Glass shader
(`BlurredBackgroundDrawableViewFactory.java:81-85`).

The *Composer style* select (Floating / Docked) sits at the top of Composer Toolbar, only while the
MD3 composer applies (`ComposerLayoutActivity.java:391-395`, `:842`); it rebuilds the preview and leaves the chats
to the reloadInterface posted on leaving. `InterfaceStyleController.dockedComposer()`
(`InterfaceStyleController.java:25-27`) is read once in the surface's constructor (`ComposerMd3Surface.java:166`).
Docked there is no morph: `sheetShape` is never created, `liftAboveStock()` returns a constant 2dp above the
nav bar or keyboard (`:358`, `:381-383`), and `reachAboveStock()` goes negative because the panel sits below
the stock pill (`:389-391`). `draw()` hands off to `drawDocked()` (`:473`, `:571`), which keeps the weighted
run rect for the channel and selection tone and widens the panel to the container's full width, down to just
under the keyboard top, by the resting nav inset the keyboard hides (`keyboardShare()`, `:338`). Field, strip
and nested selection buttons use 12dp (`:116`); the top gap grows to 5dp and the children's side padding drops
to 2dp (`:123-125`).

Floating, MD3 adds 2dp to the stock 9dp lift, so the island clears the
keyboard and emoji panel by the same 9dp as the screen sides; in the Floating style's resting sheet,
`liftAboveStock()` eases the tools row down to 4dp above the nav bar (`ComposerMd3Surface.java:107-109`,
`:355-364`, `:369-371`; `ChatInputViewsContainer.java:272-275`;
`ChatActivityEnterView.java:19234-19244`). The island reaches `topOverhang()`
above the pill (`ComposerMd3Surface.java:374-376`), so `getInputBubbleHeight()`
adds it and everything laid out against the composer, including the message
list padding, clears it (`ChatInputViewsContainer.java:284-291`;
`ChatActivity.java:13503-13505`). The expanded input's budget takes off the
extra lift, that reach and the pinned panel's height, less headroom the stock
budget already leaves, and follows the pinned panel's animation. The round-video
recorder's bottom chrome and its overlay add the same reach
(`ComposerMd3Surface.java:385-391`, `:397-398`; `ChatActivity.java:10042-10045`, `:4852-4855`,
`:20293-20295`, `:20309-20311`).

The pull-to-next hint ("Pull up to go to the next unread channel") is text only,
centred between the two `top`/`bottom` values it is given
(`ChatPullingDownDrawable.java:752`). The pull fades every bottom view out
(`ChatActivity.java:52343-52345`), and the island collapses to the plain pill.
With the composer toolbar on, `inputBubbleHeight` still counts the tools row, but
the pill as drawn leaves it out (`ChatInputViewsContainer.java:347`). The hint
therefore takes its bottom from `getInputBubbleDrawnBottom()`, not
`getInputBubbleBottom()`, or the text lands on the pill's bottom edge, in Liquid
Glass as well as MD3 (`ChatInputViewsContainer.java:304-306`; `ChatActivity.java:20082`).

Which channel the pull goes to comes from `getNextUnreadDialog`: the current
filter's (or folder's) list first, then, with `searchNext`, every other filter
and every other folder including the archive (`ChatPullingDownDrawable.java:685-713`).
The folder context travels with the pull through the `dialog_folder_id` /
`dialog_filter_id` bundle args, so a cross-folder hop moves the next pull there
too (`ChatActivity.java:12583-12584`). *Swipe to Next Within Folder* turns
`searchNext` off in the drawable's lookup (`ChatPullingDownDrawable.java:165`).

Channel and selection runs tone the island itself (`ComposerMd3Surface.java:524-529`).
With MD3 Buttons on, the selection bar's Reply and Forward instead become the run's
fields: an opaque field tone at an 11dp radius, 2dp inside an untoned island, set once at
`bind` through `ChatActivityBlurredRoundButton.setNestedBackground`
(`ComposerMd3Surface.java:186`, `:809-847`; `ChatActivityBlurredRoundButton.java:246-259`).
Opaque, because a translucent drawable fill shows its own wallpaper blur, not the island.
Nested, they fade in place rather than fly in from outside the island
(`ChatActivityActionsButtonsLayout.java:183-184`).
The input gets a 42dp field with a concentric 10dp radius, an on-surface tint at 8% (14% in
dark themes) laid over the island like the reply strip's 6%, so the frost shows
through both, and no focus ring (`:54-59`, `:262-265`, `:693-696`). The recorded-preview
trash is a Lottie whose stripes are recoloured by layer name to `key_chat_messagePanelBackground`
to fake holes, and its resting stripes share those names, so stock it rests as a hollow can.
A frosted field has no single colour to match, so on the field they read as bars; under MD3 the
chat's own enter view paints stripes and can in one composer icon tint, a plain striped glyph
(`ChatActivityEnterView.java:13540-13541`; `ComposerMd3Surface.java:789-803`;
`res/raw/chat_audio_record_delete_2.json`, precomp `Box Grey`). The reply strip shares its column, is centred
on the upstream close button and carries its accent as a separate rounded bar
(`:686-697`); under MD3 the close button draws without its glass disc
(`InputSatellites.java:97-102`). In a channel the Join/Mute fill was never the
Buttons provider's. It is the island glass shrunk to the button run by
`setInputBubbleOffsets` (`ChatActivity.java:9356`), because
`ChatActivityChannelButtonsLayout.setupDrawableForContainer()` (`:155`) is only
called from `ChannelAdminLogActivity.java:1498`. Dropping the island glass
without painting that run is what blanked channel chats in #409. The reply strip
stops short of the send column using the existing `getComposerPrimaryEndInset()`, on
the right in every locale (`ComposerMd3Surface.java:762-766`;
`ChatActivityEnterView.java:24591`; upstream-traps, "`setLayoutDirection(RTL)` does nothing in this app").
Its end therefore moves with the Send size and a paid-message button, so the drawn edge also sets the reply text's and
edit controls' end reserve (`ComposerMd3Surface.java:358`, `ChatActivityEnterTopView.java:25`); `ChatActivity`'s 52dp margin is only the floor. The field no longer does: under both MD3 styles the
send column sits at the end of the tools row (next section). The reply strip reads `getTopViewHeight()`
and `getTopViewEnterProgress()` (`ComposerMd3Surface.java:433-434`), while the
reply content is placed against the enter view's laid-out height; see
upstream-traps, "The enter view's measured height can drift". The circle keeps its stock 44dp slot, but a press in the 2dp band around it is shifted into the slot for the whole gesture, giving a 48dp target (`ComposerMd3Surface.java:293-323`; `ChatInputViewsContainer.java:447-456`).

The tools row keeps its Liquid Glass geometry unless MD3 is on. Then size runs
the row, cell, state layer and glyph linearly through 40/48/56dp rows at
75/100/125%, cells are packed 4dp narrower than the row, and groups sit 8dp
apart (`ComposerToolbarLayout.java:71-77`, `:419-432`, `:438-463`, `:482-491`).
The Scrolling zone keeps fixed cells, fades its edges inside the viewport and
scrolls normally: fitting its cells to the viewport made smaller spacing look
looser (`:131-132`). A 24dp hairline seams it from the leading group, and from
the trailing group while it overflows (`:1110-1137`). `attachGlass` still clears
the bubbles under MD3, with the island painted behind them (`:226-229`). The
layout editor draws the same frosted island and tonal field
(`ComposerLayoutActivity.java:1474-1476`, `:1333-1334`). Buttons-role surfaces
keep their own provider (`ChatActivity.java:4202`).
*(Established 2026-09-22, during `#interface-style`.)*

## MD3 composer folds into one row at rest

`ComposerInlineRest` owns it, one per chat enter view (`ComposerInlineRest.java:100`,
created at `ChatActivityEnterView.java:2941`). Under both styles the send column sits at the end of
the tools row, centred on it (`ComposerInlineRest.java:208`, `ChatActivityEnterView.java:4526`), and the
toolbar's end padding reserves it (`ComposerToolbarLayout.java:962`). Both styles fold: with the field
empty and no keyboard, panel, fullscreen input or rich draft, the field moves into the tools row between the
leading and trailing zones and the Scrolling viewport goes INVISIBLE at width 0, its buttons untouched
(`ComposerInlineRest.java:381`; `ComposerToolbarLayout.java:945`, `:1109`). The decision rides
`checkBotMenu()`, which every text, keyboard and panel change already calls (`ChatActivityEnterView.java:5168`),
and `applyComposerTextGeometry()` hands it the field (`:11527`). A row that would leave the field under 96dp,
or a send-as avatar or bot pill at the head of the Scrolling zone, keeps two rows (`ComposerInlineRest.java:36`,
`:362`; `ComposerToolbarLayout.java:170`).

The fold has no clock. The margin flip re-measures the edit container, `animatorInputFieldHeight` eases the
island, at 450ms ease-out for a fold instead of its stock 250ms (`ComposerInlineRest.java:43`, `:331`;
`ChatActivityEnterView.java:2872`), and the field's draw offset (`:2912`), the tools inset
(`:19253`) and the surface's field tone (`ComposerMd3Surface.java:684`, `:704`) all read that animation's
remaining share (`ComposerInlineRest.java:345`). The morph must not end inside that frame's height tick: the
`#fullscreen-input` history pin reads `ComposerInlineRest.morphing()` further down the same synchronous call
(`ChatActivity.java:13760`), and ending first let it arm on the last frame and hold history still against the
keyboard. It ends in `settleIfDone()`, after `checkUi_IslandTotalHeight()` (`ChatActivityEnterView.java:19366-19371`;
`ComposerInlineRest.java:483`, `:490`). Docked needs nothing of its own: the panel takes its top from the
island's and keeps its bottom on the keyboard or screen edge (`ComposerMd3Surface.java:576`), so it folds from the
top. A record, review or bot panel replacing the tools row is a third layout the fold does not model: the fold
holds still while it is up, since a flip on the GONE field would move no height and only run out on the timeout
(`ComposerInlineRest.java:381`). The enter view tells it as the row goes, which lands any fold still running, and
again as it returns, to catch up on a keyboard change made meanwhile (`ChatActivityEnterView.java:12645-12647`); the returning decision snaps
rather than morphs, since the field was never drawn where a morph would start it,
and the surface draws the field tone and send slot from the column geometry meanwhile
(`ComposerMd3Surface.java:641-642`). A record panel's exit keeps the row until it ends, not from when it starts
(`ChatActivityEnterView.java:12600`; upstream-traps, "The record panel's exit releases the composer at its start"),
and the return then eases over 250ms: the tone between the column and the fold (`ComposerMd3Surface.java:669`),
the field (`ComposerInlineRest.java:390-393`) and the tools row's buttons (`ComposerToolbarLayout.java:1048`).
The layout editor preview does not show the fold yet.
*(Established 2026-10-24, `#composer-inline-rest`, PR 549.)*

Glass folds through the same `ComposerInlineRest`, made for either style. Its pill is the `tmpRect` that
`ChatInputViewsContainer.dispatchDraw` hands the island drawable, narrowed there to the rest edges by the
morph's progress (`ChatInputViewsContainer.java:364-378`, `ComposerInlineRest.java:109`); drawing only, so
`inputBubbleFullBounds` keeps touch full-width. In-chat search hides the composer but draws its bar on that
same drawable, so the narrowing is weighted by the enter view's visibility and alpha (`ComposerInlineRest.java:122`).
The middle capsule pinches to a droplet in `ComposerToolbarLayout.prepareDroplet` (`ComposerToolbarLayout.java:1589`).
A reply or edit bar keeps Glass unfolded (`ChatActivityEnterView.java:11349`), and so does a tools row too
crowded for the send circle's capsule, which then sits above the toolbar beside the field
(`ComposerInlineRest.java:373-374`, `ChatActivityEnterView.java:4526`).
*(Established 2026-10-29, `#glass-composer-fold`.)*

Where the send column sits is decided once, by `ComposerInlineRest.columnBottomDp` (`ComposerInlineRest.java:208`):
the enter view lays the column out with it (`ChatActivityEnterView.java:4526`) and the MD3 surface aims its touch
slot by it (`ComposerMd3Surface.java:728`). It answers "beside the field" while a glass row is crowded or, with
*Send button* → Beside the field (`InterfaceStyleController.java:46-48`), while the composer is not folded
(`ComposerInlineRest.java:192`). At rest that mode folds exactly like the default; opening moves the column's margin
up at the flip and draws it back down by the fold's remaining share through `translationY` on the three column views
(`ComposerInlineRest.java:410`, `:427`; `ChatActivityEnterView.java:2979`), and eases the tools row's send reserve
out frame by frame, Glass's capsule gap with it (`ComposerInlineRest.java:295`, `ComposerToolbarLayout.java:1106`). That per-frame reserve is why the toolbar's trailing extent is
stored without it (`ComposerToolbarLayout.java:1416`, `:529`), and why a followed reserve shifts the trailing slot's
remembered anchor (`:1113`): otherwise every frame reads as a slot change and the slot's hold-and-ease lags the fold.
The field's open edge keys off the setting, not the fold state (`ComposerInlineRest.java:200`,
`ComposerMd3Surface.java:742`), so it does not jump at the flip; the open Glass pill stops a capsule gap short of the
column by the same test (`ComposerInlineRest.java:132`). The measurements the enter view, the fold, the
surface and the layout editor's preview share (field row, send inset, row gap, text inset, the field's bottom over
the tools row) live in `ComposerGeometry` (`ComposerGeometry.java:32`). The reply/edit panel's close control is a square on
the drawn disc's centre line, capped to the 48dp the edit controls leave it (`ChatActivityEnterView.java:4489`, used at
`ChatActivity.java:9250`), so under Glass its disc stays on the send disc's centre line at any scale.
Rule: the column is laid out at `composerPrimarySize()` (the tool buttons' size under Glass) and never re-laid out;
beside the field a Glass column is drawn at `GLASS_BESIDE_DISC`, the field row less 1dp a side so the pill's outline
stands just proud of it (`ComposerGeometry.java:20`), by one scale, `besideScale` (`ComposerInlineRest.java:228`; MD3 keeps 1),
eased by the fold in `columnScale` (`:237`) and shifted to hold its end edge on the tools row's (`:246`), through the
one transform writer (`ChatActivityEnterView.java:2979`, `:4510`). Anything that measures the column reads the drawn
measures, never `composerPrimarySize()`: the public `getComposerPrimaryEndInset` scales the laid-out inset (`:19499`,
`ComposerInlineRest.java:252`), which the open field (`:420`), the Glass pill, the suggestion strip and the MD3 surface
read; the close control uses `drawnColumnDp` (`:260`); Done's pop aims at the column's scale and the mover then owns it
(`ChatActivityEnterView.java:4497`, `:2989`). The Send size setting (`InterfaceStyleController.sendSizeScale`,
read once per chat as `sizeScale`) multiplies all of these in both placements, row and beside the field, so `layoutField`'s
tools-row send reserve is the laid-out inset (`composerPrimaryLaidOutEndInset`, `ChatActivityEnterView.java:24670`)
times that size (`ComposerInlineRest.java:369`); a panel owning the row draws the column full size.
The ephemeral-message squeeze writes the same two views' scale, so it re-applies the composite after its own (`:19634`).
Trap: the column's published width reads 0 whenever every column control is below half alpha or scale
(`InputSatellites.java:129`), and it republishes only from the enter view's `dispatchDraw` (`ChatActivityEnterView.java:18467`)
or `refreshComposerPrimaryOffset` (`:19536`), so a control coming back by scale or alpha alone can leave it stuck at 0.
After the mic's camera menu that painted the field and reply strip under the mic, so `getComposerPrimaryEndInset`
floors it at the column's resting width while the tools row is shown (`:19514`); fixed on device, the dipping control
itself was not traced.
*(Established 2026-11-17, `#composer-send-inline`.)*

## MD3 resting field grows to the send disc; the disc's inset never animates

`ComposerInlineRest.md3RestHeightPx` (`ComposerInlineRest.java:316`) sizes the folded field to the send disc's
keyboard-open 38dp diameter, or the input line plus 8dp if that is taller, in which case the fold keeps the open
geometry (`:323`). The field shrinks symmetrically around the moving text (`ComposerMd3Surface.java:809`) and the
surface caps the gap above it at 6dp (`:820`); reply/edit strips keep the full panel top. Touch slots are untouched.

Shrinking the disc instead was tried and dropped. Animating its painted inset moves the primary reservation
(`InputSatellites.java:69`) across the 4dp publication threshold in steps, and that reserve is the toolbar's end
padding (`ComposerToolbarLayout.java:1076`), so the fixed trailing buttons jump during the fold. Any future resize
of the disc has to keep that reservation on the construction-time inset.

*(Established 2026-11-08, `#composer-rest-size`.)*

## The glass composer shares measured cell geometry across bubbles, the folded field and primary controls

`ComposerToolbarLayout.buttonSize()` floors glass cells at the painted band diameter as well as the
existing glyph/target floor. The default cell is 44dp, while glyphs retain their configured size.
`glassBandDp()` and `glassBandTop()`/`glassBandBottom()` expose that same band to the primary column
and `ComposerInlineRest.glassPillEdges`. A lone cell therefore fits its circle before layout reserves
the neighboring gap; drawing never translates the child to repair a circle that overflowed its slot.

`ControlsLayout.prepareGlass` uses occupied-cell counts, rather than animated span widths, to select
circles. The center follows the engaged child, with scrollX removed for the middle strip. A lone
middle cell has no additional strip padding; multiple cells keep the scroll strip's end clearance.
Native smaller controls and wide bot menus keep their pill. The folded input field's edges use the measured leading/trailing
extents and the same clear gap between bubbles.

The camera/microphone disc is drawn independently of `SendButton`, in
`audioVideoButtonContainer.dispatchDraw`. Both paths must change when the primary diameter changes.
`composerPrimarySize()` sizes their actual slots and centers the primary column on the toolbar;
`composerPrimaryInset()` is zero for glass, so its disc fills that slot. MD3 and composers without the
toolbar (story replies, business links) keep the 3dp inset, or the disc covers the input pill's rounded end
(`ChatActivityEnterView.java:5938-5941`).
`SendButton.setBackgroundCircleSize` opts only composer backgrounds into the explicit diameter;
other uses of `setCircleSize` keep their existing background behavior, and `copyTo` preserves the opt-in.

The row's drop shades are painted by the input container before its pill because the row's own
canvas clips shades at the screen margins (upstream-traps, "The composer row's canvas clips to its
own bounds"). The toolbar maps its offset and ancestor visibility/alpha into the container;
`ControlsLayout.drawShades` first prepares current geometry, then reads each drawable's bounds,
padding and clamped radius. The child consumes the same prepared snapshot instead of sampling slides
again. Layout, glass attachment/removal and descendant changes discard the handoff. A clipped lone
middle cell keeps its viewport-bounded pill; its circle may not spill across the neighboring gap.
`prepareGlass` suppresses internal shadows once a shade host exists. The middle droplet restores its own
in-row shadow, and the settings preview retains internal shadows because it has no shade host.
A descendant move also invalidates the container so the lifted shades follow slides. The forbidden
recording glyph has its own custom painter; it keeps the original outline box centered in the resized slot.

Geometry anchors: `ComposerToolbarLayout.java:575` (cell floor),
`:453` (reported band), `:1110` (middle padding),
`:1404` (prepared bubbles), `:1708` (eligible fixed cells),
`ComposerInlineRest.java:86` (folded pill),
`ChatActivityEnterView.java:3567` (record disc),
`:4406` (primary slot),
`:18648` and `:19230` (send background).
Shade anchors: `ChatInputViewsContainer.java:384` →
`ChatActivityEnterView.java:19402` →
`ComposerToolbarLayout.java:252`, `:1544`;
droplet `:1589`, redraw propagation `:1336`.
*(Established 2026-10-30, `#glass-lone-circle`, PR 579.)*

## MD3 Buttons reaches buttons through shared providers and targeted hooks

MD3 buttons are drawn by two shared providers and a few targeted hooks, all flat under
`isMaterialDesign3()`: opaque own theme colour, no stroke, no shadow.
`ComposerGlassProvider` ROLE_BUTTON feeds the side, action and channel buttons.
The recording lock and view-once chips share their `Md3ButtonColorProvider` over
`key_chat_messagePanelVoiceLockBackground` with the round-video recorder through
`ControlsView.getRecordingButtonColorProvider` (`ChatActivityEnterView.java:1915`;
`ChatActivity.java:12258`). The outer accessor initializes the lazy controls first
(`ChatActivityEnterView.java:5151`): draft restore creates the camera before binding
the draft (`ChatActivity.java:39875-39889`). The recorder forwards it to the flash/infinite row,
zoom/flip controls and both front-flash slider backgrounds (`InstantCameraView.java:509-516`).
The deleted-messages screen
gives one to its page-down button over `key_chat_messagePanelBackground`
(`AyuViewDeleted.java:503`). It skips `BlurredBackgroundProvider`, so
Liquid Glass keeps the drawable's default stroke and shadow. The glyphs share
`key_glass_defaultIcon`, the side buttons' tint (`ChatActivityBlurredRoundButton.java:169`);
the recorder's new-design glyphs use it in both button styles (`InstantCameraView.java:701-703`).
The Dialogs story/camera sub-FAB, the
only `isSubButton` `FragmentFloatingButton` (`DialogsActivity.java:4999`), keeps
its opaque fill and drops its own stroke and shadow in place
(`FragmentFloatingButton.java:80-92`); `Md3ButtonColorProvider.elevate` gives
it the main FAB's 0.5dp `translationZ` (`:72-75`), outlined to the drawable's
padded circle rather than the 48dp bounds (`:100`;
`Md3ButtonColorProvider.java:67-72`). EmojiView's backspace, search, type-tab
and sticker-settings buttons all take `BlurredBackgroundProviderImpl.emojiViewButton`
from the view's own constructor, so every host gets them
(`EmojiView.java:2916`, `:2942-2970`); that provider goes opaque
`key_windowBackgroundWhite` with no stroke or shadow in place
(`BlurredBackgroundProviderImpl.java:97-110`).

Story controls get their own `Md3ButtonColorProvider` from
`PeerStoriesView.buttonColorProvider()` (`PeerStoriesView.java:8557-8562`), same key
and 0.8 alpha as the shared provider at `:549`, which stays glass because it
also draws the reply field and emoji keyboard (`:565-566`). The comment,
paid-reaction, mute and side-control buttons take it (`:3089`, `:3099`, `:3122`,
`:3695`). The first three paint a hardcoded opaque `0xFF20242A`, which the paid
reaction blends to gold as it fills (`PaidReactionButton.java:448-452`), and read only
the stroke from the provider (`CommentButton.java:60-61`; `StrokeDrawable.java:51-55`),
so for them MD3 just drops the stroke; the side controls go opaque
`key_chat_messagePanelBackground`, which the stories' dark provider sets to that
same `0xFF20242A` (`DarkThemeResourceProvider.java:90`). No glyph needs
moving: the comment and mute `0xFFD2D3D4` (`CommentButton.java:68`;
`MuteButton.java:75`) is exactly the stories' `key_glass_defaultIcon`, 80% white
(`DarkThemeResourceProvider.java:89`), composited over that fill. Still glass:
PhotoViewer's zero-fill rings (`BlurredBackgroundProviderImpl.java:333-344`).
*(Established 2026-09-25, during `#interface-style`; recorder palette corrected 2026-11-04, `#recorder-colors-fix`.)*

## BottomBuilder section cards are opt-in and isolated to Early Send

`BottomBuilder` now has a fourth constructor arg `sections` defaulting `false`,
so existing callers keep the old layout path by default
(`BottomBuilder.kt:32-43`). In default mode, root/content behavior stays the
same (`LinearLayout` root under a plain `ScrollView`); in sections mode only,
the builder swaps to `SectionsLinearLayout` + `SectionsScrollView`
(`BottomBuilder.kt:45-67`).

Section-mode-only chrome is also gated there: the button strip is tagged
`RecyclerListView.TAG_NOT_SECTION`, the strip background is gray, and
`create()` applies gray sheet/nav-bar background (`BottomBuilder.kt:70-82`,
`:300-306`). In sections mode, `addTitle(...)` wraps the builder-owned
`HeaderCell` in a full-width `FrameLayout`; the inner `HeaderCell` is tagged
out while the wrapper remains the section member (`BottomBuilder.kt:107-122`).
`EventScheduleHelper` is the only caller opting in:
`new BottomBuilder(context, true, Theme.getColor(Theme.key_windowBackgroundGray), true)`
(`EventScheduleHelper.java:656`).

The wrapper's own bottom padding is what controls the card's bottom inset, never a
margin: `SectionsScrollView.drawSectionBackground` only reads a **margin** on the
non-content-view side of a section run (`SectionsScrollView.java:146-148`,
`:150-155`), so a margin on the wrapper's own trailing edge (`bottomMargin`,
`BottomBuilder.kt:120-122`) never reaches the rounded rect — only the wrapper's
*measured height*, padding included, does. That's why the 15dp bottom inset added
under `EventScheduleArmed`'s subtitle (`BottomBuilder.kt:118`) is `headerContainer`
padding, not a `HeaderCell` margin: `HeaderCell.setBottomMargin(...)` writes
`bottomMargin` onto **both** the title and subtitle `LayoutParams`
(`HeaderCell.java:137-142`), stacking on top of the subtitle's existing 4dp
`topMargin` (`HeaderCell.java:101`) and moving the title→subtitle gap that was
never meant to change.

*(Updated 2026-09-08.)*

## The composer Send button has two long-press menus, not one

`ChatActivityEnterView.onSendLongClick` (`ChatActivityEnterView.java:5782`)
branches on `isStories || (empty text && a pending forward is attached)`
(`ChatActivityEnterView.java:5787`). When true, it builds a cached
`ActionBarPopupWindow`/`ActionBarMenuSubItem` popup (`sendPopupLayout`,
built once and reused across long-presses). Everything else — ordinary typed
text in an in-app chat, which is what most users hit — falls through to a
second, completely separate menu built fresh every time from
`ItemOptions`/`MessageSendPreview` (`ChatActivityEnterView.java:6218`
onward). The two duplicate the same three rows (schedule, send-when-online,
silent) with near-identical eligibility conditions computed independently in
each branch — a change to the ordinary composer's long-press menu only needs
the `ItemOptions` branch; the `ActionBarPopupWindow` branch only fires for
Stories or an empty-caption forward-in-progress, both edge cases relative to
"the composer's Send button" as most features describe it.

*(Updated 2026-09-17.)*

### Both branches now arm all three per-action rows, not just `ItemOptions`

`#remember-send-action`'s master switch is inserted into **both** branches of
`onSendLongClick` (starts `ChatActivityEnterView.java:5782`) — the `ItemOptions`
menu (built from `ItemOptions.makeOptions` at `:6197`) and the cached
`sendPopupLayout` popup. The three per-action rows (schedule/send-when-online/
silent) also now arm in **both** branches: the cached popup's three pre-existing
buttons (`actionScheduleButton`, `sendWhenOnlineButton`, the plain
send-without-sound row) originally only called `sendMessageInternal(...)`, with
no `arm()` call at all — a scope decision from the feature's first round, on
the reasoning that this popup was an edge case (Stories/empty-caption-forward
only). That gap became a real defect once the master toggle started appearing
in this same menu (round above): a user picking Schedule from here reasonably
expects the pick to be remembered like the other menu, and it silently wasn't.
Fixed by adding the identical `canArmRememberedAction(action)` +
`RememberedSendAction.arm(...)` + `updateSendButtonArmedState()` sequence to
each of the three cached-popup handlers, gated exactly like their `ItemOptions`
counterparts (silent re-reads `SilentMessageByDefault` live at click time, so its
arm decision — and the row's label/icon, refreshed in the same on-open block as
the master switch above — can't go stale against a config change made while
this popup instance stays cached across opens; the "send with sound" direction
means it must not arm SILENT).

The two branches remain otherwise **not equivalent**: the cached popup's
schedule handler still drops `scheduleRepeatPeriod` (passes `0`, pre-existing,
out of scope) where `ItemOptions`'s passes it through, and the cached rows still
have **no checked state and no tap-to-disarm** — arming from there is possible,
but a re-tap on the same row does not clear it. The separate Send row now clears
the current account before sending; the master switch still uses `disarmAll()`.
That's a deliberate, stated asymmetry (adding checked state to a popup built once and reused across opens
is real scope growth), not an oversight — see the comment at the master row's
click handler.

*(Updated 2026-11-11, `#remember-send-action`.)*

### Plain Send and drag (any direction) reuse the existing send menu

The composer-local `SendButton` subclass delegates touch recognition to
`SendMenuGesture` at `ChatActivityEnterView.java:3964`. It keeps the shared
button's accepted DOWN hit test, cancels the button's touch stream before
calling its existing long-click action, and consumes release. Its
`performLongClick()` override stops drag recognition after a stationary hold.

Both menu branches offer Send while an alternate is armed. The cached forward
popup clears only `currentAccount` at `ChatActivityEnterView.java:5994` and
refreshes row visibility on each open at `:6140`. The ordinary preview menu's
Send row at `:6411` clears the same slot and shares the preview plain-send
callback at `:6325`, preserving its dismissal handling and normal send defaults.
Stories remain outside the remembered-action context.

*(Established 2026-11-11, `#remember-send-action`.)*

### The Remember master toggle has separate implementations in both menus

`#remember-send-action`'s master switch is inserted into **both** branches of
`onSendLongClick` (starts `ChatActivityEnterView.java:5782`) — the `ItemOptions`
menu (built from `ItemOptions.makeOptions` at `:6197`) and the cached
`sendPopupLayout` popup — while the three per-action rows
(schedule/send-when-online/silent) now arm in both branches too, per the
section above. The two branches do **not** share one master-row implementation: the
`ItemOptions` branch calls `createRememberMasterRow` (`:6273`, defined at `:19741`), a helper built
around `ItemOptions`/`MessageSendPreview` dismissal; the cached popup builds its
own row directly off `createPopupSwitchRow` (`:5807`) and wires its own
click/long-click handlers inline, because dismissing that popup is a plain
`sendPopupWindow.dismiss()`, not the other branch's `messageSendPreview`
teardown. Changing one branch's master-row behavior does not touch the other's
code path. Arming itself is gated separately, at all six `arm()` call sites
(three rows per branch), by `canArmRememberedAction(action)` (right after
`getEligibleArmedSendAction()`) so the master switch is enforced where the
armed slot is written, not only where it's later read back.

This isn't an oversight of the split: the cached popup's own non-Stories case
(empty-caption forward-in-progress) is `isChat == true`, so it's in scope for
`isRememberSendActionContextEligible()` the same as the `ItemOptions` case,
and the armed slot/badge/repeat are process-wide state, not
per-menu — a user could arm silent send from the `ItemOptions` menu in one
long-press and then reach this cached popup on the very next one (once they
start an empty-caption forward), where it would otherwise have no control
to see or turn off what's armed. The cached popup's Stories case still
excludes the row on its own: `isRememberSendActionContextEligible()` gates
on `!isStories`, so `isRememberSendActionContextEligible()` alone decides
whether the row is added in both branches, with no separate Stories check
needed.

*(Updated 2026-09-17.)*


## Send on event card membership and collapse behavior

The *Send early on event* sheet now uses a local `DisclosureHeaderCell`
subclass of `TextSettingsCell` for both collapsible group headers, with summary
value text and explicit accessibility state text
(`EventScheduleHelper.java:274-346`). The disclosure cue is an inline
`ColoredImageSpan(R.drawable.arrow_more)` appended to the title text and rotated
with the same 340ms `EASE_OUT_QUINT` curve when expanded/collapsed, so the cue
measures with the title in the stock `TextSettingsCell` layout path.
These disclosure rows are section
members (not tagged out), so each group header sits inside its card with its
controls directly beneath it.

Card ownership now has permanent boundaries that do not depend on descendant
visibility: an intro/type boundary spacer immediately after `addTitle(...)`,
the existing permanent type/text spacer, and a permanent text/delay spacer
after `patternInfo` (`EventScheduleHelper.java:658-661`, `:707-710`, `:748-751`).
With those boundaries, composition stays stable as four primary cards: intro title
card, type card (header + five type rows), text card (header + `patternArea` +
regex row), and delay card (`EventScheduleHelper.java:657`, `:668-702`,
`:712-740`, `:1031-1033`). If trigger state is already enabled, the optional
remove action still appears after those four cards with its own tagged gray
spacer (`EventScheduleHelper.java:1035-1044`).

`patternInfo` remains a `TextInfoPrivacyCell` after regex, outside card
grouping by `SectionsScrollView.isSectionView(...)` class exclusion
(`EventScheduleHelper.java:745-747`; `SectionsScrollView.java:36-41`). Text
collapse still toggles `patternArea`, regex, and `patternInfo` visibility, but
the permanent boundaries keep text and delay as separate card runs even when
the text descendants are `GONE` (`EventScheduleHelper.java:893-901`;
`SectionsScrollView.java:91-98`).

Divider behavior is now explicit: header dividers draw only while expanded,
type rows clear the last divider in the group, and regex is always the text
card's last row with no bottom divider (`EventScheduleHelper.java:885-890`).
Delay UI remains wrapped in a full-width `FrameLayout` so sections treat it as
one card, and the remove separator now uses literal `12` dp units (no double-dp)
(`EventScheduleHelper.java:1031-1039`).

Hidden-group validation behavior remains in the same code path: Done expands a
collapsed text group before showing row-level invalid-regex feedback, and
no-condition failure expands actionable groups before the existing toast
(`EventScheduleHelper.java:1067-1108`).

*(Updated 2026-09-07.)*

## Covered notification channel and alert decision

A covered chat's notification is posted by `NotificationCoverController.postChild(...)`
(`NotificationCoverController.java:816`) from the covered branch of `showExtraNotifications`
(`NotificationsController.java:5144-5147`); the real child is never built. Everything that is behaviour comes in through
`NotificationCoverController.Behavior` (`:661`): channel (the newest chat's `validateChannelId` result, or
`OTHER_NOTIFICATIONS_CHANNEL` when grouped), group, whether this child may alert (`naxAlert && dialogId == lastDialogId`), the
chat's notification profile, the real icon and colour, message date, last message id and whether "Mark as read" is allowed
(`NotificationsController.java:5009-5015`, `:5144-5147`). The summary is `naxBuildCoverSummary(...)`
(`NotificationsController.java:5024`) on the same channel. Only the title, text, count and tap/dismiss tokens are cover-owned.
Passive applies through `NotificationProfiles.apply` inside `postChild`; Muted is Telegram's own mute and needs no reroute.

*(Rewritten 2026-10-07, `#disguise-parity`.)*

## Double-tap edit keeps the caret on the tapped word

The double-tap edit flow starts in `RecyclerListView`: the gesture detector fires
`onDoubleTap(...)` with RecyclerListView-local coordinates, then `ChatActivity`
translates the tap into the message cell and arms a message-scoped pending offset
before the `OPTION_EDIT` branch runs (`org/telegram/ui/Components/RecyclerListView.java:1090-1122`,
`org/telegram/ui/ChatActivity.java:2188-2293`). `setEditingMessageObject` consumes
and unconditionally clears that armed offset at entry, before any early return, so
a stale offset can never leak into an unrelated `setFieldText` call
(`org/telegram/ui/Components/ChatActivityEnterView.java:12289-12305`). Only the two
edit-fill call sites -- the inline call and the 200ms-delayed field-refresh runnable
-- route through the edit-only `setFieldTextForEdit(...)` entry point, which carries
the pre-transform rendered text and offset alongside the field text
(`org/telegram/ui/Components/ChatActivityEnterView.java:13576`, called at `:13035` and `:13045`).
That entry point validates the offset against the field before applying it -- the
selection is rejected and falls back to end-of-text if the rendered text no longer
matches what the field contains after `restoreFormatedDateEntities(...)`, or if the
offset is out of bounds; every other `setFieldText` caller always lands at
end-of-text with no dependency on this state at all
(`org/telegram/ui/Components/ChatActivityEnterView.java:12901-12923`).

The tap offset itself is taken from the text layout hit test in `ChatMessageCell`,
matching the existing word-boundary behavior and clamping emoji spans before the
word walk (`org/telegram/ui/Cells/ChatMessageCell.java:2451-2510`,
`org/telegram/ui/Cells/TextSelectionHelper.java:252-270`,
`org/telegram/ui/Components/FormattedDateSpan.java:105-121`).

*(Established 2026-09-14.)*

## Chat privacy overflow row owns both per-chat privacy controls

The in-chat overflow menu now has one `Chat privacy` row (`nkheaderbtn_chat_privacy`)
that opens `ChatPrivacySheet.show(...)` (`org/telegram/ui/ChatActivity.java:498`,
`:5168`, `:48085-48086`).

Inside that sheet, `Hide last message` toggles
`HideLastMessageController.setHidden(...)`, and the `Placeholder text` value row
opens a mode picker — custom text, chat status, unread count, message type —
whose `Custom text` choice then opens `HideLastMessageDialog.showPlaceholderEditor(...)`
(`com/dazewell/gram/chatprivacy/ChatPrivacySheet.java:175`, `:181-185`, `:272`).
The mode lives beside the custom text in `hidelastmessage_<account>` under
`m<dialogId>`, and `HideLastMessagePreview.resolve(...)` renders it for the row
(`com/dazewell/gram/hidelastmessage/HideLastMessageController.java:124-153`;
`HideLastMessagePreview.java:59`).

`Require password` state is read from the persisted lock flag via
`ChatLockController.isFlagged(...)` (not `isLocked(...)`), so a stored flag is
still shown when the global app passcode is absent
(`com/dazewell/gram/chatlock/ChatLockController.java:70-80`;
`com/dazewell/gram/chatprivacy/ChatPrivacySheet.java:123-151`, `:186-194`).
When turned on with a passcode present, the sheet keeps the existing one-way
coupling: it auto-enables hide only when hide was off, preserving a custom
placeholder, and shows the existing enabled bulletin (`ChatPrivacySheet.java:197-204`).

*(Updated 2026-10-03, `#hide-last-message`.)*

## Hide name and photo is applied at each place the header and list draw a name

`HideNameController` stores scope, mode and custom name per dialog; a change is
broadcast as a rename plus a photo change (`com/dazewell/gram/hidename/HideNameController.java:315`),
and again as exactly `UPDATE_MASK_CHAT`, the only mask the topic list's header
listens for (`:318`; `org/telegram/ui/TopicsFragment.java:2835`).

Header: `ChatActivity.updateTitle` (`org/telegram/ui/ChatActivity.java:22988`),
`ChatAvatarContainer.checkAndUpdateAvatar` (`org/telegram/ui/Components/ChatAvatarContainer.java:1819`),
the forum's topic list (`TopicsFragment.java:2547`), the topics side panel, whose
header upstream fills once in its constructor
(`org/telegram/ui/Components/TopicsSidePanel.java:258`, `:805`), and the header background
photo (`com/dazewell/gram/headerbg/HeaderBgDrawer.java:205`). List: `DialogCell`'s
name, badges, photo and spoken text all ask `nkNameHidden()`
(`org/telegram/ui/Cells/DialogCell.java:1326`), and the Archived Chats and
community rows, which list chat names as their preview, are patched separately
(`:1221`, `:1282`). `DialogCell` skips `buildLayout` unless its redraw key
changes, so the shown name is folded into it (`:6571`).

The recipient pickers reuse the same cell and keep real names. `dialogsType`
can't tell them apart: a picker's folder tabs switch to the plain list's types
(`org/telegram/ui/DialogsActivity.java:7114-7121`), so the cell asks the fragment
instead (`:706`).

Notifications always use the shown name and photo, whatever the scope
(`com/dazewell/gram/hidename/HideNameNotifications.java`). In `NotificationsController`
the name is filled in at its sources: `getTitle` for chats (`org/telegram/messenger/NotificationsController.java:6872`)
and the sender in both message-text methods (`:1989`, `:2698`). A push and most service messages
arrive with the real name already inside the text, so both methods return through
`HideNameNotifications.text` (`:1919`, `:2622`). Android draws a conversation from its shortcut,
so that gets a person of its own (`:3759`): the cached one is keyed by user id
(`:5709`), and a group both are in leaves the real name and photo there. In a push
the title's place varies: a group pin carries the pinner in `localName`.
Calls are not covered, and disguised chats never reach this code.

*(Established 2026-12-21, notifications 2026-12-25, `#hide-name`.)*

## Hide last message is a chat-list override, not a search-result override

`DialogCell` renders both dialog previews and individual message results.
`DialogsAdapter.java:1023` binds the normal chat list through
`DialogCell.setDialog(TLRPC.Dialog, ...)`, which sets `isDialogCell = true`
(`org/telegram/ui/Cells/DialogCell.java:751-768`). The hide override gates the
whole placeholder/thumbnail/paint block on that flag (`DialogCell.java:2765-2771`).

Search binds message objects through overloads that set the flag to false
(`DialogCell.java:862-894`; `org/telegram/ui/Adapters/DialogsSearchAdapter.java:2140-2150`;
`org/telegram/ui/FilteredSearchView.java:1088-1094`). The same overload serves
in-chat search, including Saved Messages (`org/telegram/ui/Adapters/MessagesSearchAdapter.java:232-259`),
universal search rows (`org/telegram/ui/Components/UniversalAdapter.java:1002-1013`),
and Saved Messages search results (`org/telegram/ui/Components/SharedMediaLayout.java:10162-10169`).
Topic search uses
`setForumTopic`, which also clears the flag (`org/telegram/ui/TopicsFragment.java:3861`;
`DialogCell.java:281-293`). Do not infer search context from highlighted words:
media-only results need the same separation without a text match.

This boundary also leaves topic-list previews inside an opened forum,
profile-channel message previews, and the Saved Messages dialog list
undisguised: those are message-object bindings,
not normal chat-list rows (`TopicsFragment.java:3032-3036`;
`org/telegram/ui/Cells/ProfileChannelCell.java:217`;
`org/telegram/ui/Components/SharedMediaLayout.java:9933-9938`).

*(Established 2026-09-13.)*

## Chat privacy card membership and stock bulletin placement

`ChatPrivacySheet` now builds content on `SectionsLinearLayout` and wraps it
in `SectionsScrollView`, with gray sheet/nav-bar backgrounds applied after
`builder.create()` and before `showDialog()` (`ChatPrivacySheet.java:53`,
:268-297`). Card membership is split by tags: title, notifications header,
and `How covers work` disclosure are marked `TAG_NOT_SECTION`; card 1 is
hide/placeholder/require-password and card 2 is disguise/cover/preview
(`ChatPrivacySheet.java:61`, `:79`, `:96-99`).

The sections scroll migration now explicitly attaches `content` as
`MATCH_PARENT x WRAP_CONTENT` under the `SectionsScrollView`, matching the
builder sections path (`ChatPrivacySheet.java:271`).

The notifications behavior wiring is unchanged in ownership: switch -> 
`setEnabled(...)` + notifications rebuild, cover picker -> `setPersona(...)` +
rebuild, preview -> `postPreview(...)` + bulletin feedback
(`ChatPrivacySheet.java:211-242`;
`tw/nekomimi/nekogram/helpers/PopupHelper.java:32-54`).

Require password / Disguise / Preview bulletins now call
`BulletinFactory.of(sheetRef[0].container, rp).createSimpleBulletin(...).show()`
directly under the existing `sheetRef[0] != null` guards, with no custom
delegate, offset host, or row-anchor wrapper (`ChatPrivacySheet.java:194-203`,
`:212-220`, `:236-243`).

Cover config is stored in the account's notifications `SharedPreferences`
(`MessagesController.getNotificationsSettings(account)`), keyed
`nax_cover_v1_enabled_<dialogId>` / `nax_cover_v1_persona_<dialogId>`
(`com/dazewell/gram/chatprivacy/NotificationCoverController.java:68-77`, `:214-244`). The cover no longer creates
channels; the old `nax_cover_v1_channel_*` ids are only deleted at logout (`deleteChannels`, `:1428`).

*(Updated 2026-10-07, `#disguise-parity`.)*

## Rows that unfold inside a sheet go in CollapsibleFrame, not setVisibility

`CollapsibleFrame` animates its own measured height, so the sheet grows with it
(`com/dazewell/gram/ui/CollapsibleFrame.java:79`). `setExpanded(x, true)` is safe to
call from a sheet's catch-all refresh: it snaps before the sheet is attached and ignores
a repeat of the same state (`:34`). Two traps: it measures the body without its margins,
so use padding; and it hides the body's class from `SectionsScrollView`, so a frame around
a `TextInfoPrivacyCell` needs `TAG_NOT_SECTION` itself
(`com/dazewell/gram/chatprivacy/ChatPrivacySheet.java:133`; the several-rows helper is `:335`).

*(Established 2026-12-22, `#sheet-motion-fix`.)*

## Tokenized broadcast interaction path for covered notifications

All cover interactions now use immutable **broadcast** PendingIntents into the
non-exported `NotificationDismissReceiver`: child tap/dismiss, summary tap/dismiss,
and preview tap all resolve via the same tokenized receiver path in
`NotificationCoverController.handleInteraction(...)`.

Android 12+ blocks a notification broadcast receiver from launching the chat
activity directly. Supporting cover-tap open-chat would therefore require a
dedicated transparent activity bridge; by product decision, that complexity was
dropped and covers are Hollow-only, so broadcast is the only interaction
transport now needed
(`NotificationCoverController.java:686-725`, `:745-793`, `:796-828`, `:860-955`, `:995-1068`;
`org/telegram/messenger/NotificationDismissReceiver.java:27-33`).

*(Established 2026-09-03.)*

## Covered-chat clear hooks and accepted open-attempt behavior

`ChatActivity` routes cover-clear attempts through
`clearCoveredNotificationsIfVisible()`, called from the chat lifecycle path
that also sets `openedDialogId`, from `onBecomeFullyVisible`, and from the
post-chat-lock-unlock callback
(`org/telegram/ui/ChatActivity.java:3755-3759`, `:3776-3784`, `:29244`,
`:32179`). In that helper, current code checks `MODE_DEFAULT`, nonzero
`dialog_id`, `chatLockPasscodeView == null`, and app-passcode flags before
calling `NotificationsController.suppressVisibleCoveredDialog(dialog_id)`
(`ChatActivity.java:3776-3784`).

`suppressVisibleCoveredDialog(...)` posts onto `notificationsQueue`; the cover
controller suppression path runs there and then triggers notification rebuild
(`org/telegram/messenger/NotificationsController.java:3313-3318`;
`com/dazewell/gram/chatprivacy/NotificationCoverController.java:560-593`).

Accepted on-device behavior: attempting to open a protected covered chat may
consume the current cover before successful visibility (including cancelled or
failed unlock). This map documents the fork-owned clear hooks above; it does
not attribute or alter upstream read-state behavior, which is tracked
separately in issue #286.

*(Established 2026-09-03.)*

## Selection bar left button ("NoQuote")

The button at the bottom-left of the message-selection action bar is the
**configurable left action button**, not an overflow menu item. It defaults
to the NoQuote forward action, present out of the box with no setting turned
on:

- Action constants: `ChatsHelper.LEFT_BUTTON_*`
  (`tw/nekomimi/nekogram/helpers/ChatsHelper.java:42-47`).
- Which action is active: `NaConfig.leftBottomButton`
  (`NaConfig.kt:1314-1319`, `LeftBottomButtonAction`), **default `0` =
  `LEFT_BUTTON_NOQUOTE`**.
- Label: `ChatsHelper.getLeftButtonText` (`ChatsHelper.java:91-99`) — the
  default case returns `NoQuoteForwardShort`.
- Click handling: `ChatsHelper.makeReplyButtonClick`
  (`ChatsHelper.java:134-167`). The `LEFT_BUTTON_NOQUOTE` case sets
  `ChatActivity.noForwardQuote = true` and calls `openForward(false)`
  (`ChatsHelper.java:157-166`).

**This is a different door from `nkbtn_forward_noquote`**, the item in the
selection *overflow* menu, gated by `NaConfig.showNoQuoteForward`
(`NaConfig.kt:171-176`, config key `NoQuoteForward`, **default `false`**).
Conflating the always-present left button with this off-by-default menu item
produced two wrong conclusions in one session before this was written down.

`LEFT_BUTTON_DIRECT_SHARE` is the only left-button action that reaches
`ShareAlert`, via `createShareAlertSelected`
(`ChatsHelper.java:142-144`). Forwarding through the NoQuote button does
**not** go through `ShareAlert`.

*(Established 2026-09-02.)*

## Single tap on a scheduled message

A single tap on a row in the scheduled-messages list opens the **message
context menu**, not selection mode. `ChatActivity`'s item click listener only
routes to row-selection (`processRowSelect`) when the action bar is already
showing selection mode; otherwise it falls through to `createMenu(view,
true, false, x, y, false)`
(`org/telegram/ui/ChatActivity.java:2053-2077`).

`createMenu` clears any previously-checked selection before building the menu
— it resets `selectedObject`/`selectedObjectGroup`/`forwardingMessage` and
empties `selectedMessagesIds`/`selectedMessagesCanCopyIds`/
`selectedMessagesCanStarIds` for both message-list slots
(`ChatActivity.java:33060-33070`). A stale multi-selection from before the tap
cannot leak into the single-message menu that opens.

The "Reschedule" item in that per-message menu is
`ChatActivity.OPTION_EDIT_SCHEDULE_TIME` (`ChatActivity.java:1403`, handled at
`:36713`), string `MessageScheduleEditTime`. It is a **different feature**
from the toolbar's bulk reschedule button below.

*(Established 2026-09-02.)*

## Long-press Send opens the schedule sheet via `ChatActivityEnterView`, not the forward picker

Long-pressing the message input bar's Send button in a chat opens the schedule
sheet through `ChatActivityEnterView.onSendLongClick`
(`ChatActivityEnterView.java:5586`), whose "Schedule Message" popup item calls
`AlertsCreator.createScheduleDatePickerDialog`
(`ChatActivityEnterView.java:5641`). That call enters the 4-arg overload at
`AlertsCreator.java:4410` and funnels through five more delegating overloads —
`:4430` → `:4434` → `:4438` → `:4456` → `:4474` — into the terminal
implementation at `:4480`, where every schedule sheet is actually built.

**This is a different door from long-pressing Send in the forward chat-picker
(`DialogsActivity`).** The picker has its own long-press-Send handler,
`DialogsActivity.onSendLongClick` (`DialogsActivity.java:12224`), whose own
"Schedule Message" item (`:12291-12324`) calls the *same* `AlertsCreator.java:4410`
entry overload directly from the picker's own `writeButton`. The two are easy to
conflate — both are "long-press Send, choose Schedule" from the user's point of
view — but they are wired to different widgets, and only one of them fires for
a given gesture.

**A forward to a single chosen chat is staged into that chat's own input bar,
not sent from the picker.** `ChatActivity.openForward`
(`ChatActivity.java:13645-13730`) presents `DialogsActivity` as a
`DIALOGS_TYPE_FORWARD` picker; selecting a single destination chat that isn't
already open calls back into `ChatActivity.didSelectDialogs`
(`ChatActivity.java:36966`), which — for the plain single-chat, no-comment,
not-scheduled case — opens a new `ChatActivity` for that dialog and calls
`showFieldPanelForForward(true, fmessages)` on it
(`ChatActivity.java:37112-37143`) instead of sending immediately. That queues
the forward into the new chat's own field panel, so the Send button the user
then long-presses belongs to the target chat's `ChatActivityEnterView`, not the
picker's `writeButton`. This is why the picker's own schedule path can look
correct in review — it compiles, it is wired to a real menu item — and still
never execute for this gesture: the picker has already closed and handed off
before the user reaches the button it owns.

**Measured, not inferred.** Instrumented build `3a55877cb1` (confirmed
installed as `org.telegram.messenger.beta`, `versionName=12.10.1-3a55877`,
with the diagnostic literals verified present in the pulled `base.apk`'s DEX)
was exercised by selecting messages, using the fork's left NoQuote button,
choosing a target chat, and long-pressing Send → Schedule. The only captured
`NAX_SPREAD_DIAG` output was a `Throwable` at the
`createScheduleDatePickerDialog` chokepoint whose top frames were
`ChatActivityEnterView.lambda$onSendLongClick$63` funnelling into
`AlertsCreator.createScheduleDatePickerDialog`. No forward-picker presentation
logged during that same run either, consistent with the picker path not being
the one exercised for this gesture.

**Why it matters:** a spread-interval feature was built and reviewed against
the picker's schedule path (`DialogsActivity`), passed two architect rounds and
three independent final-state reviews, and did not work on device — because
none of those reviews could establish which code path a real long-press-Send
gesture actually takes on this device. That requires a stack trace from an
installed build, not a reading of the diff.

*(Established 2026-09-02, PR #270.)*

## Forward picker (`DIALOGS_TYPE_FORWARD`) has six presentation sites

`ChatActivity` opens the forward chat-picker (`DialogsActivity` with
`dialogsType == DIALOGS_TYPE_FORWARD`) from **six** places, each building its
own argument `Bundle`:

- `:4013` — quote-reply picker (single message).
- `:5807` — reply-to-author quote picker (single message).
- `:12327` — `selectAnotherChat` (`:12300`), the forward **preview's** "select
  another chat". Multi-message; populates `selectedMessagesIds[0]` (`:12322`)
  and syncs `noForwardQuote = messagePreviewParams.hideForwardSendersName`
  (`:12306`). **This is the route reached via "Hide sender's name"** — that
  toggle is a preview control, so stock Forward + hide-sender lands here, not in
  `openForward`.
- `:13728` — `openForward` (`:13651`), the selection bar's Forward / left
  NoQuote button. Multi-message.
- `:35941` — context-menu single-message forward (`OPTION_FORWARD`); sets
  `forwardingMessage`.
- `:36267` — context-menu reply-to-author (`OPTION_REPLY`).

The `#repost-spread` spread-interval gate needs the forward slot count. It was
first threaded as a Bundle int written by **only `openForward`**, so the other
five presentations — `selectAnotherChat` included — reached the gate with the
count defaulting to 0 and the interval row never appeared. The durable lesson:
**adding a value to one presentation of a shared screen has to enumerate the
others.** It is now computed at gate time from the delegate's live selection
(`DialogsActivityDelegate.getForwardSpreadSlotCount`, overridden in
`ChatActivity`) using the same selection logic the dispatch forwards, so no
presentation can reach the gate with a stale count.

*(Established 2026-09-02, PR #270.)*

## Channel post share arrow: two different code paths for "quick share sheet"

A single tap on the share arrow under a channel post opens
`ChatMessageCell.Delegate.didPressSideButton` (`ChatActivity.java:42733`), which
constructs `new ShareAlert(...)` (`ChatActivity.java:42773`) with `fullScreen`
and `forCall` both `false`. This is the bottom sheet with a "Send to..." search
field, a 4-column avatar grid, and a COPY LINK footer.

A **long-press-and-drag** on the same arrow is a completely different widget:
`didQuickShareStart` (`ChatActivity.java:42652`) opens
`QuickShareSelectorOverlayLayout` (`org/telegram/ui/Components/quickforward/`),
a hand-drawn popup with its own bespoke hit-testing. It shares no code with
`ShareAlert`.

A bug report describing "the quick share sheet" can mean either, and recon
cannot tell which from the report alone — the two have no code in common, so
guessing wrong burns a whole investigation cycle in the wrong files. The
distinguishing marks: `ShareAlert` has the search field and COPY LINK footer;
`QuickShareSelectorOverlayLayout` does not.

*(Established 2026-09-03.)*

## Bulk reschedule toolbar button

The fork's selection-toolbar "Reschedule" button (`nkactionbarbtn_reschedule`,
`ChatActivity.java:493`) only shows in scheduled-message mode with at least
one row checked (`ChatActivity.java:11492`). Its click handler calls
`performRescheduleSpreadSelectedMessages()` (`ChatActivity.java:4341-4342`),
which collects **every currently-selected id across both message-list slots**
(`ChatActivity.java:37447-37454`) before building the reschedule preview. It
operates on the whole live checkbox set, unlike the single-message
`OPTION_EDIT_SCHEDULE_TIME` above, which only ever touches the one message the
menu was opened on.

*(Established 2026-09-02.)*

## Message Triggers time column, and who keeps it current

The time on each Message Triggers row is the stored `entry.fallbackDate`
(`MessageTriggersActivity.java:619`), not the message's live schedule date, and
the same field prunes the trigger on reload once it is 5 minutes past
(`EventScheduleStore.java:88`). So a path that moves a scheduled message
without re-arming its existing trigger must route the new time through
`EventScheduleController.commitEditRefresh` (`EventScheduleController.java:551`).
The untouched-trigger single-message edit does it directly. A plain bulk
reschedule does it through `bulkMoveListener` (`EventScheduleController.java:584`,
passed at `ChatActivity.java:38145`), fed the server-confirmed dates
(`RescheduleSpreadExecutor.java:413`). Arming paths write the date as they arm
instead, and a trigger-enabled bulk run does so only on the targets it arms.

*(Established 2026-10-12.)*

## Delay slider and Remember toggle: mode is carried explicitly, not inferred from slider presence

Every schedule sheet's terminal builder (`AlertsCreator.java:4480`) computes
one `naxReschedule` boolean (`:4490`, `isEditSchedule || reschedule != null`)
that both doors above — bulk Reschedule and single-message Edit schedule time —
set `true`. Whether the delay slider block appears at all is gated at `:4761`:
shown for a plain new-message sheet whenever `ScheduleTimeHelper.shouldUseDefaultSchedule`
is true, and shown for a reschedule/edit sheet unless `currentDate` is the
send-when-online sentinel (`0x7FFFFFFE`) — the one case with no real timestamp
to compute a "from now" delay against.

- `ScheduleTimeHelper.RememberToggle.isReschedule` (`ScheduleTimeHelper.java:144`,
  set from the constructor call at `AlertsCreator.java:4691`) drives the
  Remember hint's wording and its show-on-toggle-on condition
  (`ScheduleTimeHelper.java:301`, `:195`) and the slider block's own title
  (`getDelayTitle`, `:313`, called from both the block's initial construction
  at `:365` and its Remember-toggle refresh at `:401`) — Remembered delay when
  Remember is on, otherwise Delay on a reschedule/edit sheet or Default delay
  on a new-message one.
- `addDefaultScheduleSlider`'s own `rescheduleMode` parameter
  (`ScheduleTimeHelper.java:350`, passed as `naxReschedule` from
  `AlertsCreator.java:4771`) gates persistence inside `onSeekBarDrag`
  (`:420-436`): reschedule mode never writes `NaConfig.defaultScheduledTime`
  and never calls `remember.set(false, true)` (which would toggle Remember off
  and clear the remembered offset) — it only refreshes the header and moves
  this sheet's own wheels to `now + selected delay`.

Both flags are always set consistently from the same `naxReschedule` at the
one call site, but they exist as two separate carriers on purpose: one is a
display concern (title/hint text), the other is a persistence concern (what a
drag is allowed to write). Collapsing them back into a single "does this sheet
have a slider" check was the exact bug this fix closed — the slider used to be
the only thing standing in for "is this a reschedule sheet" at all, which broke
the moment reschedule sheets got a slider too.

*(Established 2026-09-04.)*

## Composer Toolbar screen: a `TYPE_INFO` row *is* the gray gap between slider groups

`ComposerLayoutActivity`'s row list (`buildItems()`, `ComposerLayoutActivity.java:397`)
has no dedicated divider row between one slider group (Toolbar size, Icon
spacing, Transparency) and the next. The gray separation comes for free from
the footer row itself: `TYPE_INFO` binds to a bare `TextInfoPrivacyCell` with
no background set (`onBindViewHolder` bind path around `ComposerLayoutActivity.java:653`,
row creation `:599-600`), while every other row type in this screen paints
`key_windowBackgroundWhite` over the fragment's `key_windowBackgroundGray`
background (`:336`, rows at `:593,597,609,613,617`). So removing a `TYPE_INFO`
row doesn't just remove a footer, it also removes the gray seam after it —
two slider groups sharing one footer render as one continuous white block,
which is why the Light/Dark glass sliders were merged onto a single shared
footer under Dark rather than each keeping its own.

*(Established 2026-09-06; citations re-verified against `5b73e5a15c`.)*

## Composer Toolbar screen: `footerText()`'s `default:` arm is a live case, not an error fallback

`footerText(int zone)` (`ComposerLayoutActivity.java:779-797`) returns a
`CharSequence` and switches on either a negative slider-group id or a
`ComposerButtons.ZONE_*` constant. Its `default:` arm returns
`LocaleController.getString(R.string.ComposerLayoutInfo)` — the *resolved*
string, not a bare `@StringRes int`, since the whole method resolves each arm
to a `CharSequence` — and that arm is not a guard for
an impossible value, it's the real, reachable case for `ZONE_HIDDEN`, which
has no explicit `case` label of its own. Deleting or repurposing a `case`
label in this switch without checking what falls through to `default:` is
silent: nothing crashes or fails to compile, a footer just renders under the
wrong row. This is why the Light/Dark glass-transparency merge kept both
`case GROUP_GLASS_LIGHT:` and `case GROUP_GLASS_DARK:` as explicit fall-through
labels sharing one return, instead of deleting one and letting it land in
`default:`.

*(Established 2026-09-06; footerText signature and disclosure updated 2026-09-06 for #composer-spacing; the Icon spacing arm removed 2026-10-17, #composer-keyboard-gap.)*

## Composer list editing shares the field's send-by-Enter watcher

`ChatActivityEnterView.java:7734` captures the edit before paragraph offsets move.
The same watcher's `afterTextChanged` at `ChatActivityEnterView.java:7837` checks
the pending send decision before any list continuation. The `setText` override
at `ChatActivityEnterView.java:7395` lets full field replacements rebuild the
indentation. The quote override at `ChatActivityEnterView.java:7404` suppresses
continuation when formatting inserts a paragraph break. The context-menu hook
at `ChatActivityEnterView.java:7466` preserves the selection across Cut, which
rebuilds the field at `EditTextCaption.java:1541`. List markers are editable
characters and travel through the ordinary message text path.

The watcher at `ChatActivityEnterView.java:7791` keeps generated marker changes
out of the large-edit heuristic that re-enables link previews.
`ComposerLists.java:173` excludes paragraphs with `CodeHighlighting.Span` from
list editing and margins. The formatting callback at
`ChatActivityEnterView.java:7570` updates the margins when only spans change.

*(Established 2026-11-30, `#composer-lists`.)*

## Tapping a formatting button on already-styled text toggles it off, via `makeSelectedX`, not `toggleStyleForSelection`

Four surfaces reach the composer's rich-text formatting: the platform text-selection popup
(`ChatActivity.fillActionModeMenu` → `ActionMode.Callback` → `EditTextCaption.performMenuAction(int)`,
`EditTextCaption.java:1243-1273`), the fork's glass composer toolbar
(`ComposerFormattingActions.apply()` → `editText.performMenuAction(...)`), the chat header's
overflow formatting menu (`ChatActivity.java:4609-4671`, calls `makeSelectedBold()` etc.
**directly**, bypassing `performMenuAction` entirely), and physical-keyboard shortcuts split across
two independent paths (`ChatActivityEnterView`'s own `dispatchKeyEvent` →
`toggleStyleForSelection(int)` for one set of keys, and `EditTextCaption.onKeyShortcut` →
`HotkeyController.handleTextStyleShortcut` → `performMenuAction` for another, see
`HotkeyController.java:248-294`). All but the direct-dispatch keyboard path funnel into the
`makeSelectedBold`/`Italic`/`Mono`/`Strike`/`Underline`/`Spoiler`/`Quote`/`Code` methods in
`EditTextCaption.java` — that shared point, not `performMenuAction`, is where `#toggle-formatting`
added toggle-off, because it's the only chokepoint all three non-hotkey-only surfaces share.

`EditTextCaption.toggleStyleForSelection(int)` (`EditTextCaption.java:388-419`) is a **different,
older, keyboard-only** toggle mechanism — an upstream import from commit `80c604047e` ("update to
12.9.0 (6966)", 2026-07-17), wired only to `ChatActivityEnterView`'s `dispatchKeyEvent` path. It was
never reachable from the popup, the toolbar, or the header menu, and `#toggle-formatting`
deliberately does **not** route the six flag-based styles through it for the other three surfaces:
it reads raw `getSelectionStart()/End()` and ignores the `selectionStart`/`selectionEnd` override
those three surfaces rely on, it clears every other inline style when adding Mono (the popup's
plain `makeSelectedMono()` merge does not), and its `addStyle` call hardcodes
entity-intersection=true where the popup/toolbar path respects `allowTextEntitiesIntersection`
(secret chats). Instead, each `makeSelectedX` gained its own removal branch
(`removeStyleIfFullyApplied(int)`, `EditTextCaption.java:175-196`, for the six flag-based styles;
inline containment checks in `makeSelectedQuote`/`makeSelectedCode` for Quote and the language-tagged
Code block) that detects "already fully applied" and removes instead of adding, reusing
`getCurrentStyle(int,int)` (`EditTextCaption.java:966-1000`) and the span-splitting
`addStyle`/`removeStyle` primitives (`EditTextCaption.java:1004-1067`) `toggleStyleForSelection`
already used — so both toggle mechanisms share their span-detection primitives without sharing
selection-resolution or merge semantics. Don't assume a future formatting change can just call
`toggleStyleForSelection` to get toggle behaviour on the popup/toolbar/header-menu surfaces; it
can't, for the reasons above.

*(Established 2026-09-06, `#toggle-formatting`.)*

## A local negative-id row in scheduled_messages_v2 renders in the Scheduled list for free

Established 2026-09-09 (#ghost-hold). A message written to
`scheduled_messages_v2` with a negative `mid` and `send_state = 1` loads and
renders in a chat's Scheduled list with no extra plumbing. Ghost Hold does NOT
use this as its store: held rows live in the fork-owned `ghosthold_<account>.db`
and are injected as display-only objects at
`MessagesController.processLoadedMessages`. The original pre-rebuild design did
persist held rows as negative-id scheduled rows; that path was discarded as
unsafe (it mixed fork state into shared upstream tables), so don't reintroduce
it. This upstream behaviour still matters because it is why a leftover legacy row,
or the stock twin a send-now handoff writes, renders without extra plumbing.
The chain: `MessagesStorage.getMessagesInternal`'s scheduled branch selects
every row for the dialog with no `send_state`/id filter and the id scrub is
gated `message.id > 0` (`MessagesStorage.java:9009`, `:9016`), so a negative-id
row survives load; `MessagesController.processLoadedMessages` skips `id < 0`
when hashing `getScheduledHistory` (`MessagesController.java:12229-12231`), so a
held row can't corrupt scheduled-cache validation; `ChatActivity`'s
`messagesDidLoad` clears the list only for `MODE_DEFAULT`/`MODE_SUGGESTIONS`
(`ChatActivity.java:22475`), so a server scheduled refresh merges rather than
wipes; and server sync deletes only `mid > 0` (`MessagesStorage.java:16270`), so
the local row is not swept. The in-bubble "held" caption is the one thing not
free — it's a fork branch in `ChatMessageCell`'s time-string block
(`ChatMessageCell.java:18692`+).

## isGhostModeActive() is a derived predicate, and the five toggles are flipped individually

Established 2026-09-09 (#ghost-hold). `NekoConfig.isGhostModeActive()` is not a
stored flag: it returns true when any of five independent `ConfigItem` toggles
is on and unlocked (`NekoConfig.java:305-319`). `GhostModeActivity.onItemClick`
flips each one directly (`sendReadMessagePackets` etc.) via `toggleConfigBool()`
without ever calling `toggleGhostMode()` (`GhostModeActivity.java` toggle
handlers). So anything that needs to react to Ghost turning off must watch the
derived true→false edge, not hook `toggleGhostMode()` — a user unchecking the
last active toggle turns Ghost off without that method ever running.

## ChatActivityEnterView is shared by five surfaces; only ChatActivity wires a real fragment and dialogId

`ChatActivityEnterView` is instantiated from five call sites, but only one of
them gives it a real hosting fragment and a real chat to key state on:

- `ChatActivity.java:8645` — passes `this` as the `fragment` constructor
  argument (stored in the `parentFragment` field, declared
  `ChatActivityEnterView.java:812` as `ChatActivity parentFragment`) and later
  (`ChatActivity.java:8894`) calls `setDialogId(long, int)`
  (`ChatActivityEnterView.java:8259`) with the real chat's dialogId. This is
  the only call site where `parentFragment` is ever non-null and `dialog_id`
  (`ChatActivityEnterView.java:813`) is ever the actual open chat.
- `DialogsActivity.java:5075` (forward/share comment field),
  `Gifts/GiftMessageBottomSheet.java:179`, `PopupNotificationActivity.java:317`,
  and `Stories/PeerStoriesView.java:3202` (story reply box) all pass `null` for
  the fragment argument, so `parentFragment` stays null in every one of them —
  `dialog_id` in these instances is either left at 0 or set to something other
  than a real open chat, depending on the surface.

`ChatActivityEnterView` itself already relies on this split throughout — see
the many `parentFragment == null ? ... : parentFragment....` guards scattered
through the class (e.g. `:3993`, `:5262`, `:5504`, `:6549`), each treating a
null `parentFragment` as "this instance isn't the real chat composer." Any new
feature hooking a shared callback on this widget — the typing-time Ghost Mode
reminder added under `#ghost-type-warning` is one example
(`ChatActivityEnterView.java`'s `TextWatcher.onTextChanged`, guarded on
`parentFragment != null` before doing anything chat-specific) — must gate on
`parentFragment != null` the same way, or it will silently also fire from the
share-comment field, the gift-message sheet, the popup-notification reply box,
or the story reply box, none of which represent an actual open chat.

The corollary matters just as much, and cost a design round to work out: those
four surfaces send real messages. Only one of the five instantiations passes a
fragment (`ChatActivity.java:8645`); the other four pass `null` —
`DialogsActivity.java:5075` (share/forward sheet comment),
`Gifts/GiftMessageBottomSheet.java:179`, `Stories/PeerStoriesView.java:3202`
(story reply) and `PopupNotificationActivity.java:317` (notification quick
reply). So a feature hooked on this widget covers only chat-composer sends by
construction, and can never see a story reply, a notification reply, or a
share-sheet comment — nor, since they don't go through any composer at all, a
forward, gallery media, a bot keyboard button, or
`SendMessagesHelper`'s automatic retry of unsent messages at startup and whenever the unsent queue drains
(`SendMessagesHelper.java:9306-9344`). Anything that needs to observe *every*
outgoing message needs a hook at the send or network layer, not here; the pair
of Ghost Mode warnings is split along exactly this line.

*(Established 2026-09-10, #ghost-type-warning; corollary added 2026-09-10 in
the same feature's warning-tuning change.)*

## The Scheduled list is reverse-stacked: index 0 of the loaded list renders at the screen bottom

The in-chat message list (Scheduled list included) is laid out by a
`GridLayoutManagerFixed` built with `reverseLayout = !reversed`, and `reversed`
defaults `false` (`ChatActivity.java:7303`, field default `ChatActivity.java:2976`),
so the effective `reverseLayout` is `true`: the item at `messages` index 0 draws
at the **bottom** of the screen and higher indices climb upward. On a normal
(append) load, loaded objects are appended into `messages` in array order after the
load-time sort (`ChatActivity.java:23353-23361`), so the first element of the sorted
list is the bottom-most row on screen. A forward load (`load_type == 1`) reaches the
SAME final order by a different route, not a reversed one: it first reverses the whole
batch (`Collections.reverse(messArr)`, `ChatActivity.java:22977`) and then PREPENDS each
object at index 0 (`:23353`) instead of appending. Reverse-then-prepend-each composes
back to the original sorted order -- `[a,b,c]` -> reverse -> `[c,b,a]` -> prepend c, then
b, then a -> `[a,b,c]` -- so a forward load lands identically to an append load. The
index-0-is-bottom orientation holds either way.

This is the orientation fact behind the Ghost Hold held-row ordering: to make a
block read oldest-at-top / newest-at-bottom, the newest row must sit at the
**lowest** index, not the highest. Getting this backwards produces a fix that
looks right in the code and is still reversed on the device.

*(Established 2026-09-11, #ghost-hold.)*

## Cursor owns its toolbar gesture before normal toolbar dispatch

Cursor is registered as `KIND_CORE`, initially Hidden (`ComposerButtons.java:101`).
It must not be `KIND_ACTION`: `ComposerFormattingActions.java:58` automatically
creates those controls. `ComposerToolbarLayout.java:213` captures Cursor's DOWN
before the layout-editor timer, middle-row scrolling or fullscreen swipe can arm,
then keeps the whole stream until UP/CANCEL even outside the button.
`ChatActivityEnterView.java:2955` creates the per-composer controller with the chat
fragment root, `:7358` binds the editor, and `:8675` tears it down. The spotlight
belongs to that root's draw-only overlay; it requires no ChatActivity drawing hook.
Cursor uses drag-based movement; its sensitivity is adjustable in the Buttons tab
(`ComposerLayoutActivity.java:714`, `ComposerCursorController.java:280`).

A stationary second tap selects the word at the caret on UP
(`ComposerCursorController.java:242`); holding or dragging the second tap keeps
the existing anchored selection gesture. `ComposerCursorNavigation.java:37`
uses ICU word boundaries and expands them to its grapheme/replacement-span
boundaries. Whitespace and punctuation do not select a range; a caret directly
after a word selects that word. *(Extended 2026-11-06, #composer-cursor-word.)*

The clear input region follows the painted surface, not the transparent editor:
`ComposerCursorController.java:389` copies the glass drawable's outline, while
`ComposerMd3Surface.java:715` records the exact field path it just painted and
`:144` copies it for the overlay. The path resets at each surface draw (`:419`),
so floating, docked, folded and expanded geometry do not need separate guesses.

DOWN-time interception ownership matters for rightward drags: the toolbar's
parent request reaches `ActionBarLayout.java:1070`, which clears swipe-back
tracking through `onTouchEvent(null)` (`:1548`). Keep ownership until the stream's
UP/CANCEL or detach; canceling movement after a text edit must not re-enable
navigation halfway through that stream.
Its visible hit rectangle is translated from root to screen coordinates before
comparison with raw touches (`ComposerToolbarLayout.java:217`), including when
the app window is offset in split-screen or freeform mode.

*(Established 2026-11-04, #composer-cursor.)*

## Composer zone constants do not match their on-screen labels

The composer toolbar layout editor has four zones. **Only one of the four
constants is named for the label it produces.** Do not infer a zone's label
from its constant, or the reverse.

| Constant | On-screen label | Same? |
|---|---|---|
| `ZONE_START` (`ComposerButtons.java:20`) | "Leading — up to 2" | no |
| `ZONE_MIDDLE` (`ComposerButtons.java:21`) | "Scrolling" | no |
| `ZONE_END` (`ComposerButtons.java:22`) | "Trailing" | no |
| `ZONE_HIDDEN` (`ComposerButtons.java:23`) | "Hidden" | yes |

`ZONE_MIDDLE` is the dangerous one. `START`/`END` are obviously positional and
nobody mistakes them for user-facing words, but "Middle" reads like a label —
so it is the one that gets written down as if it were.

The header mapping is made in `headerTitle(int zone)`
(`ComposerLayoutActivity.java:766-777`), which resolves `ZONE_MIDDLE` to
`R.string.ComposerZoneScrolling` (`:771`) = "Scrolling"
(`strings_nax.xml:657`).

Footers do **not** map one-to-one the way headers do. `footerText(int zone)`
gives explicit cases only to the three visible zones —
`ComposerZoneLeadingInfo`/`ScrollingInfo`/`TrailingInfo` at
`ComposerLayoutActivity.java:788-793`. `ZONE_HIDDEN` has no case of its own and
falls through to `default:`, returning the screen-level
`R.string.ComposerLayoutInfo` (`:794-795`), so the Hidden zone shows the
generic screen description rather than anything about itself. The same switch
also answers non-zone group ids (`GROUP_GLASS_LIGHT`/`DARK`, `:785-787`), so it
is not a pure zone lookup and must not be read as one.

**Neither switch ever names `ZONE_HIDDEN`.** Both reach it through `default:` —
`:774-775` for the header, `:794-795` for the footer. The header's default
happens to return the Hidden string, so the mapping is right today by
coincidence of ordering rather than by a case that states it. The consequence
is that a fifth zone constant would silently title itself "Hidden" and take the
generic footer, with nothing failing to compile and no case to update; the two
switches would need editing before `ZONE_COUNT` (`ComposerButtons.java:24`)
were raised.

The "up to 2" in the Leading label comes from `START_CAPACITY = 2`, declared in
`ComposerButtons.java:36`, and is enforced at
`ComposerLayoutActivity.java:645-646`. Nothing about `ZONE_START` carries the
cap, so it is not readable from the zone constant alone.

The trap is that the source's own comments use the internal vocabulary — see
"Only Middle/Trailing/Hidden ever produce this row"
(`ComposerLayoutActivity.java:649`) — so reading the code leaves you fluent in
names no user ever sees. That is how `FEATURES.md` came to document the zones
as "Leading, Middle, Trailing, Hidden": the internal name leaked into a
user-facing catalog and sat there uncorrected, because the catalog carried no
figure of that screen to contradict it — raw captures of it exist, but nothing
put the screen and the prose side by side until one was committed. Writing
about this screen, use the labels; reading the code, expect the constants.

*(Established 2026-09-13, #docs.)*

## Chat header icons and ⋮ rows are placed by one per-chat controller

`ChatMenuController` is created for every chat mode before the header block,
because the ⋮ block also runs where the header block doesn't (centred title,
suggestions) (`org/telegram/ui/ChatActivity.java:5032`). Header icons register
on each side of upstream's Call icon, since registration order is screen order
(`:5037`, `:5051`). Each configurable ⋮ site calls `nkChatMenu.add(...)` under
its own conditions; `finish` then sorts those rows among the slots they occupy
in `ActionBarMenuItem.lazyList`, which nothing lays out until the first
`toggleSubMenu` (`:5328`; `org/telegram/ui/ActionBar/ActionBarMenuItem.java:827`,
`:2762`, `:2773`). Header-icon visibility funnels through `nkUpdateChatMenu`
(`ChatActivity.java:32313`).

Upstream's fixed 52/92dp title margin assumes 48dp icons, but Glass gives each
menu item -5dp side margins (`org/telegram/ui/ActionBar/ActionBarMenu.java:666`),
so the margin is recomputed from the visible items after upstream's block
(`ChatActivity.java:20298`).

*(Established 2026-10-07.)*

## Compact voice player taps return to their source message

The chat's compact player row click is handled by `FragmentContextView`; voice
messages branch to `VoicePlayerNavigation.open`
(`org/telegram/ui/Components/FragmentContextView.java:829`). The helper
switches to the message's account before opening the chat
(`com/dazewell/gram/player/VoicePlayerNavigation.java:25`, `:30`), and only
scrolls in-place when the current fragment is a matching root chat or topic
(`com/dazewell/gram/player/VoicePlayerNavigation.java:35`, `:39`, `:41`). A new
chat gets forum topic state through `ForumUtilities.applyTopic`
(`com/dazewell/gram/player/VoicePlayerNavigation.java:53`, `:55`). Topic lists
implement `ChatActivityInterface`, whose default `scrollToMessageId` is empty
(`org/telegram/ui/Components/ChatActivityInterface.java:24`), so the interface
alone does not prove a fragment can scroll to a message.

*(Established 2026-11-05, PR #597.)*

## Text memo signatures are applied only while sending

Launcher shortcuts exposes the switch in
`com/dazewell/gram/shortcuts/LauncherShortcutsActivity.java:89`.
`com/dazewell/gram/videonote/TextMemoPhotos.java:275` includes the signature in
the first media caption's length check; an oversized caption uses the original
text in `sendText` (`:282`). Text parts add signature entities after Markdown
parsing (`:327`), which can shorten the body and move its entity offsets.
Draft text stays outside this formatting path. Chat draft save and converted
drafts keep the existing three-argument entity extraction
(`org/telegram/ui/ChatActivity.java:33143`,
`org/telegram/ui/Components/ChatActivityEnterView.java:14448`).

*(Established 2026-11-22, `#text-memo-signature`.)*

The adjacent editor row (`com/dazewell/gram/shortcuts/LauncherShortcutsActivity.java:90`)
opens `TextMemoSignatureActivity`, which uses the ordinary composer selection menu
(`com/dazewell/gram/videonote/TextMemoSignatureActivity.java:78`). The global
signature stores text and entities together; mention user ids are resolved for
the sending account (`com/dazewell/gram/videonote/TextMemoSignature.java:196`).
Its editor restores quote/code spans directly (`:146`): shared message restoration
inserts quote newlines and code fences, changing saved text and later offsets.
The signature uses `getEntitiesForLiteralText`
(`com/dazewell/gram/videonote/TextMemoSignature.java:111`). That opt-in skips
Neko Markdown and returns before whitespace trimming
(`org/telegram/messenger/MediaDataController.java:7588`, `:7689`, `:7885`).
The three-argument draft callers above keep their existing parser behavior.
The editor opts into the toolbar's above-sub-panel window type
(`org/telegram/ui/Components/EditTextBoldCursor.java:1207`,
`org/telegram/ui/ActionBar/FloatingToolbar.java:234`), so Android's selection
handles cannot cover formatting items when the overflow menu crosses the selection.

*(Extended 2026-11-23, `#text-memo-signature-editor`.)*

## Live transcription field while recording a voice note

The white "Listening…" field, its gear and its "Detecting…" language pill shown
over a voice-note recording are `VoiceFieldOverlay`, not the type-to-dictate
`DictationController` / `DictationOverlay`. `VoiceLiveController` creates it
(`org/telegram/ui/VoiceLive/VoiceLiveController.java:514`) and it takes its frame
from the enter view's host callback `getFieldFrame`
(`org/telegram/ui/Components/ChatActivityEnterView.java:12394`), drawn at
`org/telegram/ui/VoiceLive/VoiceFieldOverlay.java:851`. The frame's bottom is the
enter view's top, lifted by `ComposerGeometry.VOICE_FIELD_LIFT` under the fork
composer; that one number moves the field, its pills and the paused frame.

*(Established 2026-12-08, `#dictation-padding-fix`.)*

## Settings export: which stores it reads, and where a new one goes

N-Settings → Export Settings writes four preference files (`mainconfig`,
`userconfing`, `themeconfig`, `nkmrcfg`) plus one `dwellgram` section with the
fork's own per-chat and per-account stores, built by `ChatSettingsBackup`
(`tw/nekomimi/nekogram/helpers/SettingsBackupHelper.java:135`,
`com/dazewell/gram/settingsbackup/ChatSettingsBackup.java:117`, `:229`). A new
`<feature>_<account>` store is not picked up by itself: add it to both methods.
A new dynamic key in `nkmrcfg` is exported but dropped on import unless its
prefix is listed (`SettingsBackupHelper.java:202`).

The app passcode never travels. The export asks for `passcodeHash`
(`SettingsBackupHelper.java:63`), but the stored key is `passcodeHash1`
(`org/telegram/messenger/SharedConfig.java:487`). Adding that key without
`passcodeSalt` would lock people out of the app after an import.

*(Established 2026-12-22, `#settings-backup`.)*

## A tap on media that is still uploading, and what a retry forgets

Every tap on an uploading photo, video or round, on its X or (for a round)
anywhere on the circle, goes through `ChatMessageCell.didPressButton` to
`ChatActivity.didPressCancelSendButton` (`org/telegram/ui/ChatActivity.java:46635`).
Stock then calls `SendMessagesHelper.cancelSendingMessage`, which **deletes the
message** (`org/telegram/messenger/SendMessagesHelper.java:1763`). Video messages
leave before that through `VideoMessageRetry.onPress`.

A retry rebuilds its request from `SendMessageParams.of(MessageObject)`
(`SendMessagesHelper.java:12746`), so anything that lives only in the first send's
params is lost unless it is copied there, as the spoiler, effect, repeat and channel
direct-messages recipient are. A story reply still is not.

`videoEditedInfo.notReadyYet` is set on a round sent live and never cleared on
the sent `MessageObject`; it does not mean the file is still open.

A cancelled upload still posts `fileUploadFailed`, a few queue hops later and with
only the file's path, and a cancelled conversion posts `filePreparingFailed` when its
thread ends. Either one also fails a new upload of the same file, so
`VideoMessageRetry.whenStopped` waits for both before it offers a retry.

*(Established 2026-12-22, `#video-retry`.)*
