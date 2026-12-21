package com.fxsound.nativeapp.service;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.media.audiofx.AudioEffect;

import com.fxsound.nativeapp.dsp.FxSoundNativeEngine;

/**
 * Dynamically attaches and detaches FxSound's native DSP rack whenever a media player
 * (Spotify, YouTube Music, ExoPlayer, VLC, etc.) opens or closes its audio session.
 */
public final class AudioSessionReceiver extends BroadcastReceiver {
    @Override
    public void onReceive(Context context, Intent intent) {
        if (intent == null || intent.getAction() == null) return;
        int sessionId = intent.getIntExtra(
                AudioEffect.EXTRA_AUDIO_SESSION,
                AudioEffect.ERROR_BAD_VALUE
        );
        if (sessionId == AudioEffect.ERROR_BAD_VALUE || sessionId < 0) return;

        FxSoundNativeEngine engine = FxSoundNativeEngine.getInstance(context);
        if (AudioEffect.ACTION_OPEN_AUDIO_EFFECT_CONTROL_SESSION.equals(intent.getAction())) {
            engine.attachSession(sessionId);
        } else if (AudioEffect.ACTION_CLOSE_AUDIO_EFFECT_CONTROL_SESSION.equals(intent.getAction())) {
            engine.detachSession(sessionId);
        }
    }
}
