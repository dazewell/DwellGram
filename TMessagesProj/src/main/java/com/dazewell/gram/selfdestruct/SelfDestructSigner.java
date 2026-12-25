package com.dazewell.gram.selfdestruct;

import android.os.SystemClock;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.ApplicationLoader;
import org.telegram.messenger.LocaleController;
import org.telegram.messenger.MessageObject;
import org.telegram.messenger.MessagesController;
import org.telegram.messenger.R;
import org.telegram.messenger.Utilities;
import org.telegram.tgnet.ConnectionsManager;
import org.telegram.tgnet.TLRPC;
import org.telegram.ui.Components.BulletinFactory;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;

/**
 * Keeps the signature of an armed message as its entry wants it, by editing the message. One edit at a time per message:
 * a change made meanwhile is picked up when the running one is answered. Not repeated after a failure or a restart: the
 * message self-destructs with or without its signature, and a disarmed one may keep it.
 *
 * <p>Main thread only.
 */
final class SelfDestructSigner {

    /** a request without an answer for this long doesn't stand in the way any more */
    private static final long STUCK_MS = 2 * 60_000;

    private static final HashMap<String, Job> JOBS = new HashMap<>();

    private static final class Job {
        final String key;
        final int account;
        final int generation;
        /** when it started, then when its edit went out: what comes before that waits for the connection */
        long sinceMs = SystemClock.elapsedRealtime();
        /** the message as it was set up last */
        SelfDestructEntry entry;
        /** disarmed */
        boolean remove;
        /** the edit under way, 0 for none */
        int request;

        Job(String key, int account, SelfDestructEntry entry) {
            this.key = key;
            this.account = account;
            this.generation = SelfDestructStore.generation(account);
            this.entry = entry;
        }

        String wanted() {
            return remove ? "" : entry.signature;
        }

        /** A replaced message must not get its old text back. One that others keep is signed off before it goes. */
        boolean outdated() {
            return JOBS.get(key) != this || SelfDestructStore.generation(account) != generation
                    || !remove && (entry.fired && (entry.replace || entry.forAll) || !SelfDestructStore.holds(account, entry));
        }
    }

    private SelfDestructSigner() {}

    private static String key(int account, SelfDestructEntry entry) {
        return account + "_" + entry.key();
    }

    /** After {@code entry} was armed, or with {@code remove}, disarmed. */
    static void update(int account, SelfDestructEntry entry, boolean remove) {
        String key = key(account, entry);
        Job job = JOBS.get(key);
        if (job != null && SelfDestructStore.generation(account) == job.generation && !isStuck(job)) {
            if (entry != job.entry) {
                entry.signed = job.entry.signed;
                entry.signedId = job.entry.signedId;
                job.entry = entry;
                if (!remove) SelfDestructStore.put(account, entry);
            }
            job.remove = remove;
            return;
        }
        if (job != null) drop(job);
        if ((remove ? "" : entry.signature).equals(entry.signed)) return;
        job = new Job(key, account, entry);
        job.remove = remove;
        JOBS.put(key, job);
        step(job);
    }

    /** Whether an edit is under way that could land after the replacement and undo it. */
    static boolean isEditing(int account, SelfDestructEntry entry) {
        Job job = JOBS.get(key(account, entry));
        if (job == null || job.request == 0) return false;
        if (!isStuck(job)) return true;
        drop(job);
        return false;
    }

    /** Whether to wait before the message goes only for the user: the others would keep the signature. Tried once. */
    static boolean isSigningOff(int account, SelfDestructEntry entry) {
        if (!entry.signOffTried && !entry.signed.isEmpty()) {
            entry.signOffTried = true;
            update(account, entry, false);
        }
        Job job = JOBS.get(key(account, entry));
        return job != null && !isStuck(job);
    }

    private static void drop(Job job) {
        if (job.request != 0) ConnectionsManager.getInstance(job.account).cancelRequest(job.request, true);
        JOBS.remove(job.key);
    }

    private static boolean isStuck(Job job) {
        return SystemClock.elapsedRealtime() - job.sinceMs > STUCK_MS;
    }

    private static void step(Job job) {
        if (job.outdated() || job.wanted().equals(job.entry.signed)) {
            end(job, false);
            return;
        }
        SelfDestructController.withPeer(job.account, job.entry, ready -> {
            if (!ready) {
                end(job, true);
                return;
            }
            final int id = job.entry.signedId;
            SelfDestructController.getMessages(job.account, job.entry.dialogId, job.entry.channel, new ArrayList<>(List.of(id)), messages -> {
                TLRPC.Message message = null;
                for (int i = 0; messages != null && i < messages.size(); i++) {
                    if (messages.get(i).id == id) message = messages.get(i);
                }
                if (job.outdated()) {
                    end(job, false);
                } else if (message == null) {
                    end(job, true);
                } else if (message instanceof TLRPC.TL_messageEmpty || MessageObject.getDialogId(message) != job.entry.dialogId) {
                    end(job, false);
                } else {
                    edit(job, message);
                }
            });
        });
    }

