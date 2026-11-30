package sokoban.audio;

import javax.sound.sampled.AudioFormat;
import javax.sound.sampled.AudioSystem;
import javax.sound.sampled.DataLine;
import javax.sound.sampled.SourceDataLine;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;

/**
 * 순수 JDK 오디오 엔진: 합성한 효과음과 우주 BGM을 한 출력 라인에서 섞어 재생한다.
 *
 * <p>외부 라이브러리·음원 파일 없이도 동작한다. 모든 파형은 {@link Sfx}·{@link BgmTrack}이 메모리에서 합성하고,
 * 자산 폴더에 외부 .wav가 있으면 {@link AudioAssets}가 그 파일을 읽어 우선 쓴다(없으면 합성음으로 돌아간다).
 * 이 클래스는 {@value #CHUNK}프레임(약 11.6ms)씩 섞어 {@link SourceDataLine}에 쓴다. 그래서
 * <ul>
 *   <li>효과음 여러 개가 자연스럽게 겹치고(이동음 연타에도 끊기지 않는다),</li>
 *   <li>BGM은 같은 버퍼를 처음으로 되감아 이음매 없이 반복하며, 곡을 바꾸면 짧게 겹쳐 넘긴다,</li>
 *   <li>음량 변경이 다음 덩어리부터 곧바로 반영된다(0%면 무음).</li>
 * </ul>
 *
 * <p><b>지연(싱크)</b>: 키를 눌러 이동 애니메이션이 시작되는 순간과 그 소리가 나는 순간이 어긋나지 않도록,
 * 출력 지연을 {@link #outputLatencyMillis()} 수준(약 58ms, 이동 애니메이션 110ms보다 짧다)으로 묶어 둔다.
 * 장치 버퍼에 미리 쌓는 양을 {@link #BUFFER_CHUNKS}덩어리로 작게 잡고, 섞는 단위도 {@value #CHUNK}프레임으로
 * 잘게 나눈 덕분이다(예전에는 8192바이트 버퍼 + 1024프레임 덩어리로 최대 230ms까지 밀렸다).
 * 섞는 스레드는 우선순위를 높여 버퍼가 비는 일(끊김)을 줄인다.
 *
 * <p>오디오 장치가 없거나 헤드리스 환경이면 라인 열기에 실패해 스스로 조용히 꺼지고(no-op),
 * 이후 모든 호출은 아무 일도 하지 않는다. 어떤 경우에도 예외로 게임을 멈추지 않는다.
 */
public final class SoundManager implements AutoCloseable {
    /** 샘플링 레이트(Hz). */
    public static final int RATE = Synth.RATE;
    /**
     * 한 번에 섞는 프레임 수(22050Hz에서 약 11.6ms). 음량·토글·곡 전환이 반영되는 주기이자,
     * 효과음이 울리기까지 남는 최대 지연의 한 조각이다.
     */
    static final int CHUNK = 256;
    /**
     * 장치 버퍼에 미리 쌓아 두는 덩어리 수. 작을수록 소리가 즉시 나고, 너무 작으면 스레드가 잠깐 멈출 때
     * 소리가 끊긴다. 4덩어리(46ms)는 두 조건의 타협점이다.
     */
    static final int BUFFER_CHUNKS = 4;
    /** 같은 효과음을 너무 촘촘히 반복하지 않게 하는 최소 간격(ms). */
    private static final long MIN_GAP_MS = 30;
    /** 동시에 섞는 효과음 상한. 넘치면 가장 오래된 것부터 버린다. */
    private static final int MAX_VOICES = 12;
    /** 곡을 바꿀 때 두 곡을 겹쳐 넘기는 길이(초). */
    static final double CROSSFADE_SECONDS = 0.6;

    /** 재생 중인 효과음 하나. pos는 오디오 스레드만 움직인다. */
    private static final class Voice {
        final short[] pcm;
        final float gain;
        int pos;

        Voice(short[] pcm, float gain) {
            this.pcm = pcm;
            this.gain = gain;
        }

