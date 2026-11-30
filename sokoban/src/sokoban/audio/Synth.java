package sokoban.audio;

/**
 * 외부 라이브러리·음원 파일 없이 16-bit 모노 PCM 파형을 메모리에서 합성하는 도구.
 *
 * <p>합성은 모두 순수 계산이라 오디오 장치가 없는 환경에서도 그대로 돌려 결과를 검사할 수 있다
 * ({@code SoundTest}). 샘플 값은 -1.0~1.0 실수로 쌓고, 마지막에 16-bit 정수로 바꾼다.
 */
public final class Synth {
    /** 샘플링 레이트(Hz). 효과음과 BGM이 같은 형식을 쓴다. */
    public static final int RATE = 22050;

    private Synth() {
    }

    /** 초를 샘플 수로 바꾼다(최소 1). */
    public static int samples(double seconds) {
        return Math.max(1, (int) Math.round(seconds * RATE));
    }

    /** 실수 버퍼에 파형을 쌓는 작업대. 여러 음을 겹쳐 한 효과음을 만든다. */
    public static final class Track {
        private final double[] buf;
        private final int rate;

        public Track(double seconds) {
            this(seconds, RATE);
        }

        public Track(double seconds, int rate) {
            this.rate = rate;
            this.buf = new double[samples(seconds)];
        }

        public int length() {
            return buf.length;
        }

        /** 합성한 실수 샘플(-1.0~1.0 근처). */
        public double[] raw() {
            return buf;
        }

        /**
         * 사인 한 음을 더한다.
         *
         * @param startSec  시작 시각(초)
         * @param freqHz    주파수(Hz)
         * @param durSec    길이(초)
         * @param amp       최대 진폭(1.0 = 풀스케일)
         * @param attackSec 어택(초). 0이면 바로 최대
         * @param decaySec  지수 감쇠 시정수(초)
         */
        public void tone(double startSec, double freqHz, double durSec, double amp, double attackSec, double decaySec) {
            int start = (int) Math.round(startSec * rate);
            int n = Math.max(1, (int) Math.round(durSec * rate));
            double step = 2 * Math.PI * freqHz / rate;
            double phase = 0;
            for (int k = 0; k < n; k++) {
                int i = start + k;
                if (i < 0 || i >= buf.length) continue;
                buf[i] += Math.sin(phase) * amp * envelope(k / (double) rate, attackSec, decaySec, n / (double) rate);
                phase += step;
            }
        }

        /** 배음 몇 개를 겹친 종소리. 우주 벨 아르페지오에 쓴다. */
        public void bell(double startSec, double freqHz, double durSec, double amp, double decaySec) {
            double[] ratios = {1.0, 2.0, 2.76, 5.4};
            double[] gains = {1.0, 0.32, 0.22, 0.07};
            for (int p = 0; p < ratios.length; p++) {
                tone(startSec, freqHz * ratios[p], durSec, amp * gains[p], 0.004, decaySec / (1 + p * 0.8));
            }
        }

        /** 주파수를 f0에서 f1로 미끄러뜨리는 음(포탈 워프·자기장). */
        public void glide(double startSec, double f0, double f1, double durSec, double amp,
                          double attackSec, double decaySec) {
            int start = (int) Math.round(startSec * rate);
            int n = Math.max(1, (int) Math.round(durSec * rate));
            double phase = 0;
            for (int k = 0; k < n; k++) {
                int i = start + k;
                double f = f0 + (f1 - f0) * (k / (double) n);
                if (i >= 0 && i < buf.length) {
                    buf[i] += Math.sin(phase) * amp * envelope(k / (double) rate, attackSec, decaySec, n / (double) rate);
                }
                phase += 2 * Math.PI * f / rate;
            }
        }

        /**
         * 잡음을 한 극 저역 통과시켜 더한다(숨소리·타격감).
         *
         * @param seed 고정 난수 시드. 같은 효과음은 언제나 같은 파형이 된다
         */
        public void noise(double startSec, double durSec, double amp, double decaySec, long seed) {
            int start = (int) Math.round(startSec * rate);
            int n = Math.max(1, (int) Math.round(durSec * rate));
            java.util.Random rnd = new java.util.Random(seed);
            double y = 0;
            double a = 1 - Math.exp(-2 * Math.PI * 2400 / rate);   // 2.4kHz 한 극 저역 통과
            for (int k = 0; k < n; k++) {
                int i = start + k;
                double x = rnd.nextDouble() * 2 - 1;
                y += (x - y) * a;
                if (i >= 0 && i < buf.length) {
                    buf[i] += y * amp * envelope(k / (double) rate, 0.002, decaySec, n / (double) rate);
                }
            }
        }

        /** 어택·지수 감쇠·끝 페이드로 클릭을 없앤 포락선. */
        private static double envelope(double t, double attackSec, double decaySec, double durSec) {
            return Synth.envelope(t, attackSec, decaySec, durSec);
        }
    }

    /** 어택·지수 감쇠·끝 페이드로 클릭을 없앤 포락선. 트랙과 루프 합성이 함께 쓴다. */
    private static double envelope(double t, double attackSec, double decaySec, double durSec) {
        double a = attackSec <= 0 ? 1 : Math.min(1, t / attackSec);
        double decay = decaySec <= 0 ? 1 : Math.exp(-t / decaySec);
        double tail = Math.min(1, Math.max(0, (durSec - t) / 0.006));   // 마지막 6ms 페이드
        return a * decay * tail;
    }

    // ---------- 루프 버퍼용(끝을 넘는 꼬리를 처음으로 되감는다) ----------

