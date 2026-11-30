package sokoban.audio;

/**
 * 메뉴·로비 BGM: 은은한 신스 패드 위로 벨 아르페지오가 흐르는 24초짜리 우주 앰비언트 루프.
 *
 * <p>박자는 60 BPM 3/4 8마디(24초)다. 화음은 2마디(6초)마다 한 번씩 바뀌고, 벨 아르페지오는 8분음표(0.5초)
 * 격자에 놓이므로 마디 경계와 어긋나지 않는다. 22050Hz에서 24초는 529200샘플로 정확히 떨어져 반복해도
 * 박이 밀리지 않는다.
 *
 * <p>끊김 없이 반복되도록 모든 주파수·LFO를 루프 길이의 정수 배(1/24 Hz 격자)로 맞추고, 루프 끝을 넘어가는
 * 소리는 처음으로 되감아 더한다. 잡음 성분만 루프 이음매에서 0.5초 크로스페이드한다. 파형은 처음 필요할 때
 * 한 번 합성해 캐시하며(약 1초), 합성은 오디오 스레드에서 하므로 화면이 멈추지 않는다.
 */
public final class SpaceBgm {
    /** 빠르기(BPM). 인게임 음악(126 BPM)보다 느리고 박이 없는 듯한 앰비언트 흐름을 만든다. */
    public static final int BPM = 60;
    /** 한 마디의 박 수(3/4). */
    public static final int BEATS_PER_BAR = 3;
    /** 루프 마디 수. */
    public static final int BARS = 8;
    /** 화음 하나가 도는 박 수(2마디 = 6박 = 6초). */
    static final int CHORD_BEATS = 6;
    /** 루프 길이(초). 8마디 × 3박 × 60/60 = 24초. */
    public static final double LOOP_SECONDS = BARS * BEATS_PER_BAR * 60.0 / BPM;
    /** 정규화 목표 최대 진폭. 배경음이라 낮게 잡는다. */
    static final double PEAK = 0.30;

    private static volatile short[] cached;

    private SpaceBgm() {
    }

    /** 한 박의 샘플 수(22050). */
    public static int beatSamples() {
        return Synth.samples(60.0 / BPM);
    }

    /** 루프 길이(샘플 수). */
    public static int loopSamples() {
        return Synth.samples(LOOP_SECONDS);
    }

    /** 반복 재생할 16-bit 모노 PCM. 처음 부를 때 합성한다. */
    public static short[] pcm() {
        short[] p = cached;
        if (p == null) {
            synchronized (SpaceBgm.class) {
                p = cached;
                if (p == null) {
                    p = compose();
                    cached = p;
                }
            }
        }
        return p;
    }

    /** 루프 파형을 합성한다(테스트에서 직접 부를 수 있다). */
    static short[] compose() {
        int n = loopSamples();
        double rate = Synth.RATE;
        double[] buf = new double[n];

        // 1) 패드: 6초(6박 = 2마디)마다 다음 화음으로 넘어가며 1.2초 동안 겹쳐 바뀐다. 주파수는 1/24 Hz 격자에 맞춘다.
        double[][] chords = {
                {110.00, 164.81, 246.94, 329.63},   // A sus2
                {87.31, 130.81, 164.81, 220.00},   // Fmaj7
                {130.81, 196.00, 246.94, 329.63},   // Cmaj7
                {98.00, 146.83, 246.94, 329.63},   // G6
        };
        double slot = LOOP_SECONDS / chords.length;
        // 화음 하나 = 6박 = 2마디(3/4). 루프 길이와 마디 수가 정확히 나누어떨어진다.
        double window = slot * 1.35;
        for (int c = 0; c < chords.length; c++) {
            for (int v = 0; v < chords[c].length; v++) {
                pad(buf, c * slot, window, 1.2, snap(chords[c][v]), 0.085 / (1 + v * 0.12), 6 + v);
            }
        }

        // 2) 낮은 드론: 루프 전체에 깔리는 55Hz(A1). 24초에 한 바퀴 크게 숨쉰다.
        double drone = snap(55.0);
        for (int i = 0; i < n; i++) {
            double t = i / rate;
            double swell = 0.55 + 0.45 * Math.sin(2 * Math.PI * t / LOOP_SECONDS - Math.PI / 2);
            buf[i] += Math.sin(2 * Math.PI * drone * t) * 0.07 * swell;
        }

        // 3) 벨 아르페지오: A 단조 펜타토닉. 루프 끝을 넘는 여운은 처음으로 되감아 더한다.
        double[][] notes = {
                {0.0, 880.00}, {2.0, 659.25}, {3.5, 523.25}, {5.0, 587.33},
                {6.5, 783.99}, {8.0, 659.25}, {9.5, 440.00}, {11.0, 523.25},
                {12.5, 587.33}, {14.0, 783.99}, {15.5, 659.25}, {17.0, 523.25},
                {18.5, 880.00}, {20.0, 587.33}, {21.5, 783.99}, {23.0, 659.25},
        };
        for (double[] note : notes) {
            bell(buf, note[0], note[1], 1.8, 0.085, 0.55);
        }

        // 4) 잡음 쉬머: 아주 옅은 성간 바람. 이음매에서만 0.5초 크로스페이드한다.
        shimmer(buf);

        return Synth.toPcm(buf, PEAK);
    }

