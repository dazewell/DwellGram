package com.dazewell.gram.helpers;

import android.graphics.Color;
import android.graphics.RectF;
import android.os.SystemClock;
import android.util.Log;
import android.util.SparseArray;
import android.view.View;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.RecyclerView;

import org.telegram.messenger.BuildConfig;
import org.telegram.messenger.LiteMode;
import org.telegram.messenger.MessagesController;
import org.telegram.messenger.SharedConfig;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.Components.RecyclerListView;
import org.telegram.ui.Components.blur3.drawable.BlurredBackgroundDrawable;
import org.telegram.ui.Components.blur3.drawable.color.impl.BlurredBackgroundProviderImpl;

import java.util.WeakHashMap;

import xyz.nextalone.nagram.NaConfig;

// Temporary UI-thread trace. Values contain no views; weak keys follow the screen's lifetime.
public final class BlurNavigationProbe {
    private static final String TAG = "NAX_SMOKE_blur-consistency-fix";
    private static final WeakHashMap<View, Trace> traces = new WeakHashMap<>();
    private static final SparseArray<Trace> latestCapture = new SparseArray<>();
    private static final SparseArray<String> panelStates = new SparseArray<>();

    private static final class Trace {
        int account, lines, sequence, parents, state, arm = 2;
        int downsample = -1, offsetX, offsetY, totalDy, scrollEvents;
        int headerY = Integer.MIN_VALUE, listY, storiesY;
        int idleCaptures, animationCaptures, lastFlags;
        boolean edges, path, pathKnown, captureLogged;
        String screen;
        final Runnable end = () -> log("END post-idle-window parents=" + parents + " idleCaptures=" + idleCaptures
                + " animationCaptures=" + animationCaptures + " lastFlags=" + lastFlags + " stretched=" + path);

        void log(String event) {
            if (lines++ < 160 || event.startsWith("END")) {
                Log.i(TAG, TAG + " t=" + SystemClock.uptimeMillis() + " account=" + account
                        + " screen=" + screen + " seq=" + sequence + " " + event);
            }
        }

        void begin() {
            lines = 0;
            log("BEGIN scenario=material-nav-bottom-top build=" + BuildConfig.BUILD_VERSION_STRING + " package=" + BuildConfig.APPLICATION_ID);
        }
    }

    public static void bind(int account, RecyclerListView list, View root) {
        if (!InterfaceStyleController.isMaterialDesign3()) return;
        Trace trace = new Trace();
        trace.account = account;
        trace.screen = root.getClass().getName();
        traces.put(list, trace);
        trace.begin();
        list.addOnScrollListener(new RecyclerView.OnScrollListener() {
            @Override
            public void onScrollStateChanged(@NonNull RecyclerView view, int state) {
                if (state == RecyclerView.SCROLL_STATE_DRAGGING) trace.begin();
                view.removeCallbacks(trace.end);
                trace.state = view.getScrollState();
                trace.arm = 2;
                trace.log("STATE event=" + state + " actual=" + trace.state + " scrollEvents=" + trace.scrollEvents + " totalDy=" + trace.totalDy);
                if (trace.state == RecyclerView.SCROLL_STATE_IDLE) {
                    trace.idleCaptures = 0;
                    trace.animationCaptures = 0;
                    trace.log("IDLE parents=" + trace.parents);
                    view.postDelayed(trace.end, 3000);
                }
            }

            @Override
            public void onScrolled(@NonNull RecyclerView view, int dx, int dy) {
                trace.totalDy += dy;
                trace.scrollEvents++;
                trace.state = view.getScrollState();
                if (dy != 0 && trace.state == RecyclerView.SCROLL_STATE_IDLE) {
                    trace.log("SCROLL_AFTER_IDLE dy=" + dy);
                    trace.arm = 2;
                    view.removeCallbacks(trace.end);
                    view.postDelayed(trace.end, 3000);
                }
            }
        });
        list.addEdgeEffectListener((direction, visible) -> {
            trace.log("EDGE direction=" + direction + " visible=" + visible);
            trace.arm = 2;
        });
    }

