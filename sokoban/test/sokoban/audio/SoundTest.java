package sokoban.audio;

import sokoban.save.GameSettings;

import javax.sound.sampled.AudioFileFormat;
import javax.sound.sampled.AudioFormat;
import javax.sound.sampled.AudioInputStream;
import javax.sound.sampled.AudioSystem;
import java.io.ByteArrayInputStream;
import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;

/** 순수 합성 사운드: 효과음 파형 9종, 메뉴·인게임 BGM 루프, 곡 전환, 지연 예산, 음량 경계와 무출력 환경 안전. */
public final class SoundTest {
    private SoundTest() {
    }

    private static void check(boolean c, String msg) {
        if (!c) throw new AssertionError(msg);
    }

    /** 효과음마다 파형이 실제로 소리인지(길이·음압·끝 페이드) 검사한다. */
    public static void sfxWaveforms() {
        check(Sfx.values().length == 9, "효과음 9종: " + Sfx.values().length);
        Set<Sfx> distinct = EnumSet.noneOf(Sfx.class);
        for (Sfx s : Sfx.values()) {
            short[] pcm = s.pcm();
            check(pcm.length >= Synth.samples(0.03), s + " 길이 " + pcm.length);
            check(pcm.length <= Synth.samples(1.2), s + " 너무 길지 않다 " + pcm.length);
            check(Synth.peak(pcm) > 0.2, s + " 무음이 아니다 peak=" + Synth.peak(pcm));
            check(Synth.peak(pcm) <= 1.0, s + " 16-bit 범위");
            check(Synth.rms(pcm) > 0.01, s + " 에너지 rms=" + Synth.rms(pcm));
            check(Math.abs(pcm[pcm.length - 1]) < 500, s + " 끝이 0에 가깝다 " + pcm[pcm.length - 1]);
            check(s.gain() > 0 && s.gain() <= 1f, s + " 상대 크기 " + s.gain());
            check(s.pcm() == pcm, s + " 두 번째 호출은 캐시");
            boolean fresh = true;
            for (Sfx other : distinct) if (Arrays.equals(other.pcm(), pcm)) fresh = false;
            check(fresh, s + " 다른 효과음과 파형이 다르다");
            distinct.add(s);
        }
        check(Sfx.WARP.pcm().length > Sfx.MOVE.pcm().length, "워프가 이동음보다 길다");
        check(Sfx.CLEAR.pcm().length > Sfx.WARP.pcm().length, "팡파르가 가장 길다");
        check(Sfx.CLICK.pcm().length < Sfx.MOVE.pcm().length, "클릭이 가장 짧다");
    }

    /** BGM 루프: 길이·은은한 음압·이음매(첫/끝 샘플)가 매끄러운지. */
    public static void bgmLoop() {
        long start = System.nanoTime();
        short[] pcm = SpaceBgm.pcm();
        double seconds = (System.nanoTime() - start) / 1e9;
        check(pcm.length == SpaceBgm.loopSamples(), "루프 길이 " + pcm.length + " / " + SpaceBgm.loopSamples());
        check(pcm.length == Synth.samples(SpaceBgm.LOOP_SECONDS), "24초");
        check(seconds < 8, "합성이 너무 느리지 않다: " + seconds + "s");
        double peak = Synth.peak(pcm);
        check(peak > 0.15 && peak <= SpaceBgm.PEAK + 0.01, "은은한 크기 peak=" + peak);

        double seam = Math.abs(pcm[0] - pcm[pcm.length - 1]) / 32767.0;
        check(seam < 0.05, "루프 이음매가 매끄럽다: " + seam);
        check(Synth.rms(pcm) > 0.02, "소리가 계속 있다 rms=" + Synth.rms(pcm));

        // 구간마다 비어 있지 않다(한 구간만 소리 나고 끝나지 않는다).
        int quarter = pcm.length / 4;
        for (int q = 0; q < 4; q++) {
            double sum = 0;
            for (int i = q * quarter; i < (q + 1) * quarter; i++) {
                double v = pcm[i] / 32767.0;
                sum += v * v;
            }
            double rms = Math.sqrt(sum / quarter);
            check(rms > 0.015, (q + 1) + "번째 구간 rms=" + rms);
        }
        check(SpaceBgm.pcm() == pcm, "BGM도 캐시된다");
    }

