package com.dazewell.gram.statustrack;

import static org.telegram.messenger.LocaleController.formatString;
import static org.telegram.messenger.LocaleController.getString;

import android.content.Context;
import android.content.DialogInterface;
import android.content.Intent;
import android.provider.Settings;
import android.view.View;

import org.telegram.messenger.FileLog;
import org.telegram.messenger.LocaleController;
import org.telegram.messenger.R;
import org.telegram.messenger.UserObject;
import org.telegram.tgnet.TLRPC;
import org.telegram.ui.ActionBar.AlertDialog;
import org.telegram.ui.Components.RecyclerListView;
import org.telegram.ui.Components.UItem;
import org.telegram.ui.Components.UniversalAdapter;
import org.telegram.ui.Components.UniversalFragment;

import java.util.ArrayList;
import java.util.Calendar;
import java.util.Collections;

/** One person's online history (#status-track): switches, today's summary, then sessions by day. */
public class StatusTrackActivity extends UniversalFragment {

    private static final int ID_TRACK = 1;
    private static final int ID_NOTIFY = 2;
    private static final int ID_CHANNEL = 3;
    private static final int ID_CLEAR = 4;
    private static final int ID_ACTIVE = 5;
    /** a shorter unobserved stretch is noise (reconnects), not worth a row */
    private static final int MIN_GAP_SECONDS = 120;
    private static final int ID_SHOW_ALL = 6;
    private static final int SESSIONS_SHOWN = 5;

    private final long userId;
    /** the summary's day (local midnight), 0 for today; a past day keeps showing until changed */
    private int summaryDay;
    /** the neighbouring days with sessions, as the last fill found them; 0 for none that way */
    private int prevSumDay, nextSumDay;
    /** kept across list rebuilds, like the strips */
    private StatusTrackDayBar dayBar;
    /** the week card and per-day bars, kept across list rebuilds so a refresh only redraws them */
    private StatusTrackStrips weekStrips;
    private StatusTrackStrips dayStrip;
    /** the chosen day's list in full rather than its latest SESSIONS_SHOWN; back to short on a day switch */
    private boolean showAll;

    private final Runnable onChange = () -> {
        if (listView != null) listView.adapter.update(true);
    };

    public StatusTrackActivity(long userId) {
        this.userId = userId;
    }

    private StatusTrackController controller() {
        return StatusTrackController.getInstance(currentAccount);
    }

    @Override
    public boolean onFragmentCreate() {
        controller().addListener(onChange);
        return super.onFragmentCreate();
    }

    @Override
    public void onFragmentDestroy() {
        controller().removeListener(onChange);
        org.telegram.messenger.AndroidUtilities.cancelRunOnUIThread(periodic);
        super.onFragmentDestroy();
    }

    /** time alone moves "Today", "– now" and the gap rows, so refresh while visible */
    private final Runnable periodic = new Runnable() {
        @Override
        public void run() {
            onChange.run();
            org.telegram.messenger.AndroidUtilities.runOnUIThread(this, 30_000);
        }
    };

    @Override
    public void onResume() {
        super.onResume();
        org.telegram.messenger.AndroidUtilities.cancelRunOnUIThread(periodic);
        periodic.run();
    }

    @Override
    public void onPause() {
        super.onPause();
        org.telegram.messenger.AndroidUtilities.cancelRunOnUIThread(periodic);
    }

    @Override
    protected boolean useSimpleActionBar() {
        return true;
    }

    @Override
    public View createView(Context context) {
        setHasOwnBackground(true);
        fragmentView = super.createView(context);
        listView.setSections();
        listView.setSectionsDrawBackground(true);
        return fragmentView;
    }

    @Override
    protected RecyclerListView getListViewForSimpleGlass() {
        return listView;
    }

    @Override
    public boolean isSupportEdgeToEdge() {
        return true;
    }

    @Override
    protected CharSequence getTitle() {
        return getString(R.string.StatusTrackHistory);
    }

    private String userName() {
        TLRPC.User user = getMessagesController().getUser(userId);
        return user != null ? UserObject.getUserName(user) : "";
    }

    private static boolean hidesStatus(TLRPC.User user) {
        return user != null && user.status != null
                && !(user.status instanceof TLRPC.TL_userStatusOnline)
                && !(user.status instanceof TLRPC.TL_userStatusOffline);
    }

    /** a session or an unobserved stretch, for the list */
    private static final class Row {
        final int start;
        final int end;
        final boolean open;
        final boolean approx;
        final boolean gap;

        Row(int start, int end, boolean open, boolean approx, boolean gap) {
            this.start = start;
            this.end = end;
            this.open = open;
            this.approx = approx;
            this.gap = gap;
        }
    }