        boolean done() {
            return pos >= pcm.length;
        }
    }

    private final Object lock = new Object();
    private final List<Voice> voices = new ArrayList<>();
    private final Map<Sfx, Long> lastPlayed = new EnumMap<>(Sfx.class);

    private volatile boolean bgmEnabled = true;
    private volatile boolean sfxEnabled = true;
    private volatile int bgmVolume = 70;
    private volatile int sfxVolume = 80;

    /** 지금 틀고 싶은 곡(화면이 정한다). 오디오 스레드가 이 값을 보고 실제 재생 곡을 바꾼다. */
    private volatile BgmTrack requestedTrack = BgmTrack.MENU;
    /** 오디오 스레드가 실제로 섞고 있는 곡. */
    private BgmTrack activeTrack;
    /** 재생 중인 곡의 파형과 위치. 오디오 스레드만 만진다. */
    private short[] music;
    private volatile int bgmPos;
    /** 곡을 넘기는 동안 겹쳐 우는 이전 곡과 그 위치·남은 프레임. */
    private short[] fadingMusic;
    private int fadePos;
    private int fadeLeft;

    private volatile SourceDataLine line;
    private volatile boolean closed;
    private volatile boolean failed;
    /** 테스트용: 장치를 열지 않고 믹서만 돌리는 엔진(실제 소리는 나지 않는다). */
    private final boolean offline;
    private boolean warmed;
    private Thread worker;

    /** {@code -Dsokoban.sound=off} 로 모든 소리를 끈다(자동 테스트·조용한 실행). */
    private static final boolean MUTED = "off".equalsIgnoreCase(System.getProperty("sokoban.sound", "on").trim());

    /**
     * 엔진을 만든다. 오디오 스레드와 장치는 처음 재생할 때(설정을 반영할 때) 연다.
     * 그래서 설정을 읽기 전에 잠깐 소리가 새는 일이 없고, 만들기만 하고 안 쓰면 스레드도 안 생긴다.
     */
    public SoundManager() {
        this(false);
    }

    /**
     * 테스트용 생성자. {@code offline}이면 장치를 열지 않고도 설정·효과음 큐·믹싱이 그대로 동작하므로,
     * 장치가 없는 자동 테스트에서도 {@link #mixChunkForTest()}로 출력 샘플을 검사할 수 있다(소리는 나지 않는다).
     */
    SoundManager(boolean offline) {
        this.offline = offline;
        if (!offline && MUTED) failed = true;
    }

    // ---------- 지연 ----------

    /** 한 번에 섞는 프레임 수. */
    public static int chunkFrames() {
        return CHUNK;
    }

    /** 장치 버퍼에 미리 쌓이는 최대 프레임 수. */
    public static int deviceBufferFrames() {
        return CHUNK * BUFFER_CHUNKS;
    }

    /**
     * 입력에서 소리까지 남는 최대 지연(ms). 장치 버퍼가 가득 차 있고 방금 섞은 덩어리 바로 뒤에 붙는
     * 최악의 경우다. 이동 애니메이션(70~170ms)보다 짧아야 손과 소리가 따로 놀지 않는다.
     */
    public static double outputLatencyMillis() {
        return 1000.0 * (deviceBufferFrames() + CHUNK) / RATE;
    }

    /** 곡을 겹쳐 넘기는 길이(프레임). */
    static int fadeFrames() {
        return (int) Math.round(CROSSFADE_SECONDS * RATE);
    }

    /** 오디오 스레드를 처음 한 번 띄운다. */
    private synchronized void ensureWorker() {
        if (offline || worker != null || closed || failed) return;
        worker = new Thread(this::loop, "sokoban-audio");
        worker.setDaemon(true);
        // 버퍼가 작으므로 조금만 늦게 깨어도 소리가 빈다. 가능한 한 높은 우선순위로 돌린다.
        try {
            worker.setPriority(Thread.MAX_PRIORITY);
        } catch (SecurityException | IllegalArgumentException ignored) {
            // 우선순위를 못 올려도 재생은 된다.
        }
        worker.start();
    }