    /** 인게임 BGM: 126 BPM 4/4 16마디 루프가 박자 격자에 정확히 떨어지고, 반복해도 밀리지 않는다. */
    public static void inGameBgmGrid() {
        long start = System.nanoTime();
        short[] pcm = InGameBgm.pcm();
        double seconds = (System.nanoTime() - start) / 1e9;
        check(InGameBgm.BPM == 126, "인게임은 126 BPM: " + InGameBgm.BPM);
        check(InGameBgm.BEATS_PER_BAR == 4 && InGameBgm.BARS == 16, "4/4 16마디");
        check(InGameBgm.loopSamples() == pcm.length, "루프 길이 " + pcm.length + " / " + InGameBgm.loopSamples());
        // 박자 격자 산수: 1박 10500샘플, 16분음표 2625샘플, 1마디 42000샘플, 루프 672000샘플로 반올림 오차가 없다.
        check(InGameBgm.beatSamples() == 10500, "1박 10500샘플: " + InGameBgm.beatSamples());
        check(InGameBgm.beatSamples() % 4 == 0, "16분음표가 정수 샘플: " + InGameBgm.beatSamples() / 4.0);
        check(InGameBgm.loopSamples() == InGameBgm.beatSamples() * InGameBgm.BEATS_PER_BAR * InGameBgm.BARS,
                "루프가 정확한 마디 수만큼: " + InGameBgm.loopSamples());
        check(Math.abs(InGameBgm.LOOP_SECONDS - 64 * 60.0 / 126) < 1e-9, "루프 = 64박");
        check(seconds < 8, "합성이 너무 느리지 않다: " + seconds + "s");

        double peak = Synth.peak(pcm);
        check(peak > 0.2 && peak <= InGameBgm.PEAK + 0.01, "BGM 크기 peak=" + peak);
        double seam = Math.abs(pcm[0] - pcm[pcm.length - 1]) / 32767.0;
        check(seam < 0.05, "루프 이음매가 매끄럽다: " + seam);
        check(Synth.rms(pcm) > 0.02, "소리가 계속 있다 rms=" + Synth.rms(pcm));

        // 마디마다 비어 있지 않다(어떤 마디도 조용히 지나가지 않는다).
        int bar = InGameBgm.beatSamples() * InGameBgm.BEATS_PER_BAR;
        for (int b = 0; b < InGameBgm.BARS; b++) {
            double rms = rmsOf(pcm, b * bar, bar);
            check(rms > 0.02, (b + 1) + "번째 마디 rms=" + rms);
        }
        check(BgmTrack.PLAY.pcm() == pcm, "인게임 곡도 캐시된다");
        check(BgmTrack.PLAY.bpm() == InGameBgm.BPM && BgmTrack.PLAY.loopSamples() == pcm.length, "트랙 정보가 같다");
    }

    /**
     * 두 곡이 확실히 다른가: 메뉴(60 BPM 3/4 앰비언트)는 저역 타격이 거의 없고, 인게임(126 BPM 4/4)은
     * 킥·베이스가 8분음표 격자 위에서 규칙적으로 디디며 뛴다. 두 곡 모두 마디 경계가 루프와 정확히 맞물린다.
     */
    public static void tracksDifferAndGroove() {
        short[] menu = SpaceBgm.pcm();
        short[] play = InGameBgm.pcm();
        check(!Arrays.equals(menu, play), "두 곡의 파형이 다르다");
        check(menu.length != play.length, "두 곡의 길이가 다르다");
        check(BgmTrack.MENU.pcm() == menu && BgmTrack.PLAY.pcm() == play, "트랙별로 캐시");

        // 메뉴: 60 BPM 3/4 8마디, 화음은 2마디(6박)마다 — 모 마디 경계에서 바뀐다.
        check(SpaceBgm.BPM == 60 && SpaceBgm.BEATS_PER_BAR == 3 && SpaceBgm.BARS == 8, "메뉴는 60 BPM 3/4 8마디");
        check(SpaceBgm.loopSamples() == SpaceBgm.beatSamples() * SpaceBgm.BEATS_PER_BAR * SpaceBgm.BARS, "메뉴 루프 = 24박");
        check(SpaceBgm.CHORD_BEATS % SpaceBgm.BEATS_PER_BAR == 0, "화음이 마디 경계에서 바뀐다");
        check(SpaceBgm.loopSamples() == Synth.samples(24.0), "메뉴 루프 24초");

        // 리듬: 저역(킥·베이스) 타격 수. 메뉴는 전부 깔린 드론이라 거의 없고, 인게임은 1초에 몇 번씩 디딘다.
        List<Integer> menuHits = lowBandOnsets(menu);
        List<Integer> playHits = lowBandOnsets(play);
        double menuRate = menuHits.size() / 24.0;
        double playRate = playHits.size() / (play.length / (double) Synth.RATE);
        check(playRate > 3.0, "인게임은 박이 살아 있다: " + playRate + "/s");
        check(menuRate < 1.0, "메뉴는 박이 없다: " + menuRate + "/s");
        check(playRate > menuRate * 4, "두 곡의 리듬이 확실히 다르다");

        // 인게임 타격은 모두 8분음표(0.238초) 격자 위에 있다. 하나라도 어긋나면 박이 튄다.
        int eighth = InGameBgm.beatSamples() / 2;
        int tolerance = Synth.samples(0.025);
        int onGrid = 0;
        List<Double> offsets = new ArrayList<>();
        for (int idx : playHits) {
            int mod = Math.floorMod(idx * ONSET_WINDOW, eighth);
            int dist = Math.min(mod, eighth - mod);
            offsets.add(dist * 1000.0 / Synth.RATE);
            if (dist <= tolerance) onGrid++;
        }
        java.util.Collections.sort(offsets);
        double medianMs = offsets.get(offsets.size() / 2);
        check(onGrid >= playHits.size() * 19 / 20, "8분음표 격자 위 타격 " + onGrid + " / " + playHits.size());
        check(medianMs <= 12, "타격이 격자에 붙어 있다(중간값 " + medianMs + "ms)");
        check(offsets.get(offsets.size() - 1) < 130, "격자에서 크게 벗어나는 타격은 없다");
    }

