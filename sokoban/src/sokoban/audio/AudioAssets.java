package sokoban.audio;

import javax.sound.sampled.AudioFormat;
import javax.sound.sampled.AudioInputStream;
import javax.sound.sampled.AudioSystem;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

/**
 * 외부 음원 파일(.wav) 지원. 자산 폴더에 파일이 있으면 그것을 쓰고, 없으면 코드가 합성한 소리로 돌아간다.
 *
 * <p>찾는 폴더: 시스템 속성 {@code -Dsokoban.assets=...}가 있으면 그 폴더, 없으면 현재 작업 폴더 기준
 * {@code assets/audio}, {@code sokoban/assets/audio} 순서다. 파일 이름은 다음과 같다.
 * <ul>
 *   <li>배경음악: {@code bgm_menu.wav}(메뉴·로비), {@code bgm_ingame.wav}(인게임)</li>
 *   <li>효과음: {@link Sfx} 이름의 소문자 — {@code move.wav}, {@code push.wav}, {@code goal.wav},
 *       {@code warp.wav}, {@code magnet.wav}, {@code blocked.wav}, {@code undo.wav}, {@code clear.wav},
 *       {@code click.wav}</li>
 * </ul>
 *
 * <p>파일은 엔진이 쓰는 형식(22050Hz·16-bit·모노·부호 있음)으로 변환해 읽는다. 그래서 샘플레이트·채널이 달라도
 * (예: 44.1kHz 스테레오) 그대로 쓸 수 있고, 변환한 파형은 합성음과 똑같이 믹서를 지나므로 음량·곡 전환·지연이
 * 모두 같게 동작한다(별도의 {@code Clip}을 열지 않는다). 읽기에 실패하거나 지원하지 않는 형식이면 조용히
 * 합성음으로 돌아가고, 어떤 경우에도 예외로 게임을 멈추지 않는다.
 *
 * <p>디코딩 결과는 파일 경로별로 캐시한다. 같은 파일을 다시 읽지 않으므로 곡을 오갈 때 지연이 없다.
 */
public final class AudioAssets {
    /** 자산 폴더를 직접 지정하는 시스템 속성(테스트·배포용). */
    public static final String ROOT_PROPERTY = "sokoban.assets";
    /** 기본으로 찾는 폴더들(현재 작업 폴더 기준). */
    private static final String[] DEFAULT_ROOTS = {"assets/audio", "sokoban/assets/audio"};
    /** 배경음악 파일 이름. */
    public static final String MENU_FILE = "bgm_menu.wav";
    public static final String INGAME_FILE = "bgm_ingame.wav";

    private static final Map<Path, short[]> cache = new HashMap<>();

    private AudioAssets() {
    }

    /** 지금 쓰는 자산 폴더. 어느 후보도 없으면 null. */
    public static synchronized Path root() {
        String override = System.getProperty(ROOT_PROPERTY);
        if (override != null && !override.isBlank()) {
            Path p = Path.of(override.trim());
            if (Files.isDirectory(p)) return p;
            return null;                       // 지정한 폴더가 없으면 기본 폴더로 새지 않는다(테스트·배포 재현성)
        }
        for (String candidate : DEFAULT_ROOTS) {
            Path p = Path.of(candidate);
            if (Files.isDirectory(p)) return p;
        }
        return null;
    }

    /** 이 효과음에 대응하는 외부 파일 경로(폴더가 없으면 null). 파일이 없어도 경로는 돌려준다. */
    public static Path sfxFile(Sfx sfx) {
        return file(fileName(sfx));
    }

    /** 이 곡에 대응하는 외부 파일 경로(폴더가 없으면 null). */
    public static Path bgmFile(BgmTrack track) {
        return file(fileName(track));
    }

    /** 효과음 파일 이름: enum 이름의 소문자 + .wav (예: MOVE → move.wav). */
    public static String fileName(Sfx sfx) {
        return sfx.name().toLowerCase(Locale.ROOT) + ".wav";
    }

    /** 곡 파일 이름: bgm_menu.wav / bgm_ingame.wav. */
    public static String fileName(BgmTrack track) {
        return track == BgmTrack.MENU ? MENU_FILE : INGAME_FILE;
    }

    private static Path file(String name) {
        Path root = root();
        return root == null ? null : root.resolve(name);
    }

