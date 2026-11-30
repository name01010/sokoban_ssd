package sokoban.audio;

import java.util.function.Supplier;

/**
 * 배경음악 트랙. 화면에 따라 엔진이 골라 넘긴다(로비·레벨 선택·에디터는 {@link #MENU}, 인게임은 {@link #PLAY}).
 *
 * <p>두 곡은 빠르기·음색·리듬이 확실히 다르다: 메뉴는 60 BPM 3/4의 박이 없는 듯한 앰비언트 패드,
 * 인게임은 126 BPM 4/4의 킥·베이스·16분음표 아르페지오 그루브다. 루프 길이는 둘 다 박자 격자에 정확히
 * 떨어져 반복해도 밀리지 않는다.
 */
public enum BgmTrack {
    /** 메뉴·레벨 선택·에디터: 차분하고 몽환적인 우주 앰비언트. */
    MENU("메뉴 · 성간 표류", SpaceBgm::pcm),
    /** 인게임: 퍼즐에 집중하게 하는 경쾌한 우주 신스 그루브. */
    PLAY("인게임 · 궤도 질주", InGameBgm::pcm);

    private final String label;
    private final Supplier<short[]> source;

    BgmTrack(String label, Supplier<short[]> source) {
        this.label = label;
        this.source = source;
    }

    /** 설정 창에 보여 줄 이름. */
    public String label() {
        return label;
    }

    /** 빠르기(BPM). */
    public int bpm() {
        return this == MENU ? SpaceBgm.BPM : InGameBgm.BPM;
    }

    /** 루프 길이(초). */
    public double loopSeconds() {
        return this == MENU ? SpaceBgm.LOOP_SECONDS : InGameBgm.LOOP_SECONDS;
    }

    /** 루프 길이(샘플 수). */
    public int loopSamples() {
        return this == MENU ? SpaceBgm.loopSamples() : InGameBgm.loopSamples();
    }

    /** 반복 재생할 16-bit 모노 PCM. 처음 부를 때 합성하고 그 뒤로는 캐시를 돌려준다. */
    public short[] pcm() {
        return source.get();
    }
}
