package com.dazewell.gram;

import android.app.Application;
import android.os.Handler;
import android.os.Looper;

import org.junit.Before;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.robolectric.shadows.ShadowLooper;
import org.telegram.messenger.ApplicationLoader;
import org.telegram.messenger.MessageObject;
import org.telegram.messenger.MessagesController;
import org.telegram.messenger.UserConfig;
import org.telegram.tgnet.TLRPC;

import java.io.File;
import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.time.Duration;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReferenceArray;
import java.util.function.Consumer;

/**
 * The real app on an imitated Android. The instrumented packages have their native methods do nothing, so nothing
 * reaches a server or Telegram's database. The app's statics live on from one test to the next, which is why
 * every test starts with {@link #wipe}.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 35, application = Application.class, shadows = ServerClock.class,
        instrumentedPackages = {"org.telegram.tgnet", "org.telegram.messenger", "org.telegram.SQLite"})
public abstract class AppTest {

    /** What keeps per-account preferences in statics. Add a new store here, or its restart tests can't fail. */
    private static final String[] STORES = {
            "chatlock.ChatLockController",
            "chattimezone.ChatTimeZoneController",
            "composer.PastedImagesStore",
            "eventschedule.EventScheduleCancelled",
            "eventschedule.EventScheduleController",
            "eventschedule.EventScheduleLastSetup",
            "eventschedule.EventSchedulePresetStore",
            "eventschedule.EventScheduleStore",
            "hidelastmessage.HideLastMessageController",
            "hidename.HideNameController",
            "selfdestruct.SelfDestructKept",
            "selfdestruct.SelfDestructStore",
            "statustrack.StatusTrackController",
    };

    @Before
    public final void startApp() throws Exception {
        ApplicationLoader.applicationContext = RuntimeEnvironment.getApplication();
        ApplicationLoader.applicationHandler = new Handler(Looper.getMainLooper());
        ApplicationLoader.applicationLoaderInstance = new ApplicationLoader();
        Field user = UserConfig.class.getDeclaredField("currentUser");
        user.setAccessible(true);
        for (int account = 0; account < UserConfig.MAX_ACCOUNT_COUNT; account++) {
            user.set(UserConfig.getInstance(account), null);
        }
        wipe();
    }

    /** A new phone: nothing saved, nothing in memory. */
    protected static void wipe() throws Exception {
        String[] files = new File(ApplicationLoader.applicationContext.getDataDir(), "shared_prefs").list();
        if (files != null) {
            for (String file : files) {
                ApplicationLoader.applicationContext.getSharedPreferences(file.replace(".xml", ""), 0).edit().clear().commit();
            }
        }
        // MessagesController keeps the file it opened in the first test that asked for it
        for (int account = 0; account < UserConfig.MAX_ACCOUNT_COUNT; account++) {
            MessagesController.getNotificationsSettings(account).edit().clear().commit();
        }
        restart();
    }

    /** What a killed app forgets: the stores lose what they hold in memory and have to read it back. */
    protected static void restart() throws Exception {
        for (String store : STORES) {
            for (Field field : Class.forName("com.dazewell.gram." + store).getDeclaredFields()) {
                if (!Modifier.isStatic(field.getModifiers())) continue;
                field.setAccessible(true);
                Object value = field.get(null);
                if (value instanceof Map) {
                    ((Map<?, ?>) value).clear();
                } else if (value instanceof AtomicReferenceArray) {
                    AtomicReferenceArray<?> slots = (AtomicReferenceArray<?>) value;
                    for (int i = 0; i < slots.length(); i++) slots.set(i, null);
                } else if (field.getType() == long.class && !Modifier.isFinal(field.getModifiers())) {
                    // one bit per account
                    field.setLong(null, 0);
                }
            }
        }
    }

    protected static void signIn(int account, long userId) {
        TLRPC.TL_user user = new TLRPC.TL_user();
        user.id = userId;
        UserConfig.getInstance(account).setCurrentUser(user);
    }

    /** An incoming text from {@code userId} in their private chat. */
    protected static MessageObject incoming(int account, long userId, int id, String text) {
        TLRPC.TL_message message = new TLRPC.TL_message();
        message.id = id;
        message.message = text;
        message.date = (int) (System.currentTimeMillis() / 1000);
        message.peer_id = new TLRPC.TL_peerUser();
        message.peer_id.user_id = userId;
        message.from_id = message.peer_id;
        message.media = new TLRPC.TL_messageMediaEmpty();
        return new MessageObject(account, message, false, false);
    }

    /** Lets a queue, given as its post method, finish what it has, then runs what that posted to the main thread. */
    protected static void settle(Consumer<Runnable> queue) throws InterruptedException {
        CountDownLatch done = new CountDownLatch(1);
        queue.accept(done::countDown);
        if (!done.await(10, TimeUnit.SECONDS)) throw new AssertionError("the queue never got there");
        ShadowLooper.shadowMainLooper().idle();
    }

    /** Moves the main thread's clock, running what comes due. */
    protected static void pass(Duration time) {
        ShadowLooper.shadowMainLooper().idleFor(time);
    }
}