    private static void edit(Job job, TLRPC.Message message) {
        final String was = job.entry.signed;
        final String signature = job.wanted();
        final String current = message.message == null ? "" : message.message;
        final String text = SelfDestructSignature.apply(current, was, signature);
        TLRPC.MessageMedia media = MessageObject.getMedia(message);
        if (text.equals(current)) {
            if (was.isEmpty()) {
                // the user wrote the very same line, which is theirs to keep
                end(job, false);
                return;
            }
            setSigned(job, signature);
            step(job);
            return;
        }
        boolean hasMedia = media != null && !(media instanceof TLRPC.TL_messageMediaEmpty) && !(media instanceof TLRPC.TL_messageMediaWebPage);
        ArrayList<TLRPC.MessageEntity> entities = entities(job.account, message, SelfDestructSignature.ownLength(current, was));
        if (entities == null || text.isEmpty() && !hasMedia) {
            end(job, true);
            return;
        }
        TLRPC.TL_messages_editMessage req = new TLRPC.TL_messages_editMessage();
        req.peer = MessagesController.getInstance(job.account).getInputPeer(job.entry.dialogId);
        req.id = message.id;
        req.message = text;
        req.flags |= 2048;
        req.entities = entities;
        req.flags |= 8;
        req.invert_media = message.invert_media;
        if (media instanceof TLRPC.TL_messageMediaWebPage && media.webpage != null && media.webpage.url != null) {
            TLRPC.TL_inputMediaWebPage page = new TLRPC.TL_inputMediaWebPage();
            page.url = media.webpage.url;
            page.force_small_media = media.force_small_media;
            page.force_large_media = media.force_large_media;
            req.media = page;
            req.flags |= 16384;
        } else {
            req.no_webpage = true;
        }
        // before the answer: if the app is killed meanwhile, disarming still knows what to look for
        setSigned(job, signature);
        job.sinceMs = SystemClock.elapsedRealtime();
        job.request = ConnectionsManager.getInstance(job.account).sendRequest(req, (response, error) -> AndroidUtilities.runOnUIThread(() -> {
            if (SelfDestructStore.generation(job.account) != job.generation) {
                end(job, false);
                return;
            }
            job.request = 0;
            if (response instanceof TLRPC.Updates) {
                Utilities.stageQueue.postRunnable(() -> MessagesController.getInstance(job.account).processUpdates((TLRPC.Updates) response, false));
            } else if (error == null || !"MESSAGE_NOT_MODIFIED".equals(error.text)) {
                // after anything but a refusal it may have been changed all the same
                if (error != null && error.code >= 400 && error.code < 500) setSigned(job, was);
                end(job, error == null || !"MESSAGE_ID_INVALID".equals(error.text));
                return;
            }
            step(job);
        }), ConnectionsManager.RequestFlagFailOnServerErrors);
    }

    private static void setSigned(Job job, String signed) {
        job.entry.signed = signed;
        if (!job.remove && SelfDestructStore.holds(job.account, job.entry)) SelfDestructStore.put(job.account, job.entry);
    }

    private static void end(Job job, boolean failed) {
        if (JOBS.get(job.key) != job) return;
        JOBS.remove(job.key);
        if (failed && !ApplicationLoader.mainInterfacePaused) {
            BulletinFactory.global().createErrorBulletin(LocaleController.getString(
                    job.wanted().isEmpty() ? R.string.SelfDestructUnsignFailed : R.string.SelfDestructSignFailed)).show();
        }
        // the replacement may be waiting for this
        SelfDestructController.sync(job.account);
    }

    /** The formatting of the first {@code length} characters, as it has to be sent. Null if some of it would be lost. */
    private static ArrayList<TLRPC.MessageEntity> entities(int account, TLRPC.Message message, int length) {
        ArrayList<TLRPC.MessageEntity> result = new ArrayList<>();
        for (TLRPC.MessageEntity entity : message.entities) {
            if (entity.offset >= length) continue;
            entity.length = Math.min(entity.length, length - entity.offset);
            if (entity instanceof TLRPC.TL_messageEntityMentionName) {
                TLRPC.InputUser user = MessagesController.getInstance(account).getInputUser(((TLRPC.TL_messageEntityMentionName) entity).user_id);
                if (user == null || user instanceof TLRPC.TL_inputUserEmpty) return null;
                TLRPC.TL_inputMessageEntityMentionName mention = new TLRPC.TL_inputMessageEntityMentionName();
                mention.user_id = user;
                mention.offset = entity.offset;
                mention.length = entity.length;
                result.add(mention);
            } else {
                result.add(entity);
            }
        }
        return result;
    }
}