    /** 루프 길이의 정수 배 주파수로 맞춘다(0.042Hz 이내로 붙는다). */
    private static double snap(double freq) {
        double bin = 1.0 / LOOP_SECONDS;
        return Math.max(1, Math.round(freq / bin)) * bin;
    }

    /** 사인 배음 3개를 겹친 패드 음. 창(window) 양 끝은 코사인 페이드로 0에서 시작·종료한다. */
    private static void pad(double[] buf, double startSec, double windowSec, double fadeSec,
                            double freq, double amp, int lfoCycles) {
        int n = buf.length;
        double rate = Synth.RATE;
        int start = (int) Math.round(startSec * rate);
        int len = (int) Math.round(windowSec * rate);
        double[] ratios = {1, 2, 3};
        double[] gains = {1, 0.22, 0.07};
        for (int k = 0; k < len; k++) {
            double t = k / rate;
            double fadeIn = Math.min(1, t / fadeSec);
            double fadeOut = Math.min(1, (windowSec - t) / fadeSec);
            double env = (0.5 - 0.5 * Math.cos(Math.PI * fadeIn)) * (0.5 - 0.5 * Math.cos(Math.PI * fadeOut));
            double global = startSec + t;
            double lfo = 0.72 + 0.28 * Math.sin(2 * Math.PI * lfoCycles * global / LOOP_SECONDS + freq * 0.01);
            double v = 0;
            for (int p = 0; p < ratios.length; p++) {
                v += Math.sin(2 * Math.PI * freq * ratios[p] * global) * gains[p];
            }
            buf[(start + k) % n] += v * amp * env * lfo;
        }
    }

    /** 종소리 한 음. 루프 밖으로 나가는 샘플은 처음으로 되감는다. */
    private static void bell(double[] buf, double startSec, double freq, double durSec, double amp, double decaySec) {
        int n = buf.length;
        double rate = Synth.RATE;
        int start = (int) Math.round(startSec * rate);
        int len = (int) Math.round(durSec * rate);
        double[] ratios = {1.0, 2.0, 2.76, 5.4};
        double[] gains = {1.0, 0.28, 0.16, 0.05};
        for (int k = 0; k < len; k++) {
            double t = k / rate;
            double env = (0.5 - 0.5 * Math.cos(Math.PI * Math.min(1, t / 0.006)))
                    * Math.exp(-t / decaySec) * Math.min(1, (durSec - t) / 0.02);
            double v = 0;
            for (int p = 0; p < ratios.length; p++) {
                v += Math.sin(2 * Math.PI * freq * ratios[p] * t) * gains[p];
            }
            buf[(start + k) % n] += v * amp * env;
        }
    }

    /** 옅은 잡음 성분. 꼬리를 머리에 크로스페이드해 이음매가 들리지 않게 한다. */
    private static void shimmer(double[] buf) {
        int n = buf.length;
        double rate = Synth.RATE;
        int fade = (int) Math.round(0.5 * rate);
        double[] sh = new double[n + fade];
        java.util.Random rnd = new java.util.Random(20261201L);
        double y = 0;
        double a = 1 - Math.exp(-2 * Math.PI * 1200 / rate);
        for (int i = 0; i < sh.length; i++) {
            double x = rnd.nextDouble() * 2 - 1;
            y += (x - y) * a;
            sh[i] = y;
        }
        for (int i = 0; i < n; i++) {
            double v;
            if (i < fade) {
                double w = i / (double) fade;
                v = sh[i] * w + sh[n + i] * (1 - w);
            } else {
                v = sh[i];
            }
            double t = i / rate;
            double env = 0.55 + 0.45 * Math.sin(2 * Math.PI * 3 * t / LOOP_SECONDS + 1.3);
            buf[i] += v * 0.09 * env;
        }
    }
}
