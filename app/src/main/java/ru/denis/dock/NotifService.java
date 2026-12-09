package ru.denis.dock;

import android.app.Notification;
import android.content.pm.PackageManager;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.Icon;
import android.os.Bundle;
import android.os.Parcelable;
import android.os.SystemClock;
import android.service.notification.NotificationListenerService;
import android.service.notification.StatusBarNotification;

import java.util.Arrays;
import java.util.HashSet;
import java.util.Set;

/**
 * Picks up messenger notifications on the TV (Telegram with both family accounts, etc.)
 * and hands them to KeyService, which shows a card in the corner over any app or film.
 */
public class NotifService extends NotificationListenerService {

    private static final Set<String> APPS = new HashSet<>(Arrays.asList(
            "org.telegram.messenger", "org.telegram.messenger.web", "org.telegram.messenger.beta",
            "org.thunderdog.challegram", "com.whatsapp", "com.vkontakte.android", "com.vk.im",
            "ru.oneme.app", "com.viber.voip"));

    private String lastKey = "";
    private long lastAt = 0;

    @Override
    public void onNotificationPosted(StatusBarNotification sbn) {
        try {
            if (!APPS.contains(sbn.getPackageName())) return;
            Notification n = sbn.getNotification();
            if ((n.flags & Notification.FLAG_GROUP_SUMMARY) != 0) return;
            if ((n.flags & Notification.FLAG_ONGOING_EVENT) != 0) return;
            Bundle ex = n.extras;
            CharSequence title = ex.getCharSequence(Notification.EXTRA_TITLE);
            CharSequence text = ex.getCharSequence(Notification.EXTRA_TEXT);
            Parcelable[] msgs = ex.getParcelableArray(Notification.EXTRA_MESSAGES);
            if (msgs != null && msgs.length > 0 && msgs[msgs.length - 1] instanceof Bundle) {
                CharSequence t = ((Bundle) msgs[msgs.length - 1]).getCharSequence("text");
                if (t != null) text = t;
            }
            CharSequence sub = ex.getCharSequence(Notification.EXTRA_SUB_TEXT);
            if (title == null && text == null) return;

            String key = sbn.getPackageName() + "|" + title + "|" + text;
            long now = SystemClock.uptimeMillis();
            if (key.equals(lastKey) && now - lastAt < 4000) return;
            lastKey = key;
            lastAt = now;

            PackageManager pm = getPackageManager();
            String appName;
            Drawable appIcon;
            try {
                appName = String.valueOf(pm.getApplicationLabel(pm.getApplicationInfo(sbn.getPackageName(), 0)));
                appIcon = pm.getApplicationIcon(sbn.getPackageName());
            } catch (Exception e) {
                appName = sbn.getPackageName();
                appIcon = null;
            }
            Drawable avatar = null;
            Icon large = n.getLargeIcon();
            if (large != null) avatar = large.loadDrawable(this);

            KeyService ks = KeyService.instance;
            if (ks != null) {
                ks.showMessage(appName, appIcon, avatar,
                        title == null ? "" : title.toString(),
                        text == null ? "" : text.toString(),
                        sub == null ? "" : sub.toString());
            }
        } catch (Exception ignored) {
        }
    }
}
