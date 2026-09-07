package ru.photoalbum.app;

import android.content.Context;
import android.content.Intent;
import android.os.Handler;
import android.os.Looper;

import android.webkit.CookieManager;
import android.webkit.JavascriptInterface;

public class WebAppInterface {

    private final Context context;
    private final Handler ui = new Handler(Looper.getMainLooper());

    public WebAppInterface(Context context) {
        this.context = context;
    }

    @JavascriptInterface
    public void openVideo(final String url) {
        if (url == null || url.isEmpty()) return;
        ui.post(new Runnable() {
            @Override
            public void run() {
                String cookie = "";
                try {
                    String c = CookieManager.getInstance().getCookie(url);
                    if (c != null) cookie = c;
                } catch (Throwable ignored) {
                }
                Intent intent = new Intent(context, VideoPlayerActivity.class);
                intent.putExtra(VideoPlayerActivity.EXTRA_URL, url);
                intent.putExtra(VideoPlayerActivity.EXTRA_COOKIE, cookie);
                intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                context.startActivity(intent);
            }
        });
    }
}