    /** 곡 전환: 곡을 바꾸면 이전 곡 위로 새 곡이 겹쳐 오르고, 0.6초 뒤에는 새 곡만 샘플 단위로 정확히 이어진다. */
    public static void trackSwitchCrossfade() {
        try (SoundManager sm = new SoundManager(true)) {
            sm.apply(true, 100, false, 0);
            check(sm.bgmTrack() == BgmTrack.MENU, "기본은 메뉴 곡");
            byte[] menuChunk = sm.mixChunkForTest();
            check(peakOf(menuChunk) > 0, "메뉴 곡이 섞인다");

            int menuPos = sm.bgmPosition();
            sm.setBgmTrack(BgmTrack.PLAY);
            check(sm.bgmTrack() == BgmTrack.PLAY, "인게임 곡으로 요청");

            // 넘기기 첫 덩어리: 이전 곡이 거의 그대로 이어지고 새 곡은 0부터 아주 작게 오른다(끊김 없음).
            byte[] cross = sm.mixChunkForTest();
            short[] menu = SpaceBgm.pcm();
            for (int i = 0; i < 32; i++) {
                check(Math.abs(sampleAt(cross, i) - menu[menuPos + i]) <= 100, "넘기기 시작이 끊기지 않는다 @" + i);
            }
            check(sm.bgmPosition() <= SoundManager.CHUNK, "새 곡은 처음부터 시작: " + sm.bgmPosition());

            // 겹침이 끝난 뒤에는 인게임 곡이 정확히 이어진다(위치·샘플 단위 일치).
            int fadeChunks = (int) Math.ceil(SoundManager.fadeFrames() / (double) SoundManager.CHUNK) + 1;
            for (int i = 0; i < fadeChunks; i++) sm.mixChunkForTest();
            int pos = sm.bgmPosition();
            byte[] after = sm.mixChunkForTest();
            short[] play = InGameBgm.pcm();
            for (int i = 0; i < SoundManager.CHUNK; i++) {
                check(sampleAt(after, i) == play[pos + i], "넘긴 뒤 인게임 곡 샘플 일치 @" + i);
            }

            // 같은 곡을 다시 요청해도 재생 위치가 처음으로 돌아가지 않는다(화면 전환마다 곡이 튀지 않는다).
            int before = sm.bgmPosition();
            sm.setBgmTrack(BgmTrack.PLAY);
            byte[] again = sm.mixChunkForTest();
            for (int i = 0; i < SoundManager.CHUNK; i++) {
                check(sampleAt(again, i) == play[before + i], "같은 곡 요청은 위치를 유지 @" + i);
            }

            // BGM을 끄면 넘기던 소리도 즉시 사라진다(디지털 무음).
            sm.setBgmEnabled(false);
            check(peakOf(sm.mixChunkForTest()) == 0, "끄면 무음");
        }
    }

