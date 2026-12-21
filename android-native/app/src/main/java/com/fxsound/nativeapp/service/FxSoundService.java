package com.fxsound.nativeapp.service;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.os.Build;
import android.os.IBinder;

import com.fxsound.nativeapp.R;
import com.fxsound.nativeapp.data.FxPreset;
import com.fxsound.nativeapp.data.PresetRepository;
import com.fxsound.nativeapp.dsp.FxSoundNativeEngine;
import com.fxsound.nativeapp.ui.MainActivity;

/**
 * Foreground mediaPlayback service keeping OpenFx's native system-wide DSP engine
 * running continuously on Android 5.0–15 and Android Go (API 21+) devices.
 */
public final class FxSoundService extends Service {
    public static final String ACTION_TOGGLE_POWER = "com.fxsound.nativeapp.TOGGLE_POWER";
    public static final String ACTION_STOP = "com.fxsound.nativeapp.STOP";
    private static final String CHANNEL_ID = "openfx_dsp_channel";
    private static final int NOTIFICATION_ID = 1001;

    private FxSoundNativeEngine engine;
    private PresetRepository repo;

    @Override
    public void onCreate() {
        super.onCreate();
        repo = new PresetRepository(this);
        engine = FxSoundNativeEngine.getInstance(this);

        // Restore persisted user state immediately on boot/start
        FxPreset saved = repo.loadCurrentState();
        engine.applyPreset(saved);
        engine.setAutoHeadroom(repo.loadAutoHeadroom());
        if (repo.hasSavedPerfMultiplier()) {
            engine.setPerformanceMultiplier(
                    repo.loadPerfMultiplier(engine.isLowRamDevice() ? 0.5f : 1.0f)
            );
        }
        engine.setPowered(repo.loadPowered());

        ensureChannel();
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent != null && intent.getAction() != null) {
            switch (intent.getAction()) {
                case ACTION_TOGGLE_POWER:
                    boolean next = !engine.isPowered();
                    engine.setPowered(next);
                    repo.saveState(
                            next,
                            repo.loadAutoHeadroom(),
                            repo.loadActivePresetId(),
                            engine.getEffectsSnapshot(),
                            engine.getEqGainsSnapshot()
                    );
                    break;
                case ACTION_STOP:
                    engine.setPowered(false);
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                        stopForeground(STOP_FOREGROUND_REMOVE);
                    } else {
                        stopForeground(true);
                    }
                    stopSelf();
                    return START_NOT_STICKY;
            }
        }
        startForegroundSafe(buildNotification());
        return START_STICKY;
    }

    private void startForegroundSafe(Notification notification) {
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                startForeground(
                        NOTIFICATION_ID,
                        notification,
                        ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK
                );
            } else {
                startForeground(NOTIFICATION_ID, notification);
            }
        } catch (Throwable ignored) {
            try {
                startForeground(NOTIFICATION_ID, notification);
            } catch (Throwable ignored2) {
            }
        }
    }

    private void ensureChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            NotificationChannel channel = new NotificationChannel(
                    CHANNEL_ID,
                    "OpenFx Audio Engine",
                    NotificationManager.IMPORTANCE_LOW
            );
            channel.setDescription("Keeps system-wide audio enhancement active in the background.");
            channel.setShowBadge(false);
            NotificationManager nm = getSystemService(NotificationManager.class);
            if (nm != null) {
                nm.createNotificationChannel(channel);
            }
        }
    }

    @SuppressWarnings("deprecation")
    private Notification buildNotification() {
        int pendingFlags = PendingIntent.FLAG_UPDATE_CURRENT;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            pendingFlags |= PendingIntent.FLAG_IMMUTABLE;
        }

        Intent openIntent = new Intent(this, MainActivity.class);
        PendingIntent contentPending = PendingIntent.getActivity(this, 0, openIntent, pendingFlags);

        Intent toggleIntent = new Intent(this, FxSoundService.class).setAction(ACTION_TOGGLE_POWER);
        PendingIntent togglePending = PendingIntent.getService(this, 1, toggleIntent, pendingFlags);

        boolean active = engine.isPowered();
        String presetName = repo.findById(repo.loadActivePresetId()).name;
        String text = (active ? "Active" : "Bypassed")
                + " · " + presetName
                + (engine.isLowRamDevice() ? " · Eco" : "");

        Notification.Builder builder = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
                ? new Notification.Builder(this, CHANNEL_ID)
                : new Notification.Builder(this);

        builder.setSmallIcon(R.drawable.ic_openfx_logo)
                .setContentTitle("OpenFx v1.0")
                .setContentText(text)
                .setContentIntent(contentPending)
                .setOngoing(true);

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            builder.addAction(new Notification.Action.Builder(
                    null,
                    active ? "Bypass" : "Enable",
                    togglePending
            ).build());
        } else {
            builder.addAction(0, active ? "Bypass" : "Enable", togglePending);
        }

        return builder.build();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }
}
