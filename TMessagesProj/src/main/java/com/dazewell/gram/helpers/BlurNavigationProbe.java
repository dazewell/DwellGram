package com.dazewell.gram.helpers;

import android.os.SystemClock;
import android.util.Log;
import android.util.SparseArray;
import android.view.View;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.RecyclerView;

import org.telegram.messenger.BuildConfig;
import org.telegram.ui.Components.RecyclerListView;

import java.util.WeakHashMap;

// Temporary UI-thread trace. Values contain no views; weak keys follow the screen's lifetime.
public final class BlurNavigationProbe {
    private static final String TAG = "NAX_SMOKE_blur-consistency-fix";
    private static final WeakHashMap<View, Trace> traces = new WeakHashMap<>();
    private static final SparseArray<Trace> latestCapture = new SparseArray<>();

    private static final class Trace {
        int account, lines, sequence, parents, state, arm = 2;
        int downsample = -1, offsetX, offsetY, totalDy, scrollEvents;
        boolean edges, path, pathKnown, captureLogged;
        String screen;
        final Runnable end = () -> log("END post-idle-window parents=" + parents);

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
        trace.captureLogged = trace.arm > 0 || trace.edges != edges || trace.downsample != downsample
                || trace.state == RecyclerView.SCROLL_STATE_IDLE && (trace.offsetX != offsetX || trace.offsetY != offsetY);
        if (trace.arm > 0) trace.arm--;
        trace.edges = edges;
        trace.downsample = downsample;
        trace.offsetX = offsetX;
        trace.offsetY = offsetY;
        if (trace.captureLogged) {
            trace.log("CAPTURE edges=" + edges + " downsample=" + downsample + " offset=" + offsetX + "," + offsetY
                    + " flags=" + flags + " state=" + trace.state + " scrollEvents=" + trace.scrollEvents + " totalDy=" + trace.totalDy);
        }
    }

    public static void capturePath(View list, boolean stretched) {
        Trace trace = traces.get(list);
        if (trace == null) return;
        if (!trace.pathKnown || trace.path != stretched || trace.captureLogged) trace.log("PATH stretched=" + stretched);
        trace.pathKnown = true;
        trace.path = stretched;
    }

    public static void captured(int account) {
        Trace trace = latestCapture.get(account);
        if (trace != null && trace.captureLogged) trace.log("CHILD_CAPTURED");
    }

    public static void parentRecorded(int account) {
        Trace trace = latestCapture.get(account);
        if (trace == null) return;
        trace.parents++;
        if (trace.captureLogged) trace.log("PARENT_RECORDED count=" + trace.parents);
    }

    public static void avatarSnap(View list, float shown) {
        Trace trace = traces.get(list);
        if (trace != null) {
            trace.log("AVATAR_SNAP shown=" + shown);
            trace.arm = 2;
        }
    }
}