    /**
     * 지연 예산: 출력 지연이 이동 애니메이션보다 짧아야 손과 소리가 따로 놀지 않는다. 효과음은 큐에 들어간
     * 다음 덩어리의 첫 샘플부터 울린다(이전 버퍼가 남아 밀리는 일이 없다).
     */
    public static void lowLatencyAndImmediateSfx() {
        double latency = SoundManager.outputLatencyMillis();
        double anim = new GameSettings(null).animMs();     // 보통 속도 이동 애니메이션 110ms
        check(latency <= 70, "출력 지연 예산 70ms 이하: " + latency);
        check(latency < anim, "이동 애니메이션(" + anim + "ms)보다 짧다: " + latency);
        check(SoundManager.CHUNK * 1000.0 / SoundManager.RATE < 15, "한 덩어리가 15ms 이하");
        check(SoundManager.deviceBufferFrames() <= SoundManager.CHUNK * 4, "장치 버퍼를 작게 잡는다");

        try (SoundManager sm = new SoundManager(true)) {
            sm.apply(false, 0, true, 100);       // BGM은 끄고 효과음만
            sm.play(Sfx.PUSH);
            byte[] chunk = sm.mixChunkForTest();
            int first = -1;
            for (int i = 0; i < SoundManager.CHUNK; i++) {
                if (sampleAt(chunk, i) != 0) {
                    first = i;
                    break;
                }
            }
            check(first >= 0 && first < 40, "효과음이 덩어리 맨 앞에서 울린다: " + first);
            short[] push = Sfx.PUSH.pcm();
            for (int i = 0; i < SoundManager.CHUNK; i++) {
                int expected = (int) (push[i] * Sfx.PUSH.gain());
                check(Math.abs(sampleAt(chunk, i) - expected) <= 1, "효과음이 0번 샘플부터: " + i);
            }
        }
    }

    /**
     * 엔진: 자산 폴더에 외부 .wav가 있으면 그것을 먼저 쓰고, 없는 소리만 합성음으로 돌아간다.
     * 8kHz 모노 파일도 엔진 형식(22050Hz)으로 변환되어 길이가 맞아야 한다.
     */
    public static void externalWavTakesPrecedence() throws Exception {
        Path dir = Files.createTempDirectory("astro-audio");
        String previous = System.getProperty(AudioAssets.ROOT_PROPERTY);
        try {
            writeWav(dir.resolve("move.wav"), 220.0, 0.25, 8000);
            writeWav(dir.resolve("bgm_ingame.wav"), 330.0, 0.5, 8000);
            System.setProperty(AudioAssets.ROOT_PROPERTY, dir.toString());
            AudioAssets.clearCache();

            check(AudioAssets.root().equals(dir), "자산 폴더를 속성으로 지정");
            check(AudioAssets.sfxFile(Sfx.MOVE).getFileName().toString().equals("move.wav"), "MOVE → move.wav");
            check(AudioAssets.bgmFile(BgmTrack.PLAY).getFileName().toString().equals("bgm_ingame.wav"),
                    "PLAY → bgm_ingame.wav");
            check(AudioAssets.fileName(Sfx.CLICK).equals("click.wav"), "이름은 enum 소문자");

            // 파일이 있는 효과음은 파일을 쓴다(합성음과 다르고, 8kHz 0.25초 → 22050Hz 0.25초로 변환).
            short[] move = AudioAssets.sfx(Sfx.MOVE);
            check(move != Sfx.MOVE.pcm(), "외부 파일이 합성음보다 우선");
            check(Math.abs(move.length - Synth.samples(0.25)) <= 64, "샘플레이트 변환 뒤 길이: " + move.length);
            check(Synth.peak(move) > 0.2 && Synth.rms(move) > 0.05, "파일 내용이 그대로 소리로");
            check(AudioAssets.sfx(Sfx.MOVE) == move, "같은 파일은 한 번만 읽고 캐시");

            // 파일이 없는 효과음은 합성음이다.
            check(AudioAssets.sfx(Sfx.PUSH) == Sfx.PUSH.pcm(), "파일이 없으면 합성음");
            // 파일이 있는 곡은 파일, 없는 곡은 합성음.
            check(AudioAssets.bgm(BgmTrack.PLAY) != InGameBgm.pcm(), "인게임 곡도 파일 우선");
            check(AudioAssets.bgm(BgmTrack.MENU) == SpaceBgm.pcm(), "메뉴 곡은 파일이 없어 합성음");

            // 엔진이 실제로 파일 파형을 섞는다(장치 없이 믹싱만 하는 엔진).
            try (SoundManager sm = new SoundManager(true)) {
                sm.apply(false, 0, true, 100);
                sm.play(Sfx.MOVE);
                byte[] chunk = sm.mixChunkForTest();
                for (int i = 0; i < SoundManager.CHUNK; i++) {
                    int expected = (int) (move[i] * Sfx.MOVE.gain());
                    check(Math.abs(sampleAt(chunk, i) - expected) <= 1, "엔진이 외부 파일을 재생 @" + i);
                }
            }

            // 폴더가 지정되어 있는데 파일이 없으면 합성음으로 돌아간다(예전과 같은 기본 동작).
            Files.delete(dir.resolve("move.wav"));
            AudioAssets.clearCache();
            check(AudioAssets.sfx(Sfx.MOVE) == Sfx.MOVE.pcm(), "파일을 지우면 합성음");
        } finally {
            if (previous == null) System.clearProperty(AudioAssets.ROOT_PROPERTY);
            else System.setProperty(AudioAssets.ROOT_PROPERTY, previous);
            AudioAssets.clearCache();
            for (File f : dir.toFile().listFiles()) Files.deleteIfExists(f.toPath());
            Files.deleteIfExists(dir);
        }
    }