    /**
     * 반복 재생할 버퍼에 배음 몇 개를 겹친 음 하나를 더한다.
     *
     * <p>루프 끝을 넘어가는 꼬리는 처음으로 되감아 더하므로, 마지막 음이 끝까지 울려도 이음매가 끊기지 않는다.
     * 시작 위치는 {@code startSec}을 샘플로 반올림해 정하므로, 박자 격자에 놓은 음은 언제나 같은 샘플에서 시작한다.
     *
     * @param loop      더할 실수 버퍼(길이 = 루프 샘플 수)
     * @param startSec  루프 안에서의 시작 시각(초)
     * @param freq      기본 주파수(Hz)
     * @param durSec    소리 길이(초)
     * @param amp       최대 진폭(1.0 = 풀스케일)
     * @param attackSec 어택(초). 0이면 바로 최대
     * @param decaySec  지수 감쇠 시정수(초)
     * @param ratios    배음 배율(예: {1, 2, 3})
     * @param gains     배음별 세기(ratios와 같은 길이)
     */
    public static void addTone(double[] loop, double startSec, double freq, double durSec, double amp,
                               double attackSec, double decaySec, double[] ratios, double[] gains) {
        int n = loop.length;
        int start = (int) Math.round(startSec * RATE);
        int len = Math.max(1, (int) Math.round(durSec * RATE));
        for (int k = 0; k < len; k++) {
            double env = envelope(k / (double) RATE, attackSec, decaySec, durSec);
            if (env <= 0) continue;
            double t = k / (double) RATE;
            double v = 0;
            for (int p = 0; p < ratios.length; p++) {
                v += Math.sin(2 * Math.PI * freq * ratios[p] * t) * gains[p];
            }
            loop[Math.floorMod(start + k, n)] += v * amp * env;
        }
    }

    /**
     * 반복 재생할 버퍼에 킥(빠르게 떨어지는 짧은 저음)을 더한다.
     *
     * @param loop     더할 실수 버퍼
     * @param startSec 루프 안에서의 시작 시각(초)
     * @param amp      최대 진폭
     */
    public static void addKick(double[] loop, double startSec, double amp) {
        int n = loop.length;
        int start = (int) Math.round(startSec * RATE);
        double dur = 0.22;
        int len = (int) Math.round(dur * RATE);
        double phase = 0;
        for (int k = 0; k < len; k++) {
            double t = k / (double) RATE;
            double f = 48 + 112 * Math.exp(-t / 0.025);      // 160Hz에서 48Hz로 빠르게 떨어진다
            phase += 2 * Math.PI * f / RATE;
            loop[Math.floorMod(start + k, n)] += Math.sin(phase) * amp * envelope(t, 0.0015, 0.075, dur);
        }
    }

    /**
     * 반복 재생할 버퍼에 하이햇(아주 짧은 고음 잡음)을 더한다.
     *
     * @param loop     더할 실수 버퍼
     * @param startSec 루프 안에서의 시작 시각(초)
     * @param amp      최대 진폭
     * @param seed     고정 난수 시드(같은 자리의 햇은 언제나 같은 소리)
     */
    public static void addHat(double[] loop, double startSec, double amp, long seed) {
        int n = loop.length;
        int start = (int) Math.round(startSec * RATE);
        double dur = 0.06;
        int len = (int) Math.round(dur * RATE);
        java.util.Random rnd = new java.util.Random(seed);
        double a = Math.exp(-2 * Math.PI * 6000 / RATE);     // 약 6kHz 1차 하이패스
        double prevX = 0;
        double prevY = 0;
        for (int k = 0; k < len; k++) {
            double x = rnd.nextDouble() * 2 - 1;
            double y = a * (prevY + x - prevX);
            prevX = x;
            prevY = y;
            loop[Math.floorMod(start + k, n)] += y * amp * envelope(k / (double) RATE, 0.001, 0.014, dur);
        }
    }

    /** 실수 버퍼를 16-bit PCM으로 바꾼다. peak까지 정규화하고 그 밖은 잘라 낸다. */
    public static short[] toPcm(double[] samples, double peak) {
        double max = 0;
        for (double v : samples) max = Math.max(max, Math.abs(v));
        double scale = max <= 0 ? 0 : peak / max;
        short[] pcm = new short[samples.length];
        for (int i = 0; i < samples.length; i++) {
            double v = samples[i] * scale;
            if (v > 1) v = 1;
            if (v < -1) v = -1;
            pcm[i] = (short) Math.round(v * 32767);
        }
        return pcm;
    }

    /** 스케일 없이(이미 -1~1이라고 보고) 16-bit PCM으로 바꾼다. */
    public static short[] toPcm(double[] samples) {
        return toPcm(samples, 1.0);
    }

    /** 최대 진폭(0.0~1.0). */
    public static double peak(short[] pcm) {
        int max = 0;
        for (short s : pcm) max = Math.max(max, Math.abs(s));
        return max / 32767.0;
    }

    /** 실효값(0.0~1.0). 무음 판별에 쓴다. */
    public static double rms(short[] pcm) {
        if (pcm.length == 0) return 0;
        double sum = 0;
        for (short s : pcm) {
            double v = s / 32767.0;
            sum += v * v;
        }
        return Math.sqrt(sum / pcm.length);
    }

    /** 0~100 음량을 0.0~1.0 이득으로. 범위를 벗어난 값은 잘라 낸다. */
    public static float gainOf(int percent) {
        int v = Math.max(0, Math.min(100, percent));
        return v / 100f;
    }
}