    @Override
    protected void fillItems(ArrayList<UItem> items, UniversalAdapter adapter) {
        StatusTrackController c = controller();
        boolean tracking = c.isTracking(userId);
        int now = c.getNow();

        items.add(UItem.asHeader(userName()));
        items.add(UItem.asCheck(ID_TRACK, getString(R.string.StatusTrackStart)).setChecked(tracking));
        items.add(UItem.asCheck(ID_NOTIFY, getString(R.string.StatusTrackNotify)).setChecked(c.isNotify(userId)).setEnabled(tracking));
        items.add(UItem.asButton(ID_CHANNEL, getString(R.string.StatusTrackNotifySettings)));
        TLRPC.User user = getMessagesController().getUser(userId);
        if (hidesStatus(user)) items.add(UItem.asShadow(formatString(R.string.StatusTrackHiddenInfo, userName())));
        items.add(UItem.asShadow(info()));

        ArrayList<Row> rows = new ArrayList<>();
        for (StatusTrackController.Session s : c.getSessions(userId)) {
            rows.add(new Row(s.start, s.end, false, (s.flags & StatusTrackController.FLAG_APPROX) != 0, false));
        }
        StatusTrackController.Session open = c.getOpen(userId);
        if (open != null) {
            rows.add(new Row(open.start, Math.max(open.start, now), true, (open.flags & StatusTrackController.FLAG_APPROX) != 0, false));
        }
        // unobserved time goes on the bars only, as a list row it is clutter. In the background Android
        // wakes the connection for a few seconds every few minutes; those blips are not real
        // observation, so they are folded into the surrounding gap instead of splitting it.
        ArrayList<Row> gaps = new ArrayList<>();
        int startedAt = c.getStartedAt(userId);
        if (tracking && startedAt > 0) {
            int from = startedAt;
            for (int[] cov : c.getCoverage()) {
                if (cov[1] <= from || cov[1] - cov[0] < MIN_GAP_SECONDS) continue;
                if (cov[0] - from >= MIN_GAP_SECONDS) gaps.add(new Row(from, cov[0], false, false, true));
                from = Math.max(from, cov[1]);
            }
            if (now - from >= MIN_GAP_SECONDS) gaps.add(new Row(from, now, false, false, true));
        }
        Collections.sort(rows, (a, b) -> Integer.compare(b.start, a.start));

        // today's summary, sessions clipped to today
        Calendar cal = Calendar.getInstance();
        cal.setTimeInMillis(now * 1000L);
        cal.set(Calendar.HOUR_OF_DAY, 0);
        cal.set(Calendar.MINUTE, 0);
        cal.set(Calendar.SECOND, 0);
        cal.set(Calendar.MILLISECOND, 0);
        int todayStart = (int) (cal.getTimeInMillis() / 1000);
        // the chosen day's summary, sessions clipped to that day
        // re-snapped, so a time zone change since the pick still lands on a local midnight
        int sumStart = summaryDay != 0 && dayStart(summaryDay) < todayStart ? dayStart(summaryDay) : todayStart;
        int sumEnd = nextDay(sumStart);
        int total = 0, count = 0;
        for (Row r : rows) {
            // the last second a session covers; a zero-length one is a point on its own second
            if (r.gap || Math.max(r.start, r.end - 1) < sumStart || r.start >= sumEnd) continue;
            total += Math.min(r.end, sumEnd) - Math.max(r.start, sumStart);
            count++;
        }
        // step through the days that have sessions; each button only while there is a day that way
        ArrayList<Integer> days = summaryDays(rows, todayStart);
        prevSumDay = 0;
        for (int day : days) if (day < sumStart) { prevSumDay = day; break; }
        nextSumDay = 0;
        for (int day : days) if (day > sumStart) nextSumDay = day;
        if (sumStart < todayStart && nextSumDay == 0) nextSumDay = todayStart;
        // ‹ day › in place of the section header, so switching days sits where the day is named
        if (dayBar == null) dayBar = new StatusTrackDayBar(getContext(), getResourceProvider());
        int todayNow = todayStart;
        dayBar.set(dayLabel(sumStart, todayStart),
                prevSumDay != 0 ? () -> showDay(prevSumDay, todayNow) : null,
                nextSumDay != 0 ? () -> showDay(nextSumDay, todayNow) : null);
        items.add(UItem.asCustom(dayBar));
        items.add(UItem.asButton(0, getString(R.string.StatusTrackTimeOnline), duration(total)));
        items.add(UItem.asButton(0, getString(R.string.StatusTrackSessions), Integer.toString(count)));
        items.add(UItem.asButton(0, getString(R.string.StatusTrackAverage), count > 0 ? duration(total / count) : "—"));

        ArrayList<int[]> segs = new ArrayList<>(rows.size());
        for (Row r : gaps) segs.add(new int[]{r.start, r.end, StatusTrackStrips.KIND_GAP});
        for (Row r : rows) {
            segs.add(new int[]{r.start, r.end, r.approx ? StatusTrackStrips.KIND_APPROX : StatusTrackStrips.KIND_EXACT});
        }
        // the same day's bar and sessions in the same card, so the one ‹ day › switch drives all of it
        if (dayStrip == null) dayStrip = new StatusTrackStrips(getContext(), getResourceProvider());
        dayStrip.set(new int[]{sumStart}, new int[]{sumEnd}, false, segs, now);
        items.add(UItem.asCustom(dayStrip));
        int shown = 0;
        for (Row r : rows) {
            // the same test as the totals, so a session crossing midnight is listed on both days
            if (Math.max(r.start, r.end - 1) < sumStart || r.start >= sumEnd) continue;
            if (!showAll && shown == SESSIONS_SHOWN) break;
            shown++;
            // a range whenever the session has a length, so a short visit still shows when they left (#status-track)
            if (!r.open && r.end - r.start < 5) {
                // a status seen once, with no length to speak of
                items.add(UItem.asButton(0, time(r.start), getString(R.string.StatusTrackSeenOnline)));
            } else {
                // clipped to the day like its total; "now" only while the open end is inside it
                int from = Math.max(r.start, sumStart), to = Math.min(r.end, sumEnd);
                String range = time(from) + " – " + (r.open && r.end < sumEnd ? getString(R.string.StatusTrackNow) : time(to));
                String value = duration(to - from);
                if (r.approx) value = getString(R.string.StatusTrackApprox) + " " + value;
                items.add(UItem.asButton(0, range, value));
            }
        }
        if (!showAll && count > shown) {
            items.add(UItem.asButton(ID_SHOW_ALL, R.drawable.arrow_more, formatString(R.string.StatusTrackShowAll, count)).accent());
        }
        items.add(UItem.asShadow(count > 0 ? null : getString(R.string.StatusTrackEmpty)));
        int[] week = new int[7];
        int[] weekEnds = new int[7];
        int d = todayStart;
        for (int i = 0; i < 7; i++) {
            week[i] = d;
            weekEnds[i] = i == 0 ? nextDay(d) : week[i - 1];
            d = dayStart(d - 3600);
        }
        if (weekStrips == null) weekStrips = new StatusTrackStrips(getContext(), getResourceProvider());
        weekStrips.set(week, weekEnds, true, segs, now);
        items.add(UItem.asHeader(getString(R.string.StatusTrackWeek)));
        items.add(UItem.asCustom(weekStrips));
        items.add(UItem.asShadow(getString(R.string.StatusTrackBarsInfo)));

        if (c.hasEntry(userId) && (!c.getSessions(userId).isEmpty() || open != null)) {
            items.add(UItem.asButton(ID_CLEAR, getString(R.string.StatusTrackClear)).red());
            items.add(UItem.asShadow(null));
        }
        // global, so it comes last under its own header, after everything about this person
        boolean forced = StatusTrackController.isActiveForced();
        items.add(UItem.asHeader(getString(R.string.StatusTrackAllPeople)));
        items.add(UItem.asCheck(ID_ACTIVE, getString(R.string.StatusTrackActive)).setChecked(StatusTrackController.isActive()).setEnabled(!forced));
        items.add(UItem.asShadow(getString(forced ? R.string.StatusTrackActiveGhost : R.string.StatusTrackActiveInfo)));
    }

