package com.dazewell.gram.composer;

import android.content.Context;
import android.content.SharedPreferences;
import android.text.TextUtils;

import org.json.JSONArray;
import org.json.JSONObject;
import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.ApplicationLoader;
import org.telegram.messenger.DispatchQueue;
import org.telegram.messenger.FileLog;
import org.telegram.messenger.MediaController;

import java.io.File;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;

/**
 * Images pasted into a message that is not sent yet, one list per account, chat, topic and chat mode.
 *
 * <p>The user leaves for another app between two pastes, where the app lock closes the photo screen and the system
 * may kill this app, so every change is written to disk. Edits live in memory only: after a kill an image comes back
 * unedited, on the photo screen, where the user sees that before sending it. UI thread only.
 */
public final class PastedImagesStore {

    /** One album, so the images always go out as one message with one caption. */
    public static final int LIMIT = 10;

    /** Images left behind longer than this don't join a new paste. */
    static final long KEEP_MS = 60 * 60 * 1000L;

    private static final String PREFIX = "pastedimages_";
    /** Ends the key of a chat's discarded images. {@link #dropOld} deletes what a kill left there. */
    private static final String DISCARDED = "_discarded";

    public static final class Image {
        public final MediaController.PhotoEntry entry;
        /** False while the file is still being copied from the clipboard. */
        public boolean ready;

        Image(String path, boolean ready) {
            entry = new MediaController.PhotoEntry(0, -1, 0, path, 0, false, 0, 0, 0);
            this.ready = ready;
        }
    }

    // keyed by account and chat, see key()
    private static final HashMap<String, ArrayList<Image>> lists = new HashMap<>();
    // one thread, so an older list can't be written over a newer one
    private static final DispatchQueue writeQueue = new DispatchQueue("pastedImagesQueue");

    private PastedImagesStore() {
    }

    private static SharedPreferences prefs(int account) {
        return ApplicationLoader.applicationContext.getSharedPreferences(PREFIX + account, Context.MODE_PRIVATE);
    }

    public static String chatKey(long dialogId, long threadId, int chatMode) {
        return dialogId + "_" + threadId + "_" + chatMode;
    }

    private static String key(int account, String chat) {
        return account + "/" + chat;
    }

    /** The live list; change it only through this class. */
    public static ArrayList<Image> get(int account, String chat) {
        ArrayList<Image> list = lists.get(key(account, chat));
        if (list == null) {
            list = new ArrayList<>();
            for (Image image : parse(prefs(account).getString(chat, null))) {
                if (new File(image.entry.path).exists()) {
                    image.entry.setOrientation(AndroidUtilities.getImageOrientation(image.entry.path));
                    list.add(image);
                }
            }
            lists.put(key(account, chat), list);
        }
        return list;
    }

    /** Takes a place in the list at once, so the images keep the order they were pasted in. */
    public static Image add(int account, String chat, String path) {
        final Image image = new Image(path, false);
        get(account, chat).add(image);
        return image;
    }

    /** The file is complete. False when the image was removed meanwhile, and the file goes too. */
    public static boolean setReady(int account, String chat, Image image) {
        if (!get(account, chat).contains(image)) {
            delete(image);
            return false;
        }
        image.ready = true;
        save(account, chat);
        return true;
    }

    /** Leaves the files alone when the image is no longer in the list, as they may be on their way out. */
    public static void remove(int account, String chat, Image image) {
        if (get(account, chat).remove(image)) {
            delete(image); // before the record goes, or a kill in between leaves the file behind for good
            save(account, chat);
        }
    }

    /** Forgets the images and leaves their files to the caller. */
    public static ArrayList<Image> take(int account, String chat) {
        final ArrayList<Image> list = get(account, chat);
        final ArrayList<Image> taken = new ArrayList<>(list);
        list.clear();
        save(account, chat);
        return taken;
    }

    /** Undoes {@link #take}, ahead of anything pasted since. */
    public static void putBack(int account, String chat, List<Image> images) {
        get(account, chat).addAll(0, images);
        save(account, chat);
    }

    /** Takes the images off the chat but keeps them on record while Undo is offered, or a kill would leave their files behind. */
    public static ArrayList<Image> discard(int account, String chat) {
        final ArrayList<Image> discarded = new ArrayList<>(get(account, chat));
        discarded.removeIf(image -> !image.ready); // the end of its copy deletes the file
        putBack(account, chat + DISCARDED, discarded); // first, so a kill in between loses nothing
        take(account, chat);
        return discarded;
    }

