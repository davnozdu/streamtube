package com.liskovsoft.smartyoutubetv2.tv.phone;

import android.app.PendingIntent;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.Parcel;
import android.os.ResultReceiver;
import android.widget.Toast;

import com.liskovsoft.smartyoutubetv2.tv.R;
import com.liskovsoft.smartyoutubetv2.tv.phone.cast.CastProxyServer;

import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

final class PhoneXrealCast {
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static final ExecutorService RESOLVER = Executors.newSingleThreadExecutor();
    private static final int PLAYING = 1, PAUSED = 2, ENDED = 3, ERROR = 5;

    private final Context app;
    private final PendingIntent play, control;
    private final Runnable onFailure;
    private String videoId, sessionId;
    private long position;
    private int phase, generation;
    private CastProxyServer proxy;

    static Intent connectIntent() {
        return new Intent().setComponent(new ComponentName(
                "org.xrealstream", "org.xrealstream.BackgroundPlaybackActivity"));
    }

    /** versionCode 6 (0.2.4) added the "audio" extra */
    private static boolean companionPlaysSeparateAudio(Context context) {
        try {
            android.content.pm.PackageInfo info = context.getPackageManager().getPackageInfo("org.xrealstream", 0);
            long code = android.os.Build.VERSION.SDK_INT >= 28 ? info.getLongVersionCode() : info.versionCode;
            return code >= 6;
        } catch (Exception e) {
            return false;
        }
    }

    PhoneXrealCast(Context app, PendingIntent play, PendingIntent control, Runnable onFailure) {
        this.app = app;
        this.play = play;
        this.control = control;
        this.onFailure = onFailure;
    }

    String videoId() { return videoId; }
    long positionMs() { return position; }
    boolean isPlaying() { return phase == PLAYING; }

    void load(String requestedVideo, long start) {
        int request = ++generation;
        videoId = requestedVideo;
        RESOLVER.execute(() -> {
            CastProxyServer next = CastProxyServer.loopbackOnly();
            try {
                next.start();
                // XREAL Stream 0.2.4+ plays separate sound, so the video can be 1080p H.264
                // instead of the 360p single file.
                PhoneCastDirect.Media media = companionPlaysSeparateAudio(app)
                        ? PhoneCastDirect.prepareSplit(next, requestedVideo)
                        : PhoneCastDirect.prepare(next, requestedVideo, true);
                next.setUserAgent(media.userAgent);
                MAIN.post(() -> start(request, next, media, requestedVideo, start));
            } catch (Exception e) {
                next.stop();
                MAIN.post(() -> {
                    if (request == generation) fail(R.string.phone_xreal_no_video);
                });
            }
        });
    }

    private void start(int request, CastProxyServer next, PhoneCastDirect.Media media, String requestedVideo, long start) {
        if (request != generation) {
            next.stop();
            return;
        }
        String nextSession = UUID.randomUUID().toString();
        boolean[] acknowledged = {false};
        ResultReceiver status = new ResultReceiver(MAIN) {
            @Override protected void onReceiveResult(int state, Bundle data) {
                if (!nextSession.equals(sessionId)) return;
                acknowledged[0] = true;
                phase = state;
                position = data.getLong("position");
                if (state == ERROR) fail(R.string.phone_xreal_playback_failed);
                else if (state >= ENDED) closeProxy();
            }
        };
        Intent source = new Intent().setDataAndType(Uri.parse(media.url(next, requestedVideo)), "video/mp4")
                .putExtra("id", nextSession)
                .putExtra("title", media.title != null ? media.title : requestedVideo)
                .putExtra("mime", "video/mp4")
                .putExtra("position", start)
                .putExtra("audio", media.audioUrl(next) != null ? Uri.parse(media.audioUrl(next)) : null)
                .putExtra("status", remoteReceiver(status));
        try {
            play.send(app, 0, source);
        } catch (PendingIntent.CanceledException | RuntimeException e) {
            next.stop();
            fail(R.string.phone_xreal_playback_failed);
            return;
        }
        closeProxy();
        proxy = next;
        sessionId = nextSession;
        phase = 0;
        position = start;
        MAIN.postDelayed(() -> {
            if (nextSession.equals(sessionId) && !acknowledged[0]) fail(R.string.phone_xreal_playback_failed);
        }, 5000);
    }

    private static ResultReceiver remoteReceiver(ResultReceiver listener) {
        // Only the platform class is available when Android unparcels this in the companion process.
        Parcel parcel = Parcel.obtain();
        try {
            listener.writeToParcel(parcel, 0);
            parcel.setDataPosition(0);
            return ResultReceiver.CREATOR.createFromParcel(parcel);
        } finally {
            parcel.recycle();
        }
    }

    void togglePlay() {
        if (phase == PLAYING) command("PAUSE");
        else if (phase == PAUSED) command("RESUME");
        else if (phase == ENDED && videoId != null) load(videoId, 0);
    }

    void stop() {
        generation++;
        if (sessionId != null && phase < ENDED) command("STOP");
        sessionId = null;
        closeProxy();
    }

    private void command(String value) {
        try {
            control.send(app, 0, new Intent().putExtra("id", sessionId).putExtra("command", value));
        } catch (PendingIntent.CanceledException | RuntimeException ignored) {}
    }

    private void closeProxy() {
        if (proxy != null) {
            proxy.stop();
            proxy = null;
        }
    }

    private void fail(int message) {
        Toast.makeText(app, message, Toast.LENGTH_LONG).show();
        onFailure.run();
    }
}
