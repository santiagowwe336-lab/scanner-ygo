package app.ygoscanner;

import android.content.Context;
import android.content.SharedPreferences;
import android.media.AudioManager;
import android.media.ToneGenerator;
import android.os.Build;
import android.os.VibrationEffect;
import android.os.Vibrator;
import android.os.VibratorManager;
import android.util.Log;

/** Som e vibração ao salvar, para não precisar olhar a tela: um toque = completa; dois = falta conferir algo. */
final class Feedback {
    private final Vibrator vibrator;
    private ToneGenerator tone;

    Feedback(Context c) {
        vibrator = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
                ? c.getSystemService(VibratorManager.class).getDefaultVibrator() : c.getSystemService(Vibrator.class);
    }

    /** Na versão 1.3 uma opção só valia para os dois. */
    static boolean vibrates(SharedPreferences prefs) {
        return prefs.getBoolean(App.VIBRATE, prefs.getBoolean(App.SOUND, true));
    }

    void saved(boolean pending) {
        SharedPreferences prefs = App.get().prefs();
        if (prefs.getBoolean(App.SOUND, true)) beep(pending ? ToneGenerator.TONE_PROP_BEEP2 : ToneGenerator.TONE_PROP_BEEP);
        if (vibrates(prefs) && vibrator != null && vibrator.hasVibrator())
            vibrator.vibrate(pending ? VibrationEffect.createWaveform(new long[]{0, 50, 120, 50}, -1)
                    : VibrationEffect.createOneShot(50, VibrationEffect.DEFAULT_AMPLITUDE));
    }

    private void beep(int type) {
        try {
            // Volume de notificações: em silêncio, o celular continua em silêncio.
            if (tone == null) tone = new ToneGenerator(AudioManager.STREAM_NOTIFICATION, 80);
            tone.startTone(type, 400);
        } catch (RuntimeException e) {
            Log.w(App.TAG, "som", e); // sem saída de áudio livre: salvar é o que importa
        }
    }

    void release() {
        if (tone != null) tone.release();
        tone = null;
    }
}