    /**
     * 이 효과음의 파형: 외부 파일이 있으면 그것, 없으면 합성음.
     * 파일이 깨졌거나 형식을 읽을 수 없으면 합성음으로 돌아간다.
     */
    public static short[] sfx(Sfx sfx) {
        short[] external = pcm(fileName(sfx));
        return external != null ? external : sfx.pcm();
    }

    /** 이 곡의 파형: 외부 파일이 있으면 그것, 없으면 합성음. */
    public static short[] bgm(BgmTrack track) {
        short[] external = pcm(fileName(track));
        return external != null ? external : track.pcm();
    }

    /** 이름으로 파일을 읽어 엔진 형식의 PCM으로 돌려준다. 없거나 읽을 수 없으면 null. */
    static short[] pcm(String name) {
        Path f = file(name);
        if (f == null || !Files.isRegularFile(f)) return null;
        Path key = f.toAbsolutePath().normalize();
        synchronized (cache) {
            short[] cached = cache.get(key);
            if (cached != null) return cached;
        }
        short[] pcm = decode(f);
        if (pcm == null) return null;
        synchronized (cache) {
            cache.put(key, pcm);
        }
        return pcm;
    }

    /** 캐시를 비운다(테스트·자산 교체). */
    static void clearCache() {
        synchronized (cache) {
            cache.clear();
        }
    }

    /** 파일을 엔진 형식(22050Hz·16-bit·모노)으로 변환해 읽는다. 실패하면 null. */
    static short[] decode(Path file) {
        AudioFormat target = new AudioFormat(Synth.RATE, 16, 1, true, false);
        try (AudioInputStream source = AudioSystem.getAudioInputStream(file.toFile())) {
            AudioFormat from = source.getFormat();
            // 대부분의 wav·aiff는 JDK가 직접 변환해 준다(샘플레이트·채널·비트수).
            if (AudioSystem.isConversionSupported(target, from)) {
                try (AudioInputStream converted = AudioSystem.getAudioInputStream(target, source)) {
                    return toMonoSamples(converted.readAllBytes());
                }
            }
            // 변환을 지원하지 않아도 16-bit PCM이면 직접 채널을 섞고 샘플레이트를 바꾼다.
            if (from.getEncoding() == AudioFormat.Encoding.PCM_SIGNED && from.getSampleSizeInBits() == 16) {
                return resample(toMonoSamples(source.readAllBytes()), from.getChannels(),
                        from.getSampleRate());
            }
            return null;
        } catch (Exception | LinkageError e) {
            return null;                       // 깨진 파일·지원하지 않는 형식·장치 없음
        }
    }

    /** 16-bit 리틀엔디언 바이트를 short[]로 바꾼다(바이트 수가 홀수면 마지막 한 바이트는 버린다). */
    private static short[] toMonoSamples(byte[] bytes) {
        short[] out = new short[bytes.length / 2];
        for (int i = 0; i < out.length; i++) {
            out[i] = (short) ((bytes[2 * i] & 0xFF) | (bytes[2 * i + 1] << 8));
        }
        return out;
    }

    /** 채널을 섞어 모노로, 샘플레이트를 엔진 레이트로 바꾼다(선형 보간). 필요한 값만 남긴다. */
    static short[] resample(short[] interleaved, int channels, float sourceRate) {
        if (channels < 1) channels = 1;
        int frames = interleaved.length / channels;
        if (frames == 0) return new short[0];
        double ratio = sourceRate / (double) Synth.RATE;
        int outLen = Math.max(1, (int) Math.round(frames / ratio));
        short[] out = new short[outLen];
        for (int i = 0; i < outLen; i++) {
            double pos = i * ratio;
            int i0 = (int) Math.floor(pos);
            int i1 = Math.min(frames - 1, i0 + 1);
            double frac = pos - i0;
            double a = monoAt(interleaved, Math.min(frames - 1, i0), channels);
            double b = monoAt(interleaved, i1, channels);
            out[i] = (short) Math.round(a + (b - a) * frac);
        }
        return out;
    }

    /** 한 프레임의 채널 평균(모노 다운믹스). */
    private static double monoAt(short[] pcm, int frame, int channels) {
        int sum = 0;
        for (int c = 0; c < channels; c++) sum += pcm[frame * channels + c];
        return sum / (double) channels;
    }

}