    /** 테스트용 .wav 쓰기: 22050Hz 16-bit 모노 사인파. */
    private static void writeWav(Path file, double freq, double seconds, int rate) throws Exception {
        int n = (int) Math.round(seconds * rate);
        byte[] bytes = new byte[n * 2];
        for (int i = 0; i < n; i++) {
            double v = Math.sin(2 * Math.PI * freq * i / rate) * 0.6
                    * Math.min(1, i / (0.005 * rate)) * Math.min(1, (n - i) / (0.005 * rate));
            short s = (short) Math.round(v * 32767);
            bytes[2 * i] = (byte) (s & 0xFF);
            bytes[2 * i + 1] = (byte) ((s >> 8) & 0xFF);
        }
        AudioFormat format = new AudioFormat(rate, 16, 1, true, false);
        try (AudioInputStream in = new AudioInputStream(new ByteArrayInputStream(bytes), format, n)) {
            AudioSystem.write(in, AudioFileFormat.Type.WAVE, file.toFile());
        }
    }

    // ---------- 파형 분석 도구 ----------

    /** 저역 타격을 찾을 때 쓰는 창 길이(샘플, 10ms). */
    private static final int ONSET_WINDOW = Synth.samples(0.01);

    /** 120Hz 한 극 저역 통과를 건 신호의 10ms 창 실효값 포락선. */
    private static double[] lowBandEnvelope(short[] pcm) {
        double a = 1 - Math.exp(-2 * Math.PI * 120 / Synth.RATE);
        int n = pcm.length / ONSET_WINDOW;
        double[] env = new double[n];
        double y = 0;
        int i = 0;
        for (int w = 0; w < n; w++) {
            double sum = 0;
            for (int k = 0; k < ONSET_WINDOW; k++, i++) {
                y += (pcm[i] / 32767.0 - y) * a;
                sum += y * y;
            }
            env[w] = Math.sqrt(sum / ONSET_WINDOW);
        }
        return env;
    }

    /** 포락선이 직전 40ms 최고치보다 1.5배 이상 튀는 지점(저역 타격의 시작)을 창 번호로 돌려준다. */
    private static List<Integer> lowBandOnsets(short[] pcm) {
        double[] env = lowBandEnvelope(pcm);
        List<Integer> onsets = new ArrayList<>();
        int look = 4;
        for (int i = look; i < env.length; i++) {
            double prevMax = 0;
            for (int k = 1; k <= look; k++) prevMax = Math.max(prevMax, env[i - k]);
            if (env[i] > prevMax * 1.5) onsets.add(i);
        }
        return onsets;
    }

    private static double rmsOf(short[] pcm, int from, int len) {
        double sum = 0;
        for (int i = from; i < from + len; i++) {
            double v = pcm[i] / 32767.0;
            sum += v * v;
        }
        return Math.sqrt(sum / len);
    }

