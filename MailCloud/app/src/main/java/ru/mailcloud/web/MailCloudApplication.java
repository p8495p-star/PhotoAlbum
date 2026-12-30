package ru.mailcloud.web;

import android.app.Application;

/** Installs crash reporting before Activity and background component startup. */
public final class MailCloudApplication extends Application {
    @Override
    public void onCreate() {
        super.onCreate();
        AppErrorLog.initialize(getApplicationContext());
    }
}
