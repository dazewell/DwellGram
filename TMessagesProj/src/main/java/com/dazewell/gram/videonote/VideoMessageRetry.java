package com.dazewell.gram.videonote;

import android.text.TextUtils;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.DispatchQueue2;
import org.telegram.messenger.FileLoader;
import org.telegram.messenger.MediaController;
import org.telegram.messenger.MessageObject;
import org.telegram.messenger.SendMessagesHelper;
import org.telegram.messenger.Utilities;
import org.telegram.ui.Components.AlertsCreator;

import java.io.File;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;

/**
 * A tap on a video message that is still uploading stops the upload and keeps the message, as a failed one with a
 * retry arrow. Stock deletes it, and the recording usually exists nowhere else. Every tap on the circle and on its
 * button reaches ChatActivity.didPressCancelSendButton, which asks here first. The message menu's Cancel Sending does
 * not, so that stays the deliberate way to drop one. UI thread only.
 */
public final class VideoMessageRetry {

    // the recorder writes until it closes the file, well under a second after the send
    private static final long STILL_WRITING_MS = 1500;
    private static final long CONVERSION_POLL_MS = 50;

    // "account_id" of the messages whose upload was told to stop and hasn't finished stopping
    private static final HashSet<String> stopping = new HashSet<>();

    private VideoMessageRetry() {
    }

    // The failed video messages that carry the arrow, whether a tap or the network stopped them.
    public static boolean needsRetry(MessageObject message) {
        return isUnsentVideoMessage(message) && message.isSendError();
    }

    // Returns true when the tap was handled here and must not reach the stock cancel, which deletes.
    public static boolean onPress(MessageObject message, Runnable onRetried) {
        if (!isUnsentVideoMessage(message)) {
            return false;
        }
        if (stopping.contains(key(message))) {
            return true;
        }
        if (message.isSendError()) {
            retry(message, onRetried);
            return true;
        }
        final SendMessagesHelper helper = SendMessagesHelper.getInstance(message.currentAccount);
        // Once it is uploaded there is nothing left to stop, and a retry could race the send already in flight.
        if (!helper.isSendingMessage(message.getId()) && !isStillWriting(message)) {
            helper.cancelSendingMessage(new ArrayList<>(Collections.singletonList(message)), true);
        }
        return true;
    }

    // Runs onStopped once nothing of a cancelled upload can still report a failure. Those reports carry only the file's
    // path (or the message itself, for a conversion), so one that came after a retry would fail the retry too.
    public static void whenStopped(MessageObject message, Runnable onStopped) {
        final String key = key(message);
        if (stopping.add(key)) {
            awaitConversion(message, () -> {
                stopping.remove(key);
                if (!message.deleted) {
                    onStopped.run();
                }
            });
        }
    }

    private static void awaitConversion(MessageObject message, Runnable onStopped) {
        if (MediaController.getInstance().isVideoConverting(message)) {
            AndroidUtilities.runOnUIThread(() -> awaitConversion(message, onStopped), CONVERSION_POLL_MS);
            return;
        }
        // The same hops as the failure takes: FileLoader.cancelFileUpload, didFailedUploadingFile, then
        // ImageLoader.fileDidFailedUpload. Each queue runs in order, so this arrives right behind it.
        final DispatchQueue2 loaderQueue = FileLoader.getInstance(message.currentAccount).getFileLoaderQueue();
        loaderQueue.postRunnable(() -> loaderQueue.postRunnable(() ->
                Utilities.stageQueue.postRunnable(() -> AndroidUtilities.runOnUIThread(onStopped))));
    }

    private static String key(MessageObject message) {
        return message.currentAccount + "_" + message.getId();
    }

    private static void retry(MessageObject message, Runnable onRetried) {
        final int account = message.currentAccount;
        AlertsCreator.ensurePaidMessageConfirmation(account, message.getDialogId(), 1, payStars -> {
            // the Stars prompt can sit open while the menu's Retry or Delete runs
            if (message.isSendError() && !message.deleted && SendMessagesHelper.getInstance(account).retrySendMessage(message, false, payStars)) {
                onRetried.run();
            }
        });
    }

    // A round goes out before the recorder has closed its file. A retry in that moment would upload a broken video.
    // notReadyYet is never cleared on the sent message, so it only says who wrote the file, not that it is still open.
    private static boolean isStillWriting(MessageObject message) {
        return message.videoEditedInfo != null && message.videoEditedInfo.notReadyYet
                && !TextUtils.isEmpty(message.messageOwner.attachPath)
                && System.currentTimeMillis() - new File(message.messageOwner.attachPath).lastModified() < STILL_WRITING_MS;
    }

    private static boolean isUnsentVideoMessage(MessageObject message) {
        return message != null && message.messageOwner != null && message.getId() < 0 && message.isOut()
                && (message.isSending() || message.isSendError()) && !message.isEditing() && !message.isForwarded()
                && (message.isRoundVideo() || isSpoilerTake(message));
    }

    // A round sent with Spoiler on goes out as an ordinary video (RoundSpoiler.asVideo). What still tells it from a
    // gallery video is its source, which the recorder keeps in the app's own folders.
    private static boolean isSpoilerTake(MessageObject message) {
        // the stored flag, not hasMediaSpoilers(), which the "show spoilers directly" setting turns off
        if (message.type != MessageObject.TYPE_VIDEO || message.messageOwner.media == null || !message.messageOwner.media.spoiler
                || message.hasValidGroupId() || message.messageOwner.params == null) {
            return false;
        }
        final String source = message.messageOwner.params.get("originalPath");
        return source != null && (isInside(source, FileLoader.MEDIA_DIR_DOCUMENT) || isInside(source, FileLoader.MEDIA_DIR_CACHE));
    }

    private static boolean isInside(String path, int dirType) {
        final File dir = FileLoader.getDirectory(dirType);
        return dir != null && path.startsWith(dir.getAbsolutePath() + File.separator);
    }
}
