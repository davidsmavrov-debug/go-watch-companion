package org.gowatch.recovery;

import android.content.Context;
import android.media.AudioManager;
import android.view.KeyEvent;

final class WatchMedia {
    static final int MODULE = 75;
    static final int OPEN = 1, PLAY = 2, PAUSE = 3, STOP = 4, NEXT = 5, PREVIOUS = 6, LOUDER = 7, QUIETER = 8;
    static final int PLAY_STATE = 101, VOLUME = 102;

    private WatchMedia() {}

    static boolean accepts(int command, int size) {
        return (command >= OPEN && command <= QUIETER) || (command == VOLUME && size == 1);
    }

    static void handle(Context context, int command, int level) {
        AudioManager audio = context.getSystemService(AudioManager.class);
        int key;
        switch (command) {
            case PLAY: key = KeyEvent.KEYCODE_MEDIA_PLAY; break;
            case PAUSE: key = KeyEvent.KEYCODE_MEDIA_PAUSE; break;
            case STOP: key = KeyEvent.KEYCODE_MEDIA_STOP; break;
            case NEXT: key = KeyEvent.KEYCODE_MEDIA_NEXT; break;
            case PREVIOUS: key = KeyEvent.KEYCODE_MEDIA_PREVIOUS; break;
            case LOUDER:
            case QUIETER:
            case VOLUME:
                if (level >= 0) {
                    int max = audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC);
                    audio.setStreamVolume(AudioManager.STREAM_MUSIC, Math.min(level, max), AudioManager.FLAG_SHOW_UI);
                } else {
                    audio.adjustStreamVolume(AudioManager.STREAM_MUSIC,
                            command == LOUDER ? AudioManager.ADJUST_RAISE : AudioManager.ADJUST_LOWER,
                            AudioManager.FLAG_SHOW_UI);
                }
                return;
            default: return;
        }
        audio.dispatchMediaKeyEvent(new KeyEvent(KeyEvent.ACTION_DOWN, key));
        audio.dispatchMediaKeyEvent(new KeyEvent(KeyEvent.ACTION_UP, key));
    }

    static byte[] volume(Context context) {
        AudioManager audio = context.getSystemService(AudioManager.class);
        return new byte[]{(byte) audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC),
                (byte) audio.getStreamVolume(AudioManager.STREAM_MUSIC)};
    }

    static byte[] state(Context context) {
        AudioManager audio = context.getSystemService(AudioManager.class);
        return new byte[]{(byte) (audio.isMusicActive() ? 1 : 0)};
    }
}
