package com.dazewell.gram.messages;

import android.util.SparseArray;

import org.telegram.messenger.ChatObject;
import org.telegram.messenger.DialogObject;
import org.telegram.messenger.FileLog;
import org.telegram.messenger.MessageObject;
import org.telegram.messenger.MessagesController;
import org.telegram.tgnet.TLRPC;

import tw.nekomimi.nekogram.config.ConfigItem;
import xyz.nextalone.nagram.NaConfig;

/**
 * Per-chat-type scope shared by Save Media, Save Deleted Messages and Save Edits History.
 * The sheet only narrows where a feature applies; each feature's own master switch is checked elsewhere.
 */
public class SaveScope {
    public static final int PRIVATE_CHATS = 0;
    public static final int PUBLIC_CHANNELS = 1;
    public static final int PRIVATE_CHANNELS = 2;
    public static final int PUBLIC_GROUPS = 3;
    public static final int PRIVATE_GROUPS = 4;

    // indexed by the bucket constants above
    public static final ConfigItem[] MEDIA = {
            NaConfig.INSTANCE.getSaveMediaInPrivateChats(),
            NaConfig.INSTANCE.getSaveMediaInPublicChannels(),
            NaConfig.INSTANCE.getSaveMediaInPrivateChannels(),
            NaConfig.INSTANCE.getSaveMediaInPublicGroups(),
            NaConfig.INSTANCE.getSaveMediaInPrivateGroups(),
    };
    public static final ConfigItem[] DELETED = {
            NaConfig.INSTANCE.getSaveDeletedMessagesInPrivateChats(),
            NaConfig.INSTANCE.getSaveDeletedMessagesInPublicChannels(),
            NaConfig.INSTANCE.getSaveDeletedMessagesInPrivateChannels(),
            NaConfig.INSTANCE.getSaveDeletedMessagesInPublicGroups(),
            NaConfig.INSTANCE.getSaveDeletedMessagesInPrivateGroups(),
    };
    // Save Deleted content types. Each is a bit position in the stored masks, so the list is
    // append-only: reordering or reusing a value would silently flip what users chose to keep.
    public static final int TYPE_TEXT = 0;
    public static final int TYPE_PHOTO = 1;
    public static final int TYPE_VIDEO = 2;
    public static final int TYPE_ROUND = 3;
    public static final int TYPE_VOICE = 4;
    public static final int TYPE_MUSIC = 5;
    public static final int TYPE_FILE = 6;
    public static final int TYPE_STICKER = 7;
    public static final int TYPE_GIF = 8;
    public static final int TYPE_OTHER = 9;
    public static final int TYPE_COUNT = 10;
    public static final int ALL_TYPES = (1 << TYPE_COUNT) - 1;

    // indexed by bucket; each holds the TYPE_* bits that are NOT kept, so absent or 0 keeps everything
    public static final ConfigItem[] DELETED_TYPES_EXCLUDED = {
            NaConfig.INSTANCE.getSaveDeletedTypesExcludedInPrivateChats(),
            NaConfig.INSTANCE.getSaveDeletedTypesExcludedInPublicChannels(),
            NaConfig.INSTANCE.getSaveDeletedTypesExcludedInPrivateChannels(),
            NaConfig.INSTANCE.getSaveDeletedTypesExcludedInPublicGroups(),
            NaConfig.INSTANCE.getSaveDeletedTypesExcludedInPrivateGroups(),
    };
    public static final ConfigItem[] EDITS = {
            NaConfig.INSTANCE.getSaveEditsHistoryInPrivateChats(),
            NaConfig.INSTANCE.getSaveEditsHistoryInPublicChannels(),
            NaConfig.INSTANCE.getSaveEditsHistoryInPrivateChannels(),
            NaConfig.INSTANCE.getSaveEditsHistoryInPublicGroups(),
            NaConfig.INSTANCE.getSaveEditsHistoryInPrivateGroups(),
    };

    /**
     * @return a bucket constant, or -1 when the chat can't be classified (not cached, folder id, 0).
     */
    public static int bucket(int accountId, long dialogId) {
        // secret chat ids are positive, so they must be told apart before the sign-based checks
        if (DialogObject.isEncryptedDialog(dialogId) || DialogObject.isUserDialog(dialogId)) {
            return PRIVATE_CHATS;
        }
        TLRPC.Chat chat = MessagesController.getInstance(accountId).getChat(Math.abs(dialogId));
        if (chat == null) {
            return -1;
        }
        boolean isPublic = ChatObject.isPublic(chat);
        if (ChatObject.isChannelAndNotMegaGroup(chat)) {
            return isPublic ? PUBLIC_CHANNELS : PRIVATE_CHANNELS;
        }
        return isPublic ? PUBLIC_GROUPS : PRIVATE_GROUPS;
    }

