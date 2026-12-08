package com.dazewell.gram.transcribe;

import org.telegram.messenger.UserConfig;
import org.telegram.ui.Dictation.DictationAsr;

import tw.nekomimi.nekogram.helpers.TranscribeHelper;
import xyz.nextalone.nagram.NaConfig;

/**
 * Upstream's on-device speech model (tinyasr) as one of our transcription providers.
 * Upstream decides "device or server" in TranscribeButton.useLocal() and checks it before our
 * providers, so without this a non-Premium account never reaches the provider picked in settings.
 */
public final class OnDeviceTranscribe {

    private OnDeviceTranscribe() {}

    /**
     * Whether a voice or round message should go to the on-device model, before availability and
     * length are checked. Secret chats always stay on the device whatever the provider: their audio
     * is end-to-end encrypted and sending it to a cloud provider would undo that.
     */
    public static boolean wantsLocal(int account, boolean secret) {
        if (secret) {
            return true;
        }
        switch (NaConfig.INSTANCE.getTranscribeProvider().Int()) {
            case TranscribeHelper.TRANSCRIBE_ON_DEVICE:
                return true;
            case TranscribeHelper.TRANSCRIBE_AUTO:
                if (!UserConfig.getInstance(account).isPremium()) {
                    return !autoUsesCloud();
                }
                return DictationAsr.isLocalTranscription(account);
            case 1: // Telegram Premium: upstream's own rule (always local without Premium, its toggle with it)
                return DictationAsr.isLocalTranscription(account);
            default:
                return false;
        }
    }

    public static boolean isAvailable(int account) {
        return DictationAsr.isLocalTranscriptionAvailable(account);
    }

    /** Auto with a cloud key filled in keeps using that cloud chain, as it did before on-device existed. */
    public static boolean autoUsesCloud() {
        return TranscribeHelper.isProviderConfigured(TranscribeHelper.TRANSCRIBE_GEMINI)
                || TranscribeHelper.isProviderConfigured(TranscribeHelper.TRANSCRIBE_OPENAI)
                || TranscribeHelper.isProviderConfigured(TranscribeHelper.TRANSCRIBE_WORKERSAI);
    }
}
