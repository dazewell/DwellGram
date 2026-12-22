package com.dazewell.gram.notifprofiles;

// The stored numbers of the profiles kept locally. Apart from NotificationProfiles so NotificationSchedule has no
// Android code behind it and tests/ can run it without a phone. Use the names on NotificationProfiles everywhere else.
final class NotificationProfileIds {

    static final int LOUD = 0;
    static final int PASSIVE = 1;

    private NotificationProfileIds() {
    }
}