    /**
     * An unclassifiable chat is allowed, so saving fails open rather than silently dropping a message.
     */
    public static boolean allows(int accountId, long dialogId, ConfigItem[] items) {
        int bucket = bucket(accountId, dialogId);
        return bucket < 0 || items[bucket].Bool();
    }

    public static boolean allowsDeleted(int accountId, long dialogId) {
        return allows(accountId, dialogId, DELETED);
    }

    public static boolean allowsEdits(int accountId, long dialogId) {
        return allows(accountId, dialogId, EDITS);
    }

    /**
     * Stray bits from a hand-edited or imported value are dropped here rather than migrated.
     */
    public static int excludedTypes(int bucket) {
        return DELETED_TYPES_EXCLUDED[bucket].Int() & ALL_TYPES;
    }

    /**
     * What a deleted message counts as in the Save Deleted type list. Media decides, so a captioned
     * photo is a photo; link previews and rich text are text. Checked from the raw message only, so
     * the on-screen decision in ChatActivity and the save in AyuMessagesController always agree.
     */
    public static int contentType(TLRPC.Message message) {
        if (message.action != null && !(message.action instanceof TLRPC.TL_messageActionEmpty)) {
            return TYPE_OTHER;
        }
        if (message.rich_message != null) {
            return TYPE_TEXT;
        }
        TLRPC.MessageMedia media = MessageObject.getMedia(message);
        // the helpers below also look inside a web page's document, which would file a link as a video
        if (media == null || media instanceof TLRPC.TL_messageMediaEmpty || media instanceof TLRPC.TL_messageMediaWebPage) {
            return TYPE_TEXT;
        }
        if (MessageObject.isRoundVideoMessage(message)) {
            return TYPE_ROUND;
        }
        if (MessageObject.isVoiceMessage(message)) {
            return TYPE_VOICE;
        }
        TLRPC.Document document = media.document;
        // by attribute alone: isAnimatedStickerMessage reads message.dialog_id, and the TGS check wants thumbs,
        // neither of which a stored copy is sure to carry
        if (MessageObject.isAnyKindOfStickerOrEmoji(document)) {
            return TYPE_STICKER;
        }
        if (MessageObject.isGifMessage(message)) {
            return TYPE_GIF;
        }
        if (MessageObject.isMusicMessage(message)) {
            return TYPE_MUSIC;
        }
        if (MessageObject.isVideoMessage(message)) {
            return TYPE_VIDEO;
        }
        if (media instanceof TLRPC.TL_messageMediaPhoto) {
            return TYPE_PHOTO;
        }
        if (document != null) {
            return TYPE_FILE;
        }
        return TYPE_OTHER;
    }

    /**
     * Whether the Save Deleted type list keeps this message. Fails open on a missing message, an
     * unclassifiable chat or any classification error: it runs on the delete path, where throwing
     * would lose the message instead of keeping it.
     */
    public static boolean allowsDeletedContent(int accountId, long dialogId, TLRPC.Message message) {
        if (message == null) {
            return true;
        }
        try {
            int bucket = bucket(accountId, dialogId);
            return bucket < 0 || (excludedTypes(bucket) & (1 << contentType(message))) == 0;
        } catch (Exception e) {
            FileLog.e(e);
            return true;
        }
    }

    /**
     * Whether the delete dialog should offer "keep locally": not when every message it would keep
     * is of an unticked type, since the save would refuse them all. An album or a selection counts
     * if any part is kept.
     */
    public static boolean offersKeepLocally(int accountId, long dialogId, MessageObject selected, MessageObject.GroupedMessages group, SparseArray<MessageObject>[] selection) {
        if (group != null && !group.messages.isEmpty()) {
            for (int i = 0; i < group.messages.size(); i++) {
                MessageObject part = group.messages.get(i);
                if (part != null && allowsDeletedContent(accountId, dialogId, part.messageOwner)) {
                    return true;
                }
            }
            return false;
        }
        if (selected != null) {
            return allowsDeletedContent(accountId, dialogId, selected.messageOwner);
        }
        if (selection == null) {
            return true;
        }
        boolean any = false;
        for (SparseArray<MessageObject> messages : selection) {
            if (messages == null) {
                continue;
            }
            for (int i = 0; i < messages.size(); i++) {
                MessageObject part = messages.valueAt(i);
                if (part == null) {
                    continue;
                }
                any = true;
                if (allowsDeletedContent(accountId, dialogId, part.messageOwner)) {
                    return true;
                }
            }
        }
        // an empty selection keeps today's behaviour rather than hiding the option
        return !any;
    }
}