    public static void beforeCapture(int account, View list, boolean edges, int downsample, int offsetX, int offsetY, int flags) {
        Trace trace = traces.get(list);
        if (trace == null) {
            latestCapture.remove(account);
            return;
        }
        latestCapture.put(account, trace);
        trace.sequence++;
        final boolean animating = list instanceof RecyclerListView && ((RecyclerListView) list).isAnimating();
        trace.state = ((RecyclerListView) list).getScrollState();
        trace.lastFlags = flags;
        if (trace.state == RecyclerView.SCROLL_STATE_IDLE) {
            trace.idleCaptures++;
            if (animating) trace.animationCaptures++;
        }
        trace.captureLogged = trace.arm > 0 || trace.edges != edges || trace.downsample != downsample
                || trace.state == RecyclerView.SCROLL_STATE_IDLE && (trace.idleCaptures <= 12 || trace.offsetX != offsetX || trace.offsetY != offsetY);
        if (trace.arm > 0) trace.arm--;
        trace.edges = edges;
        trace.downsample = downsample;
        trace.offsetX = offsetX;
        trace.offsetY = offsetY;
        if (trace.captureLogged) {
            trace.log("CAPTURE edges=" + edges + " downsample=" + downsample + " offset=" + offsetX + "," + offsetY
                    + " flags=" + flags + " state=" + trace.state + " animating=" + animating + " scrollEvents=" + trace.scrollEvents + " totalDy=" + trace.totalDy);
        }
    }

    public static void capturePath(View list, boolean stretched, RectF region) {
        Trace trace = traces.get(list);
        if (trace == null) return;
        if ((!trace.pathKnown || trace.path != stretched || trace.captureLogged) && trace.lines < 160) {
            RecyclerListView rows = (RecyclerListView) list;
            int overlapping = 0;
            for (int i = 0; i < rows.getChildCount(); i++) {
                View child = rows.getChildAt(i);
                if (region.intersects(child.getX(), child.getY(), child.getX() + child.getWidth(), child.getY() + child.getHeight())) overlapping++;
            }
            trace.log("PATH stretched=" + stretched + " region=" + Math.round(region.top) + "," + Math.round(region.bottom)
                    + " overlappingChildren=" + overlapping + " children=" + rows.getChildCount());
        }
        trace.pathKnown = true;
        trace.path = stretched;
    }

    public static void panel(int account, Theme.ResourcesProvider resources, BlurredBackgroundDrawable drawable) {
        final Object source = drawable.getSource();
        final int alpha = drawable.getColorProvider() != null ? Color.alpha(drawable.getColorProvider().getBackgroundColor()) : -1;
        final String state = "PANEL strength=" + NaConfig.INSTANCE.getInterfaceStyleBlurStrength().Int()
                + " fillAlpha=" + alpha + " md3=" + InterfaceStyleController.isMaterialDesign3()
                + " chatBlur=" + SharedConfig.chatBlurEnabled() + " eligible=" + BlurredBackgroundProviderImpl.checkBlurEnabled(account, resources)
                + " powerSaver=" + LiteMode.isPowerSaverApplied() + " dark=" + (resources != null ? resources.isDark() : Theme.isCurrentThemeDark())
                + " disableLight=" + MessagesController.getInstance(account).config.disableBlurInLightTheme.get()
                + " disableDark=" + MessagesController.getInstance(account).config.disableBlurInDarkTheme.get()
                + " source=" + (source != null ? source.getClass().getSimpleName() : "pending");
        if (!state.equals(panelStates.get(account))) {
            panelStates.put(account, state);
            Log.i(TAG, TAG + " t=" + SystemClock.uptimeMillis() + " account=" + account + " build=" + BuildConfig.BUILD_VERSION_STRING + " " + state);
        }
    }

    public static void captureInvalidated(int account, boolean aggregateRerecorded) {
        Trace trace = latestCapture.get(account);
        if (trace != null && trace.captureLogged) trace.log("CHILD_INVALIDATION_DONE aggregateRerecorded=" + aggregateRerecorded);
    }

    public static void parentRecorded(int account) {
        Trace trace = latestCapture.get(account);
        if (trace == null) return;
        trace.parents++;
        if (trace.captureLogged) trace.log("PARENT_RECORDED count=" + trace.parents);
    }

    public static void chatsMotion(View list, float headerY, float listY, float storiesY) {
        Trace trace = traces.get(list);
        if (trace == null) return;
        final int header = Math.round(headerY), offset = Math.round(listY), stories = Math.round(storiesY);
        if (trace.captureLogged || trace.state == RecyclerView.SCROLL_STATE_IDLE
                && (trace.headerY != header || trace.listY != offset || trace.storiesY != stories)) {
            trace.log("CHATS_MOTION header=" + header + " list=" + offset + " stories=" + stories);
        }
        trace.headerY = header;
        trace.listY = offset;
        trace.storiesY = stories;
    }

    public static void listMotion(View list, float offset) {
        Trace trace = traces.get(list);
        if (trace == null) return;
        final int value = Math.round(offset);
        if (trace.state == RecyclerView.SCROLL_STATE_IDLE && value != trace.listY) {
            trace.log("LIST_MOTION_AFTER_IDLE offset=" + value);
            trace.arm = 2;
        }
        trace.listY = value;
    }
}
