package sokoban.audio;

import java.util.Arrays;
import java.util.EnumSet;
import java.util.Set;

/** 순수 합성 사운드: 효과음 파형 9종, 우주 BGM 루프, 음량 경계와 무출력 환경 안전. */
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