    // ---------- 설정 ----------

    /** 지금 재생 중인 BGM을 켜거나 끈다. 끄면 다음 덩어리부터 무음이 되고 위치는 처음으로 돌아간다. */
    public void setBgmEnabled(boolean on) {
        bgmEnabled = on;
        if (!on) bgmPos = 0;
        wake();
    }

    public boolean bgmEnabled() {
        return bgmEnabled;
    }

    /** 효과음을 켜거나 끈다. 끄면 이미 울리던 소리도 다음 덩어리부터 사라진다. */
    public void setSfxEnabled(boolean on) {
        sfxEnabled = on;
        wake();
    }

    public boolean sfxEnabled() {
        return sfxEnabled;
    }

    /** BGM 음량 0~100%. 범위를 벗어나면 잘라 낸다. 재생 중에도 즉시 반영된다. */
    public void setBgmVolume(int percent) {
        bgmVolume = clamp(percent);
        wake();
    }

    public int bgmVolume() {
        return bgmVolume;
    }

    /** 효과음 음량 0~100%. 다음에 우는 소리부터 반영된다. */
    public void setSfxVolume(int percent) {
        sfxVolume = clamp(percent);
        wake();
    }

    public int sfxVolume() {
        return sfxVolume;
    }

    /**
     * 틀 곡을 바꾼다. 지금 곡과 같으면 아무 일도 하지 않고(재생 위치도 그대로), 다르면 다음 덩어리부터
     * 0.6초 동안 두 곡을 겹쳐 넘긴다. 그래서 화면 전환에서 곡이 뚝 끊기지 않는다.
     */
    public void setBgmTrack(BgmTrack track) {
        if (track == null) return;
        requestedTrack = track;
        wake();
    }

    /** 지금 틀고 있는(요청된) 곡. */
    public BgmTrack bgmTrack() {
        return requestedTrack;
    }

    /** 설정 네 가지를 한 번에 반영한다(설정 창·시작 시). */
    public void apply(boolean bgmOn, int bgmPercent, boolean sfxOn, int sfxPercent) {
        bgmVolume = clamp(bgmPercent);
        sfxVolume = clamp(sfxPercent);
        bgmEnabled = bgmOn;
        sfxEnabled = sfxOn;
        if (!bgmOn) bgmPos = 0;
        ensureWorker();
        wake();
    }

    /** 오디오 장치를 열 수 있었는가. 한 번 실패하면 그 실행 동안은 계속 false다. */
    public boolean audioAvailable() {
        return !failed;
    }

    private static int clamp(int percent) {
        return Math.max(0, Math.min(100, percent));
    }

    // ---------- 재생 ----------

    /**
     * 이 효과음을 지금 울릴 조건인가: 효과음이 켜져 있고 음량이 0보다 크며, 같은 효과음을 30ms 안에 반복하지 않는다.
     */
    boolean accepts(Sfx sfx, long nowMs) {
        synchronized (lock) {
            return acceptsLocked(sfx, nowMs);
        }
    }

    private boolean acceptsLocked(Sfx sfx, long nowMs) {
        if (sfx == null || !sfxEnabled || sfxVolume <= 0) return false;
        Long last = lastPlayed.get(sfx);
        return last == null || nowMs - last >= MIN_GAP_MS;
    }

    /** 효과음 하나를 큐에 넣는다. 꺼져 있거나 장치가 없으면 아무 일도 하지 않는다. */
    public void play(Sfx sfx) {
        if (sfx == null || closed) return;
        long now = System.currentTimeMillis();
        synchronized (lock) {
            if (!acceptsLocked(sfx, now)) return;
            lastPlayed.put(sfx, now);
            if (failed) return;                      // 장치가 없으면 기록만 하고 소리는 내지 않는다
        }
        // 외부 파일을 읽는 일(처음 한 번)이 오디오 스레드를 막지 않도록 잠금 밖에서 꺼낸다.
        short[] pcm = AudioAssets.sfx(sfx);
        synchronized (lock) {
            if (voices.size() >= MAX_VOICES) voices.remove(0);
            voices.add(new Voice(pcm, sfx.gain()));
        }
        ensureWorker();
        wake();
    }

