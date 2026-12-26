package com.dazewell.gram.helpers;

import android.text.TextUtils;

import org.telegram.SQLite.SQLiteCursor;
import org.telegram.messenger.AutoDeleteMediaTask;
import org.telegram.messenger.FileLoader;
import org.telegram.messenger.FileLog;
import org.telegram.messenger.MessagesStorage;
import org.telegram.messenger.UserConfig;
import org.telegram.messenger.VideoEditedInfo;
import org.telegram.tgnet.NativeByteBuffer;
import org.telegram.tgnet.TLRPC;

import java.io.File;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/**
 * Keeps the automatic cache cleanup off the files of messages that have not been sent yet. A failed video message can
 * wait in the chat for days, and its recording has no dialog on record, so the cleanup files it under the shortest
 * keep period (a week by default) and would leave a retry with nothing to send.
 */
public final class UnsentMediaGuard {

    private static final long TIMEOUT_SECONDS = 10;
    private static final String[] TABLES = {"messages_v2", "scheduled_messages_v2", "quick_replies_messages"};

    private UnsentMediaGuard() {
    }

    // Called on cacheClearQueue before the cleanup lists any file. The locks last for the process, which only delays
    // the cleanup of a message sent or deleted since. False means a database could not be read, so nothing may be deleted.
    public static boolean lockFiles() {
        com.dazewell.gram.composer.PastedImagesStore.lockFiles();
        for (int account = 0; account < UserConfig.MAX_ACCOUNT_COUNT; account++) {
            if (UserConfig.getInstance(account).isClientActivated() && !lockFiles(account)) {
                return false;
            }
        }
        return true;
    }

    private static boolean lockFiles(int account) {
        final MessagesStorage storage = MessagesStorage.getInstance(account);
        final long selfId = UserConfig.getInstance(account).clientUserId;
        final boolean[] done = new boolean[1];
        final CountDownLatch latch = new CountDownLatch(1);
        storage.getStorageQueue().postRunnable(() -> {
            try {
                for (String table : TABLES) {
                    lockTable(storage, table, selfId);
                }
                done[0] = true;
            } catch (Exception e) {
                FileLog.e(e);
            } finally {
                latch.countDown();
            }
        });
        try {
            return latch.await(TIMEOUT_SECONDS, TimeUnit.SECONDS) && done[0];
        } catch (InterruptedException e) {
            FileLog.e(e);
            return false;
        }
    }

    private static void lockTable(MessagesStorage storage, String table, long selfId) throws Exception {
        final SQLiteCursor cursor = storage.getDatabase().queryFinalized("SELECT data FROM " + table + " WHERE mid < 0 AND send_state IN (1,2)");
        try {
            while (cursor.next()) {
                final NativeByteBuffer data = cursor.byteBufferValue(0);
                if (data == null) {
                    continue;
                }
                final TLRPC.Message message = TLRPC.Message.TLdeserialize(data, data.readInt32(false), false);
                if (message != null) {
                    message.readAttachPath(data, selfId);
                    lockMessage(message);
                }
                data.reuse();
            }
        } finally {
            cursor.dispose();
        }
    }

    private static void lockMessage(TLRPC.Message message) {
        lock(message.attachPath);
        // a trimmed recording is converted again on a retry, from the untrimmed one
        final String edit = message.params == null ? null : message.params.get("ve");
        if (edit != null) {
            final VideoEditedInfo info = new VideoEditedInfo();
            if (info.parseString(edit)) {
                lock(info.originalPath);
            }
        }
        // the thumbnail goes up with the video, and a missing one fails the whole send
        if (message.media != null && message.media.document != null) {
            for (TLRPC.PhotoSize size : message.media.document.thumbs) {
                if (size.location != null) {
                    lock(new File(FileLoader.getDirectory(FileLoader.MEDIA_DIR_CACHE), size.location.volume_id + "_" + size.location.local_id + ".jpg").getAbsolutePath());
                }
            }
        }
    }

    private static void lock(String path) {
        if (!TextUtils.isEmpty(path) && !path.startsWith("http")) {
            AutoDeleteMediaTask.lockFile(path);
        }
    }
}
