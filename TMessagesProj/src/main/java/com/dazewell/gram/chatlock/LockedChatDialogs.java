package com.dazewell.gram.chatlock;

import android.app.Dialog;

import org.telegram.messenger.FileLog;
import org.telegram.ui.ActionBar.BottomSheet;

import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.Iterator;

/**
 * Per-chat editors that show themselves instead of going through the fragment's showDialog(), so nothing closes them
 * when the app leaves the screen. Each is a window of its own, above the passcode cover, and would stay usable once the
 * chat behind it has locked again. {@link ChatLockController#clearUnlocked} closes them. Main thread only.
 */
public final class LockedChatDialogs {

    private static final class Entry {
        final WeakReference<Dialog> dialog;
        final Runnable beforeClose;

        Entry(Dialog dialog, Runnable beforeClose) {
            this.dialog = new WeakReference<>(dialog);
            this.beforeClose = beforeClose;
        }
    }

    private static final ArrayList<Entry> OPEN = new ArrayList<>();

    private LockedChatDialogs() {}

    public static <D extends Dialog> D track(D dialog) {
        return track(dialog, null);
    }

    /** {@code beforeClose} runs only when the lock closes the dialog, for one that applies its value however it is dismissed. */
    public static <D extends Dialog> D track(D dialog, Runnable beforeClose) {
        for (Iterator<Entry> it = OPEN.iterator(); it.hasNext(); ) {
            Dialog open = it.next().dialog.get();
            if (open == null || !open.isShowing()) it.remove();
        }
        if (dialog != null) OPEN.add(new Entry(dialog, beforeClose));
        return dialog;
    }

    static void closeAll() {
        ArrayList<Entry> open = new ArrayList<>(OPEN);
        OPEN.clear();
        // the last opened first, so none is left behind without the one it belongs to
        for (int i = open.size() - 1; i >= 0; i--) {
            Dialog dialog = open.get(i).dialog.get();
            if (dialog == null || !dialog.isShowing()) continue;
            // still showing while it animates out: the user has already closed it, so what they picked counts
            if (dialog instanceof BottomSheet && ((BottomSheet) dialog).isDismissed()) continue;
            if (open.get(i).beforeClose != null) open.get(i).beforeClose.run();
            try {
                dialog.dismiss();
            } catch (Exception e) {
                FileLog.e(e);
            }
        }
    }
}