    public static void undoDiscard(int account, String chat, ArrayList<Image> images) {
        images.retainAll(get(account, chat + DISCARDED)); // a logout may have deleted them
        get(account, chat + DISCARDED).removeAll(images);
        putBack(account, chat, images);
        save(account, chat + DISCARDED);
    }

    public static void deleteDiscarded(int account, String chat, List<Image> images) {
        for (Image image : images) {
            remove(account, chat + DISCARDED, image);
        }
    }

    /** Drops what the user left behind in any chat, and images whose file is gone, which clearing the cache does. */
    public static void dropOld(int account) {
        for (String chat : new ArrayList<>(prefs(account).getAll().keySet())) {
            final ArrayList<Image> list = get(account, chat);
            long newest = 0;
            for (Iterator<Image> it = list.iterator(); it.hasNext(); ) {
                final Image image = it.next();
                final MediaController.PhotoEntry entry = image.entry;
                if (!image.ready) {
                    newest = Long.MAX_VALUE;
                } else if (!new File(entry.path).exists() || entry.imagePath != null && !new File(entry.imagePath).exists()) {
                    it.remove();
                    delete(image);
                } else {
                    newest = Math.max(newest, new File(entry.path).lastModified());
                }
            }
            if (newest < System.currentTimeMillis() - KEEP_MS) {
                delete(list); // before the record goes, see remove()
                take(account, chat);
            } else {
                save(account, chat);
            }
        }
    }

    /** The next login into this slot must not find these images. */
    public static void clearAccountState(int account) {
        // the lists stay, emptied: a copy that ends after this finds its image gone and deletes the file
        for (Map.Entry<String, ArrayList<Image>> list : lists.entrySet()) {
            if (list.getKey().startsWith(account + "/")) {
                delete(list.getValue());
                list.getValue().clear();
            }
        }
        final SharedPreferences prefs = prefs(account);
        for (Object value : prefs.getAll().values()) {
            delete(parse(value instanceof String ? (String) value : null));
        }
        prefs.edit().clear().apply();
        writeQueue.postRunnable(() -> prefs.edit().clear().commit()); // after the writes that still wait
    }

    public static void save(int account, String chat) {
        final JSONArray array = new JSONArray();
        try {
            for (Image image : get(account, chat)) {
                // a half-copied file must not come back after a restart
                if (image.ready) {
                    array.put(new JSONObject().put("path", image.entry.path).put("spoiler", image.entry.hasSpoiler));
                }
            }
        } catch (Exception e) {
            FileLog.e(e);
            return;
        }
        final String value = array.length() == 0 ? null : array.toString();
        final SharedPreferences prefs = prefs(account);
        // commit(): a copy can finish after the app went to the background, where a queued apply() dies with it
        writeQueue.postRunnable(() -> {
            if (value == null) {
                prefs.edit().remove(chat).commit();
            } else {
                prefs.edit().putString(chat, value).commit();
            }
        });
    }

    /** Lets a test wait for the writes. */
    static void afterWrites(Runnable runnable) {
        writeQueue.postRunnable(runnable);
    }

    private static ArrayList<Image> parse(String value) {
        final ArrayList<Image> list = new ArrayList<>();
        if (value == null) {
            return list;
        }
        try {
            final JSONArray array = new JSONArray(value);
            for (int i = 0; i < array.length() && list.size() < LIMIT; i++) {
                final JSONObject object = array.optJSONObject(i);
                final String path = object == null ? null : object.optString("path");
                if (TextUtils.isEmpty(path)) {
                    continue;
                }
                final Image image = new Image(path, true);
                image.entry.hasSpoiler = object.optBoolean("spoiler");
                list.add(image);
            }
        } catch (Exception e) {
            FileLog.e(e);
        }
        return list;
    }

    static void delete(List<Image> images) {
        for (Image image : images) {
            delete(image);
        }
    }

    static void delete(Image image) {
        final MediaController.PhotoEntry entry = image.entry;
        final String[] paths = {entry.path, entry.imagePath, entry.thumbPath, entry.filterPath, entry.paintPath, entry.fullPaintPath,
                entry.croppedPaintPath, entry.editedInfo == null ? null : entry.editedInfo.paintPath};
        try {
            for (String path : paths) {
                if (path != null) {
                    new File(path).delete();
                }
            }
        } catch (Exception e) {
            FileLog.e(e);
        }
    }
}
