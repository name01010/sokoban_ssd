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
 * <p>외부 라이브러리·음원 파일이 없다. 모든 파형은 {@link Sfx}·{@link SpaceBgm}이 메모리에서 만들고,
 * 이 클래스는 1024프레임(약 46ms)씩 섞어 {@link SourceDataLine}에 쓴다. 그래서
 * <ul>
 *   <li>효과음 여러 개가 자연스럽게 겹치고(이동음 연타에도 끊기지 않는다),</li>
 *   <li>BGM은 같은 버퍼를 처음으로 되감아 이음매 없이 반복하며,</li>
 *   <li>음량 변경이 다음 덩어리부터 곧바로 반영된다(0%면 무음).</li>
 * </ul>
 *
 * <p>오디오 장치가 없거나 헤드리스 환경이면 라인 열기에 실패해 스스로 조용히 꺼지고(no-op),
 * 이후 모든 호출은 아무 일도 하지 않는다. 어떤 경우에도 예외로 게임을 멈추지 않는다.
 */
public final class SoundManager implements AutoCloseable {
    /** 샘플링 레이트(Hz). */
    public static final int RATE = Synth.RATE;
    /** 한 번에 섞는 프레임 수(약 46ms). 음량·토글 반영 주기이기도 하다. */
    private static final int CHUNK = 1024;
    /** 같은 효과음을 너무 촘촘히 반복하지 않게 하는 최소 간격(ms). */
    private static final long MIN_GAP_MS = 30;
    /** 동시에 섞는 효과음 상한. 넘치면 가장 오래된 것부터 버린다. */
    private static final int MAX_VOICES = 12;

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

    /** BGM 파형과 재생 위치. 오디오 스레드만 만지고, 음량·토글은 volatile 필드로 읽는다. */
    private short[] bgm;
    private volatile int bgmPos;

    private volatile SourceDataLine line;
    private volatile boolean closed;
    private volatile boolean failed;
    private Thread worker;

    /** {@code -Dsokoban.sound=off} 로 모든 소리를 끈다(자동 테스트·조용한 실행). */
    private static final boolean MUTED = "off".equalsIgnoreCase(System.getProperty("sokoban.sound", "on").trim());

    /**
     * 엔진을 만든다. 오디오 스레드와 장치는 처음 재생할 때(설정을 반영할 때) 연다.
     * 그래서 설정을 읽기 전에 잠깐 소리가 새는 일이 없고, 만들기만 하고 안 쓰면 스레드도 안 생긴다.
     */
    public SoundManager() {
        if (MUTED) failed = true;
    }

    /** 오디오 스레드를 처음 한 번 띄운다. */
    private synchronized void ensureWorker() {
        if (worker != null || closed || failed) return;
        worker = new Thread(this::loop, "sokoban-audio");
        worker.setDaemon(true);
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
            if (voices.size() >= MAX_VOICES) voices.remove(0);
            voices.add(new Voice(sfx.pcm(), sfx.gain()));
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
        try {
            AudioFormat format = new AudioFormat(RATE, 16, 1, true, false);
            DataLine.Info info = new DataLine.Info(SourceDataLine.class, format);
            l = (SourceDataLine) AudioSystem.getLine(info);
            l.open(format, CHUNK * 2 * 4);
            l.start();
            // 첫 재생에서 화면이 멈추지 않도록 효과음 파형을 미리 합성해 둔다(합계 약 25ms).
            for (Sfx s : Sfx.values()) s.pcm();
            line = l;                  // 다 열린 뒤에만 공개한다(실패하면 아래에서 정리)
            return true;
        } catch (Exception | LinkageError e) {
            // open()·start()가 실패하면 라인이 열린 채 남으므로 여기서 닫는다(장치 핸들 누수 방지).
            closeQuietly(l);
            failed = true;
            return false;
        }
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

    /** BGM 파형을 처음 한 번 합성한다(오디오 스레드에서만 부른다). */
    private short[] bgmData() {
        short[] data = bgm;
        if (data == null) {
            data = SpaceBgm.pcm();
            bgm = data;
        }
        return data;
    }

    /** 한 덩어리를 섞어 16-bit 리틀엔디언 바이트로 돌려준다(테스트·디버깅용, 장치 없이). */
    byte[] mixChunkForTest() {
        byte[] out = new byte[CHUNK * 2];
        render(out);
        return out;
    }

    /** 한 덩어리를 섞는다: BGM + 울리는 효과음들, 음량을 곱하고 16-bit로 자른다. */
    private void render(byte[] out) {
        short[] music = bgmEnabled ? bgmData() : null;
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
            if (music != null && musicGain > 0) {
                acc += (int) (music[bgmPos] * musicGain);
                if (++bgmPos >= music.length) bgmPos = 0;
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
