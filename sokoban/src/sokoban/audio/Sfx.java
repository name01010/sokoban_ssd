package sokoban.audio;

/**
 * 게임 효과음. 외부 음원 파일 없이 처음 재생할 때 파형을 합성해 캐시한다.
 *
 * <p>자산 폴더에 같은 이름의 .wav가 있으면({@link AudioAssets}) 그 파일을 우선 쓰고, 없을 때만 아래 합성음을 쓴다.
 *
 * <p>각 효과음은 짧고 서로 겹쳐도 거슬리지 않게 잡았다: 이동은 아주 짧은 틱, 상자 밀기는 낮은 타격,
 * 포탈은 위로 솟는 톤 스윕, 자기장은 낮게 끌어당기는 험, 막힘은 낮은 에러 톤, 클리어는 밝은 화음 팡파르다.
 * 마지막 샘플은 페이드로 0에 닿아 반복 재생해도 딱딱 끊기는 소리가 나지 않는다.
 */
public enum Sfx {
    /** 일반 이동: 아주 짧고 부드러운 틱. */
    MOVE(1.0f),
    /** 상자 밀기: 낮게 받치는 타격. */
    PUSH(0.9f),
    /** 목표 도달: 두 음이 올라가는 종소리. */
    GOAL(0.9f),
    /** 포탈 워프: 우주 톤 스윕. */
    WARP(0.9f),
    /** 자기장 이동: 낮게 끌어당기는 험. */
    MAGNET(0.85f),
    /** 이동 막힘: 낮은 에러 톤. */
    BLOCKED(0.85f),
    /** 되돌리기: 내려가는 두 음. */
    UNDO(0.8f),
    /** 레벨 클리어: 밝은 화음 팡파르. */
    CLEAR(1.0f),
    /** 메뉴·버튼 클릭. */
    CLICK(0.8f);

    private final float gain;
    private volatile short[] pcm;

    Sfx(float gain) {
        this.gain = gain;
    }

    /** 이 효과음의 상대 크기(0~1). 마스터 효과음 음량에 곱해진다. */
    public float gain() {
        return gain;
    }

    /** 16-bit 모노 PCM. 처음 부를 때 합성하고 그 뒤로는 같은 배열을 돌려준다. */
    public short[] pcm() {
        short[] p = pcm;
        if (p == null) {
            synchronized (this) {
                p = pcm;
                if (p == null) {
                    p = build();
                    pcm = p;
                }
            }
        }
        return p;
    }

    private short[] build() {
        return switch (this) {
            case MOVE -> {
                Synth.Track t = new Synth.Track(0.07);
                t.tone(0, 620, 0.06, 0.42, 0.003, 0.04);
                t.tone(0, 1240, 0.03, 0.10, 0.002, 0.02);
                yield Synth.toPcm(t.raw(), 0.45);
            }
            case PUSH -> {
                Synth.Track t = new Synth.Track(0.15);
                t.tone(0, 130, 0.14, 0.55, 0.004, 0.06);
                t.tone(0, 260, 0.06, 0.14, 0.002, 0.03);
                t.noise(0, 0.08, 0.30, 0.03, 7L);
                yield Synth.toPcm(t.raw(), 0.80);
            }
            case GOAL -> {
                Synth.Track t = new Synth.Track(0.30);
                t.bell(0, 783.99, 0.24, 0.45, 0.13);
                t.bell(0.09, 1174.66, 0.20, 0.40, 0.11);
                t.tone(0, 392.00, 0.28, 0.10, 0.01, 0.16);
                yield Synth.toPcm(t.raw(), 0.70);
            }
            case WARP -> {
                Synth.Track t = new Synth.Track(0.42);
                t.glide(0, 180, 1600, 0.36, 0.45, 0.03, 0.17);
                t.glide(0.01, 90, 800, 0.34, 0.20, 0.04, 0.16);
                t.noise(0.02, 0.30, 0.10, 0.18, 11L);
                t.bell(0.22, 2093.00, 0.18, 0.07, 0.08);
                yield Synth.toPcm(t.raw(), 0.75);
            }
            case MAGNET -> {
                Synth.Track t = new Synth.Track(0.30);
                t.glide(0, 70, 165, 0.27, 0.45, 0.04, 0.19);
                t.glide(0.01, 140, 330, 0.24, 0.14, 0.05, 0.16);
                t.noise(0, 0.20, 0.09, 0.09, 23L);
                yield Synth.toPcm(t.raw(), 0.60);
            }
            case BLOCKED -> {
                Synth.Track t = new Synth.Track(0.15);
                t.glide(0, 152, 104, 0.13, 0.42, 0.002, 0.055);
                t.tone(0, 104, 0.12, 0.22, 0.002, 0.05);
                yield Synth.toPcm(t.raw(), 0.60);
            }
            case UNDO -> {
                Synth.Track t = new Synth.Track(0.19);
                t.tone(0, 523.25, 0.08, 0.32, 0.004, 0.04);
                t.tone(0.06, 349.23, 0.11, 0.32, 0.004, 0.05);
                yield Synth.toPcm(t.raw(), 0.60);
            }
            case CLEAR -> {
                Synth.Track t = new Synth.Track(0.95);
                double[] notes = {523.25, 659.25, 783.99, 1046.50};
                for (int i = 0; i < notes.length; i++) {
                    t.bell(i * 0.11, notes[i], 0.45, 0.30, 0.30);
                }
                for (double f : notes) t.tone(0.33, f, 0.55, 0.10, 0.02, 0.35);
                t.bell(0.36, 2093.00, 0.35, 0.05, 0.20);
                yield Synth.toPcm(t.raw(), 0.85);
            }
            case CLICK -> {
                Synth.Track t = new Synth.Track(0.035);
                t.tone(0, 900, 0.03, 0.35, 0.001, 0.009);
                yield Synth.toPcm(t.raw(), 0.35);
            }
        };
    }
}