    /** 음량은 0~100으로 잘리고, 오디오 장치가 없어도 예외 없이 조용히 무시된다. */
    public static void volumeClampAndSafeNoAudio() {
        try (SoundManager sm = new SoundManager()) {
            check(sm.bgmEnabled() && sm.sfxEnabled(), "기본은 켜짐");
            check(sm.bgmVolume() == 70 && sm.sfxVolume() == 80, "기본 음량 70/80");
            sm.apply(true, 150, true, -20);
            check(sm.bgmVolume() == 100 && sm.sfxVolume() == 0, "범위 밖 값은 0~100으로 자른다");
            sm.setBgmVolume(35);
            sm.setSfxVolume(101);
            check(sm.bgmVolume() == 35 && sm.sfxVolume() == 100, "개별 설정도 자른다");
            sm.setBgmEnabled(false);
            check(!sm.bgmEnabled(), "BGM 토글");
            sm.setSfxEnabled(false);
            check(!sm.sfxEnabled(), "효과음 토글");

            // 효과음이 꺼져 있거나 음량이 0이면 큐에 넣지 않는다.
            sm.setSfxEnabled(true);
            sm.setSfxVolume(0);
            long now = System.currentTimeMillis();
            check(!sm.accepts(Sfx.MOVE, now), "음량 0%는 울리지 않는다");
            for (Sfx s : Sfx.values()) sm.play(s);
            check(sm.voiceCount() == 0, "음량 0%는 재생하지 않는다");

            sm.setSfxVolume(80);
            check(sm.accepts(Sfx.MOVE, now), "음량이 있으면 받는다");
            sm.play(Sfx.MOVE);
            check(!sm.accepts(Sfx.MOVE, System.currentTimeMillis() + 1), "같은 효과음은 30ms 안에 반복하지 않는다");
            check(sm.accepts(Sfx.PUSH, now), "다른 효과음은 따로 센다");
            check(sm.accepts(Sfx.MOVE, System.currentTimeMillis() + 40), "시간이 지나면 다시 울린다");
            sm.play(null);   // null은 무시
            if (sm.audioAvailable()) check(sm.voiceCount() <= 1, "장치가 있으면 큐에 들어간다");
            else check(sm.voiceCount() == 0, "장치가 없으면 조용히 무시한다");
        }
        // 닫은 뒤에도 호출이 안전하다(두 번 닫아도 된다).
        SoundManager again = new SoundManager();
        again.close();
        again.close();
        again.play(Sfx.CLICK);
        again.setBgmVolume(-100);
        check(again.bgmVolume() == 0, "닫은 뒤에도 설정 호출은 안전");
    }

    /** 믹서가 설정 음량을 실제로 곱하는지: 0%는 디지털 무음, 100%는 40%의 약 2.5배. */
    public static void mixerAppliesVolume() {
        SoundManager sm = new SoundManager();
        sm.apply(true, 100, false, 0);
        byte[] full = sm.mixChunkForTest();
        check(rmsOf(full) > 100, "BGM이 들린다 rms=" + rmsOf(full));
        check(peakOf(full) <= 0.31 * 32767 + 2, "BGM은 은은한 크기를 넘지 않는다 peak=" + peakOf(full));

        restart(sm, 40);
        byte[] quiet = sm.mixChunkForTest();
        double ratio = rmsOf(full) / Math.max(1, rmsOf(quiet));
        check(ratio > 2.2 && ratio < 2.8, "40%는 100%의 약 2.5배 작다: " + ratio);

        sm.setBgmVolume(0);
        byte[] muted = sm.mixChunkForTest();
        check(peakOf(muted) == 0, "음량 0%는 디지털 무음");

        sm.apply(false, 100, false, 0);
        sm.setBgmVolume(100);
        check(peakOf(sm.mixChunkForTest()) == 0, "BGM을 끄면 섞이지 않는다");
        sm.close();
    }

    /** BGM 위치를 처음으로 되돌린 뒤 음량만 바꿔 켠다(같은 구간끼리 비교하려고). */
    private static void restart(SoundManager sm, int percent) {
        sm.apply(false, percent, false, 0);
        sm.apply(true, percent, false, 0);
    }

    private static double rmsOf(byte[] pcm16) {
        double sum = 0;
        int n = pcm16.length / 2;
        for (int i = 0; i < n; i++) {
            double v = sampleAt(pcm16, i) / 32768.0;
            sum += v * v;
        }
        return Math.sqrt(sum / Math.max(1, n)) * 32768;
    }

    private static double peakOf(byte[] pcm16) {
        int max = 0;
        for (int i = 0; i < pcm16.length / 2; i++) max = Math.max(max, Math.abs(sampleAt(pcm16, i)));
        return max;
    }

    private static int sampleAt(byte[] pcm16, int frame) {
        int low = pcm16[2 * frame] & 0xFF;
        int high = pcm16[2 * frame + 1];
        return (short) ((high << 8) | low);
    }
}
