package com.dazewell.gram.composer;

import android.content.Context;
import android.content.SharedPreferences;
import android.text.TextUtils;

import org.json.JSONArray;
import org.json.JSONObject;
import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.ApplicationLoader;
import org.telegram.messenger.AutoDeleteMediaTask;
import org.telegram.messenger.DispatchQueue;
import org.telegram.messenger.FileLog;
import org.telegram.messenger.MediaController;
import org.telegram.messenger.UserConfig;
import org.telegram.messenger.VideoEditedInfo;

import java.io.File;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.Map;

/**
 * Images pasted into a message that is not sent yet, one list per account, chat, topic and chat mode.
 *
 * <p>The user leaves for another app between two pastes, where the system may kill this one, so every change
 * is written to disk. UI thread only, except {@link #lockFiles}.
 */
public final class PastedImagesStore {

    /** One album, so the images always go out as one message with one caption. */
    public static final int LIMIT = 10;

    private static final String PREFIX = "pastedimages_";

    public static final class Image {
        public final MediaController.PhotoEntry entry;
        /** False while the file is still being copied from the clipboard. */
        public boolean ready;

        Image(String path, boolean ready) {
            entry = new MediaController.PhotoEntry(0, -1, 0, path, 0, false, 0, 0, 0);
            this.ready = ready;
        }

        /** What goes out: the edited copy once there is one. */
        public String shownPath() {
            return entry.imagePath != null ? entry.imagePath : entry.path;
        }

        /** What the row shows: an animated sticker or emoji is not drawn into the edited copy, only into its thumbnail. */
        public String thumbPath() {
            return entry.editedInfo != null && entry.thumbPath != null ? entry.thumbPath : shownPath();
        }

        /** Never falls back to the pasted original: the lost edit may have covered something up. */
        private boolean hasFiles() {
            return new File(shownPath()).exists()
                    && (entry.editedInfo == null || TextUtils.isEmpty(entry.editedInfo.paintPath) || new File(entry.editedInfo.paintPath).exists());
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
                if (!image.hasFiles()) {
                    continue;
                }
                image.entry.setOrientation(AndroidUtilities.getImageOrientation(image.entry.path));
                list.add(image);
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
            save(account, chat);
            delete(image);
        }
    }

    /** The next login into this slot must not find these images. */
    public static void clearAccountState(int account) {
        // the lists stay, emptied: a copy that ends after this finds its image gone and deletes the file
        for (Map.Entry<String, ArrayList<Image>> list : lists.entrySet()) {
            if (list.getKey().startsWith(account + "/")) {
                for (Image image : list.getValue()) {
                    delete(image);
                }
                list.getValue().clear();
            }
        }
        final SharedPreferences prefs = prefs(account);
        for (Object value : prefs.getAll().values()) {
            for (Image image : parse(value instanceof String ? (String) value : null)) {
                delete(image);
            }
        }
        prefs.edit().clear().apply();
        writeQueue.postRunnable(() -> prefs.edit().clear().commit()); // after the writes that still wait
    }

    /** Forgets the images and leaves their files to whoever sends them. */
    public static ArrayList<Image> take(int account, String chat) {
        final ArrayList<Image> list = get(account, chat);
        final ArrayList<Image> taken = new ArrayList<>(list);
        list.clear();
        save(account, chat);
        return taken;
    }

    /** Drops images whose file is gone, which clearing the cache does. */
    public static void dropMissing(int account, String chat) {
        boolean changed = false;
        for (Iterator<Image> it = get(account, chat).iterator(); it.hasNext(); ) {
            final Image image = it.next();
            if (image.ready && !image.hasFiles()) {
                it.remove();
                changed = true;
            }
        }
        if (changed) {
            save(account, chat);
        }
    }

    public static void save(int account, String chat) {
        final JSONArray array = new JSONArray();
        try {
            for (Image image : get(account, chat)) {
                // a half-copied file must not come back after a restart
                if (image.ready) {
                    array.put(new JSONObject()
                            .put("path", image.entry.path)
                            .putOpt("edited", image.entry.imagePath)
                            .putOpt("thumb", image.entry.thumbPath)
                            .putOpt("animated", image.entry.editedInfo == null ? null : image.entry.editedInfo.getString())
                            .put("spoiler", image.entry.hasSpoiler));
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
                final String edited = object.optString("edited");
                image.entry.imagePath = TextUtils.isEmpty(edited) ? null : edited;
                final String thumb = object.optString("thumb");
                image.entry.thumbPath = TextUtils.isEmpty(thumb) ? null : thumb;
                final String animated = object.optString("animated");
                if (!TextUtils.isEmpty(animated)) {
                    final VideoEditedInfo info = new VideoEditedInfo();
                    if (!info.parseString(animated)) {
                        continue; // without it the image would go out with the drawing missing
                    }
                    info.estimatedDuration = info.endTime - info.startTime; // not part of the string
                    image.entry.editedInfo = info;
                }
                image.entry.hasSpoiler = object.optBoolean("spoiler");
                list.add(image);
            }
        } catch (Exception e) {
            FileLog.e(e);
        }
        return list;
    }

    private static void delete(Image image) {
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

    /** Keeps the automatic cache cleanup off images that wait to be sent. Any thread. */
    public static void lockFiles() {
        for (int account = 0; account < UserConfig.MAX_ACCOUNT_COUNT; account++) {
            for (Object value : prefs(account).getAll().values()) {
                for (Image image : parse(value instanceof String ? (String) value : null)) {
                    AutoDeleteMediaTask.lockFile(image.entry.path);
                    AutoDeleteMediaTask.lockFile(image.entry.imagePath);
                    AutoDeleteMediaTask.lockFile(image.entry.thumbPath);
                    if (image.entry.editedInfo != null) {
                        AutoDeleteMediaTask.lockFile(image.entry.editedInfo.paintPath);
                    }
                }
            }
        }
    }
}