    /** the explanation with the badge's eye inline, tinted like the badge */
    private CharSequence info() {
        String text = getString(R.string.StatusTrackInfo);
        int at = text.indexOf("%1$s");
        if (at < 0) return text;
        android.text.SpannableStringBuilder b = new android.text.SpannableStringBuilder(text);
        org.telegram.ui.Components.ColoredImageSpan eye = new org.telegram.ui.Components.ColoredImageSpan(R.drawable.msg_views);
        int w = org.telegram.messenger.AndroidUtilities.dp(14);
        eye.setSize(w);
        // setSize squares the bounds; keep the eye's 17x12 proportions, centred in that square
        int h = w * eye.drawable.getIntrinsicHeight() / Math.max(1, eye.drawable.getIntrinsicWidth());
        eye.drawable.setBounds(0, (w - h) / 2, w, (w - h) / 2 + h);
        eye.setOverrideColor(org.telegram.ui.ActionBar.Theme.getColor(org.telegram.ui.ActionBar.Theme.key_chats_unreadCounter, getResourceProvider()));
        b.replace(at, at + 4, "e");
        b.setSpan(eye, at, at + 1, android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        return b;
    }

    private static int dayStart(int t) {
        Calendar cal = Calendar.getInstance();
        cal.setTimeInMillis(t * 1000L);
        cal.set(Calendar.HOUR_OF_DAY, 0);
        cal.set(Calendar.MINUTE, 0);
        cal.set(Calendar.SECOND, 0);
        cal.set(Calendar.MILLISECOND, 0);
        return (int) (cal.getTimeInMillis() / 1000);
    }

    /** the next local midnight; 25 hours on always lands in the next day, DST or not */
    private static int nextDay(int day) {
        return dayStart(day + 25 * 3600);
    }

    private static String dayLabel(int day, int today) {
        if (day == today) return getString(R.string.StatusTrackToday);
        if (day == dayStart(today - 3600)) return getString(R.string.StatusTrackYesterday);
        return LocaleController.getInstance().getFormatterDayMonth().format(day * 1000L);
    }

    private static String time(int t) {
        return LocaleController.getInstance().getFormatterDay().format(t * 1000L);
    }

    static String duration(int seconds) {
        int minutes = Math.max(0, seconds) / 60;
        if (minutes < 1) return getString(R.string.StatusTrackLessMinute);
        if (minutes < 60) return formatString(R.string.StatusTrackMinutes, minutes);
        return formatString(R.string.StatusTrackHours, minutes / 60, minutes % 60);
    }

    @Override
    protected void onClick(UItem item, View view, int position, float x, float y) {
        StatusTrackController c = controller();
        switch (item.id) {
            case ID_TRACK:
                c.setTracking(userId, !c.isTracking(userId));
                break;
            case ID_NOTIFY:
                if (!c.isTracking(userId)) return;
                c.setNotify(userId, !c.isNotify(userId));
                break;
            case ID_ACTIVE:
                if (StatusTrackController.isActiveForced()) return;
                xyz.nextalone.nagram.NaConfig.INSTANCE.getStatusTrackActive().toggleConfigBool();
                StatusTrackController.onActiveToggled();
                // now rather than at the next tick, so switching it off lets the connection sleep at once
                c.syncBackground();
                break;
            case ID_CHANNEL:
                openChannelSettings();
                return;
            case ID_CLEAR:
                confirmClear();
                return;
            case ID_SHOW_ALL:
                showAll = true;
                break;
            default:
                return;
        }
        listView.adapter.update(true);
    }

    private void showDay(int day, int todayStart) {
        summaryDay = day >= todayStart ? 0 : day;
        showAll = false;
        listView.adapter.update(true);
    }

    /** past days with a session, newest first */
    private static ArrayList<Integer> summaryDays(ArrayList<Row> rows, int todayStart) {
        ArrayList<Integer> days = new ArrayList<>();
        for (Row r : rows) {
            if (r.gap) continue;
            // a session crossing midnight counts for both days
            for (int day = dayStart(r.start); day < todayStart && day <= Math.max(r.start, r.end - 1); day = nextDay(day)) {
                if (!days.contains(day)) days.add(day);
            }
        }
        Collections.sort(days, Collections.reverseOrder());
        return days;
    }

    private void openChannelSettings() {
        Context ctx = getParentActivity();
        if (ctx == null) return;
        try {
            Intent intent = new Intent(Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS);
            intent.putExtra(Settings.EXTRA_APP_PACKAGE, ctx.getPackageName());
            intent.putExtra(Settings.EXTRA_CHANNEL_ID, StatusTrackController.ensureChannel(ctx));
            ctx.startActivity(intent);
        } catch (Exception e) {
            FileLog.e(e);
        }
    }

    private void confirmClear() {
        if (getParentActivity() == null) return;
        AlertDialog dialog = new AlertDialog.Builder(getParentActivity(), getResourceProvider())
                .setTitle(getString(R.string.StatusTrackClear))
                .setMessage(formatString(R.string.StatusTrackClearConfirm, userName()))
                .setPositiveButton(getString(R.string.Delete), (d, which) -> controller().clearHistory(userId))
                .setNegativeButton(getString(R.string.Cancel), null)
                .makeRed(DialogInterface.BUTTON_POSITIVE)
                .create();
        showDialog(dialog);
    }

    @Override
    protected boolean onLongClick(UItem item, View view, int position, float x, float y) {
        return false;
    }
}