    /** 지금 섞이고 있는 효과음 개수(테스트용). */
    int voiceCount() {
        synchronized (lock) {
            voices.removeIf(Voice::done);
            return voices.size();
        }
    }

    /** BGM이 지금 어느 샘플에서 울리고 있는가(테스트용). */
    int bgmPosition() {
        return bgmPos;
    }

    /** 오디오 스레드를 깨운다. */
    private void wake() {
        synchronized (lock) {
            lock.notifyAll();
        }
    }

    // ---------- 오디오 스레드 ----------

    private void loop() {
        byte[] out = new byte[CHUNK * 2];
        try {
            while (true) {
                synchronized (lock) {
                    while (!closed && !hasWork()) lock.wait();
                    if (closed) return;
                }
                if (failed) return;
                if (!open()) return;                 // 장치 없음: 오디오를 끄고 스레드를 끝낸다
                render(out);
                line.write(out, 0, out.length);
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (Exception | LinkageError e) {
            // 장치가 사라졌거나 쓰기에 실패하면 조용히 끈다.
            failed = true;
        } finally {
            closeLine();
        }
    }

    private boolean hasWork() {
        if (bgmEnabled) return true;
        for (Voice v : voices) if (!v.done()) return true;
        return false;
    }

    private boolean open() {
        if (line != null) return true;
        SourceDataLine l = null;
        AudioFormat format = new AudioFormat(RATE, 16, 1, true, false);
        try {
            DataLine.Info info = new DataLine.Info(SourceDataLine.class, format);
            l = (SourceDataLine) AudioSystem.getLine(info);
            try {
                // 지연을 줄이려고 필요한 만큼만 잡는다. 장치가 거부하면 기본 크기로 연다.
                l.open(format, CHUNK * 2 * BUFFER_CHUNKS);
            } catch (IllegalArgumentException tooSmallOrUnsupported) {
                l.open(format);
            }
            l.start();
            // 첫 재생에서 화면이 멈추지 않도록 효과음 파형을 미리 준비해 둔다(합성합계 약 25ms).
            // 자산 폴더에 외부 .wav가 있으면 그것을 읽어 변환해 두므로, 첫 효과음도 즉시 난다.
            for (Sfx s : Sfx.values()) AudioAssets.sfx(s);
            line = l;                  // 다 열린 뒤에만 공개한다(실패하면 아래에서 정리)
            warmTracks();
            return true;
        } catch (Exception | LinkageError e) {
            // open()·start()가 실패하면 라인이 열린 채 남으므로 여기서 닫는다(장치 핸들 누수 방지).
            closeQuietly(l);
            failed = true;
            return false;
        }
    }

    /**
     * 곡 파형을 백그라운드에서 미리 준비해 둔다. 합성은 곡마다 0.3~1초 걸리는데, 인게임 곡을 레벨에 들어간
     * 뒤에 처음 만들면 그동안 효과음까지 늦게 울린다. 자산 폴더의 외부 .wav도 이때 읽고 변환해 둔다
     * (미리 하지 않으면 곡을 처음 틀 때 디스크 읽기만큼 효과음이 밀린다).
     */
    private synchronized void warmTracks() {
        if (warmed) return;
        warmed = true;
        Thread t = new Thread(() -> {
            for (BgmTrack track : BgmTrack.values()) {
                try {
                    AudioAssets.bgm(track);
                } catch (RuntimeException | LinkageError ignored) {
                    // 준비에 실패한 곡은 재생할 때 다시 시도한다(재생 자체는 계속된다).
                }
            }
        }, "sokoban-audio-warm");
        t.setDaemon(true);
        t.setPriority(Thread.MIN_PRIORITY);
        t.start();
    }

    private void closeLine() {
        SourceDataLine l = line;
        line = null;
        closeQuietly(l);
    }

    /** 라인을 닫는다. 이미 닫혔거나 장치가 사라졌으면 조용히 넘어간다. */
    private static void closeQuietly(SourceDataLine l) {
        if (l == null) return;
        try {
            l.stop();
            l.flush();
            l.close();
        } catch (Exception ignored) {
            // 이미 닫혔거나 장치가 사라진 경우
        }
    }

    /** 요청된 곡과 재생 중인 곡을 맞춘다. 다르면 새 곡을 처음부터 틀고 이전 곡을 겹쳐 줄인다(오디오 스레드 전용). */
    private void syncTrack() {
        BgmTrack want = requestedTrack;
        if (want == activeTrack) return;
        short[] next = AudioAssets.bgm(want);
        if (activeTrack == null || music == null) {
            music = next;
            bgmPos = 0;
            fadingMusic = null;
            fadeLeft = 0;
        } else {
            fadingMusic = music;       // 이전 곡은 지금 위치에서 서서히 줄어든다
            fadePos = bgmPos;
            music = next;
            bgmPos = 0;
            fadeLeft = fadeFrames();
        }
        activeTrack = want;
    }

    /** 한 덩어리를 섞어 16-bit 리틀엔디언 바이트로 돌려준다(테스트·디버깅용, 장치 없이). */
    byte[] mixChunkForTest() {
        byte[] out = new byte[CHUNK * 2];
        render(out);
        return out;
    }

    /** 한 덩어리를 섞는다: BGM + 울리는 효과음들, 음량을 곱하고 16-bit로 자른다. */
    private void render(byte[] out) {
        syncTrack();
        boolean musicOn = bgmEnabled && music != null;
        int fadeTotal = fadeFrames();
        if (!musicOn) {
            fadingMusic = null;        // BGM을 끄면 겹쳐 넘기던 이전 곡도 즉시 사라진다
            fadeLeft = 0;
        }
        float musicGain = Synth.gainOf(bgmVolume);
        float fxGain = sfxEnabled ? Synth.gainOf(sfxVolume) : 0f;
        Voice[] active;
        synchronized (lock) {
            voices.removeIf(Voice::done);
            active = voices.toArray(new Voice[0]);
        }
        int frames = out.length / 2;
        for (int f = 0; f < frames; f++) {
            int acc = 0;
            if (musicOn && musicGain > 0) {
                // 곡을 넘기는 동안에는 새 곡을 0→1, 이전 곡을 1→0으로 겹친다(같은 크기로 더해지므로 딸깍임이 없다).
                float in = 1f;
                float outGain = 0f;
                if (fadeLeft > 0) {
                    in = 1f - fadeLeft / (float) fadeTotal;
                    outGain = fadeLeft / (float) fadeTotal;
                }
                acc += (int) (music[bgmPos] * musicGain * in);
                if (++bgmPos >= music.length) bgmPos = 0;
                if (fadeLeft > 0) {
                    acc += (int) (fadingMusic[fadePos] * musicGain * outGain);
                    if (++fadePos >= fadingMusic.length) fadePos = 0;
                    if (--fadeLeft == 0) fadingMusic = null;
                }
            }
            for (Voice v : active) {
                if (!v.done()) {
                    acc += (int) (v.pcm[v.pos] * v.gain * fxGain);
                    v.pos++;
                }
            }
            if (acc > 32767) acc = 32767;
            else if (acc < -32768) acc = -32768;
            out[2 * f] = (byte) (acc & 0xFF);
            out[2 * f + 1] = (byte) ((acc >> 8) & 0xFF);
        }
    }

    /** 오디오를 정리한다. 여러 번 불러도 안전하다. */
    @Override
    public void close() {
        synchronized (lock) {
            if (closed) return;
            closed = true;
            voices.clear();
            lock.notifyAll();
        }
        SourceDataLine l = line;
        if (l != null) {
            try {
                l.stop();
                l.flush();
            } catch (Exception ignored) {
                // 장치가 이미 사라진 경우
            }
        }
        Thread t = worker;
        try {
            if (t != null) t.join(400);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        closeLine();
    }
}
