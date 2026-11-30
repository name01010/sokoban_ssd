package sokoban.audio;

/**
 * 인게임 BGM: 126 BPM 4/4 16마디(약 30.5초) 우주 신스 그루브 루프.
 *
 * <p>메뉴 음악({@link SpaceBgm})이 박자 없는 몽환적인 앰비언트인 것과 반대로, 이 곡은 퍼즐에 집중하도록
 * 또렷한 박을 준다: 4분의 1박마다 킥, 8분음표 베이스 펄스, 16분음표 아르페지오, 오프비트 하이햇.
 *
 * <p>박자와 루프가 어긋나지 않도록 모든 음을 <b>샘플 단위 격자</b>에 놓는다. 22050Hz에서 126 BPM이면
 * 한 박이 정확히 10500샘플, 16분음표가 2625샘플, 한 마디가 42000샘플이라 반올림 오차가 없다.
 * 16마디 루프는 672000샘플(= 64박)로 정확히 떨어지므로 반복해도 박이 밀리지 않고, 마지막 음의 꼬리는
 * 처음으로 되감아 이음매가 들리지 않는다.
 *
 * <p>화음은 Am–F–C–G가 4마디씩 도는 진행이다. 파형은 처음 필요할 때 한 번 합성해 캐시하며,
 * 오디오 엔진이 시작할 때 미리(백그라운드에서) 만들어 두므로 레벨에 들어가며 화면이 멈추지 않는다.
 */
public final class InGameBgm {
    /** 빠르기(BPM). 메뉴 음악(60 BPM)과 확실히 구분되는 몰입형 그루브. */
    public static final int BPM = 126;
    /** 한 마디의 박 수(4/4). */
    public static final int BEATS_PER_BAR = 4;
    /** 루프 마디 수. */
    public static final int BARS = 16;
    /** 루프 길이(초). {@code BARS * BEATS_PER_BAR * 60 / BPM} = 약 30.48초. */
    public static final double LOOP_SECONDS = BARS * BEATS_PER_BAR * 60.0 / BPM;
    /** 정규화 목표 최대 진폭. 배경음이라 낮게 잡는다. */
    static final double PEAK = 0.34;
    /** 화음 하나가 도는 마디 수(4마디 = 8초). */
    static final int BARS_PER_CHORD = BARS / 4;

    private static volatile short[] cached;

    private InGameBgm() {
    }

    /** 한 박의 샘플 수(10500). 126 BPM에서 정확히 떨어진다. */
    public static int beatSamples() {
        return Synth.samples(60.0 / BPM);
    }

    /** 루프 길이(샘플 수). 16분음표 256개의 격자와 정확히 맞는다. */
    public static int loopSamples() {
        return Synth.samples(LOOP_SECONDS);
    }

    /** 반복 재생할 16-bit 모노 PCM. 처음 부를 때 합성한다. */
    public static short[] pcm() {
        short[] p = cached;
        if (p == null) {
            synchronized (InGameBgm.class) {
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
        double[] buf = new double[n];
        double beat = 60.0 / BPM;
        double bar = beat * BEATS_PER_BAR;
        double sixteenth = beat / 4;

        // 화음 4개(Am–F–C–G). 0번은 베이스, 1~3번은 아르페지오용 화음 톤이다.
        double[][] chords = {
                {110.00, 220.00, 261.63, 329.63},   // Am
                {87.31, 174.61, 261.63, 349.23},   // F
                {130.81, 261.63, 329.63, 392.00},   // C
                {98.00, 196.00, 246.94, 392.00},   // G
        };
        double[] bassRatios = {1, 2, 3};
        double[] bassGains = {1.0, 0.18, 0.06};
        double[] leadRatios = {1, 2, 3, 4.2};
        double[] leadGains = {1.0, 0.30, 0.14, 0.05};
        double[] padRatios = {1, 2};
        double[] padGains = {1.0, 0.18};
        // 마디 안 16분음표 16개의 아르페지오 모양(화음 톤 번호).
        int[] arp = {1, 2, 3, 2, 1, 3, 2, 3, 1, 2, 3, 2, 1, 3, 2, 3};

        for (int b = 0; b < BARS; b++) {
            double[] chord = chords[b / BARS_PER_CHORD];
            double start = b * bar;

            // 1) 패드: 마디마다 화음을 길게 깔아 우주 공간감을 준다(앞 0.18초 페이드 인).
            for (int v = 0; v < chord.length; v++) {
                Synth.addTone(buf, start, chord[v] * 2, bar * 1.08, 0.030 / (1 + 0.25 * v),
                        0.18, 1.6, padRatios, padGains);
            }

            // 2) 베이스: 8분음표 펄스. 1·3박을 세게, 엇박을 약하게 디디며 굴러간다.
            for (int e = 0; e < 8; e++) {
                double t = start + e * (beat / 2);
                double freq = chord[0] * (e % 4 == 3 ? 2 : 1);
                double amp = e % 2 == 0 ? 0.10 : 0.06;
                Synth.addTone(buf, t, freq, 0.24, amp, 0.004, 0.07, bassRatios, bassGains);
            }

            // 3) 리드 아르페지오: 16분음표로 화음 톤을 오르내린다. 마디 첫 음만 한 옥타브 위에서 반짝인다.
            for (int s = 0; s < 16; s++) {
                double t = start + s * sixteenth;
                double freq = chord[arp[s]] * (s % 8 == 0 ? 4 : 2);
                double amp = s % 4 == 0 ? 0.17 : (s % 2 == 0 ? 0.12 : 0.085);
                Synth.addTone(buf, t, freq, 0.13, amp, 0.002, 0.03, leadRatios, leadGains);
            }

            // 4) 킥: 1·3박. 퍼즐을 푸는 손에 박을 준다.
            for (int k = 0; k < BEATS_PER_BAR; k += 2) {
                Synth.addKick(buf, start + k * beat, 0.22);
            }

            // 5) 하이햇: 8분음표 엇박 네 번. 아주 옅게.
            for (int h = 0; h < 4; h++) {
                Synth.addHat(buf, start + (2 * h + 1) * (beat / 2), h % 2 == 0 ? 0.55 : 0.38, 77000L + b);
            }
        }

        return Synth.toPcm(buf, PEAK);
    }
}
