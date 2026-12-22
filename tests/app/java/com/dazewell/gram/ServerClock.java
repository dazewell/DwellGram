package com.dazewell.gram;

import org.robolectric.annotation.Implementation;
import org.robolectric.annotation.Implements;
import org.telegram.tgnet.ConnectionsManager;

/** The server's time comes from native code, which would answer 0. */
@Implements(ConnectionsManager.class)
public class ServerClock {

    @Implementation
    protected int getCurrentTime() {
        return (int) (System.currentTimeMillis() / 1000);
    }
}
