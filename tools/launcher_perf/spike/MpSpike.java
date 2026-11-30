import android.media.AudioAttributes;
import android.media.MediaPlayer;
import android.os.Looper;

/**
 * Спайк счётчика underrun (AC-101): воспроизводит файл через MediaPlayer (как YandexMusicPlayer) из `app_process`
 * и печатает audio session id. Запуск:
 *   app_process -Djava.class.path=/data/local/tmp/mpspike.jar /data/local/tmp MpSpike <file> <seconds>
 */
public class MpSpike {
    public static void main(String[] args) throws Exception {
        Looper.prepareMainLooper();
        MediaPlayer mp = new MediaPlayer();
        mp.setAudioAttributes(new AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build());
        // путь для mediaserver недоступен (SELinux) — отдаём открытый дескриптор
        java.io.FileInputStream in = new java.io.FileInputStream(args[0]);
        mp.setDataSource(in.getFD());
        mp.prepare();
        mp.start();
        System.out.println("SESSION=" + mp.getAudioSessionId());
        System.out.flush();
        Thread.sleep(Long.parseLong(args[1]) * 1000L);
        mp.stop();
        mp.release();
        System.out.println("DONE");
    }
}
