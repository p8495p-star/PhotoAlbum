package ru.photoframe.tv;

import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageInstaller;
import android.os.Build;

import androidx.core.app.NotificationCompat;

public final class UpdateInstallReceiver extends BroadcastReceiver {
    public static final String ACTION_INSTALL_STATUS = "ru.photoframe.tv.ACTION_INSTALL_STATUS";
    private static final String CHANNEL_ID = "photoframe_updates";
    private static final int NOTIFICATION_ID = 5104;

    @Override
    public void onReceive(Context context, Intent intent) {
        if (!ACTION_INSTALL_STATUS.equals(intent.getAction())) return;
        int status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE);
        String message = intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE);
        android.content.SharedPreferences prefs = context.getSharedPreferences("photoframe_updates", Context.MODE_PRIVATE);

        if (status == PackageInstaller.STATUS_PENDING_USER_ACTION) {
            Intent confirmation = getConfirmationIntent(intent);
            if (confirmation != null) {
                confirmation.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                String encoded = confirmation.toUri(Intent.URI_INTENT_SCHEME);
                prefs.edit().putString("pending_install_confirmation", encoded).apply();
                showInstallNotification(context, confirmation);
            }
            return;
        }

        if (status == PackageInstaller.STATUS_SUCCESS) {
            prefs.edit().remove("pending_install_confirmation")
                    .remove("pending_install_permission")
                    .remove("pending_version_code")
                    .putString("last_update_result", "Обновление Фотоальбома ТВ установлено.")
                    .apply();
            return;
        }

        String detail = message == null || message.isEmpty() ? "Код ошибки " + status : message;
        prefs.edit().remove("pending_install_confirmation")
                .remove("pending_version_code")
                .putString("last_update_result", "Не удалось установить обновление: " + detail).apply();
        android.util.Log.e("PhotoFrameUpdater", "Install failed: " + detail);
    }

    @SuppressWarnings("deprecation")
    private Intent getConfirmationIntent(Intent source) {
        if (Build.VERSION.SDK_INT >= 33) {
            return source.getParcelableExtra(PackageInstaller.EXTRA_INTENT, Intent.class);
        }
        return source.getParcelableExtra(PackageInstaller.EXTRA_INTENT);
    }

    public static void showInstallPermissionNotification(Context context) {
        try {
            Intent openApp = new Intent(context, MainActivity.class);
            openApp.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
            PendingIntent contentIntent = PendingIntent.getActivity(context, NOTIFICATION_ID + 1,
                    openApp, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
            showNotification(context,
                    "Фотоальбом ТВ: разреши фоновое обновление",
                    "Открой приложение на ТВ и разреши установку приложений из этого источника.",
                    contentIntent, NOTIFICATION_ID + 1);
        } catch (Exception e) {
            android.util.Log.w("PhotoFrameUpdater", "Cannot show permission notification", e);
        }
    }

    private void showInstallNotification(Context context, Intent confirmation) {
        try {
            PendingIntent openInstaller = PendingIntent.getActivity(context, NOTIFICATION_ID,
                    confirmation, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
            showNotification(context,
                    "Фотоальбом ТВ: нужно подтвердить обновление",
                    "Нажми, чтобы открыть системное окно установки.",
                    openInstaller, NOTIFICATION_ID);
        } catch (Exception e) {
            android.util.Log.w("PhotoFrameUpdater", "Cannot show install notification", e);
        }
    }

    private static void showNotification(Context context, String title, String body,
                                         PendingIntent contentIntent, int notificationId) {
        NotificationManager manager = (NotificationManager) context.getSystemService(Context.NOTIFICATION_SERVICE);
        if (manager == null) return;
        if (Build.VERSION.SDK_INT >= 26) {
            NotificationChannel channel = new NotificationChannel(CHANNEL_ID,
                    "Обновления Фотоальбома", NotificationManager.IMPORTANCE_HIGH);
            channel.setDescription("Сообщения о фоновых обновлениях приложения на ТВ");
            manager.createNotificationChannel(channel);
        }
        NotificationCompat.Builder notification = new NotificationCompat.Builder(context, CHANNEL_ID)
                .setSmallIcon(android.R.drawable.stat_sys_download_done)
                .setContentTitle(title)
                .setContentText(body)
                .setStyle(new NotificationCompat.BigTextStyle().bigText(body))
                .setPriority(NotificationCompat.PRIORITY_HIGH)
                .setAutoCancel(true)
                .setContentIntent(contentIntent);
        manager.notify(notificationId, notification.build());
    }
}
