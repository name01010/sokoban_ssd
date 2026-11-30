package sokoban.ui;

import sokoban.audio.Sfx;
import sokoban.core.StepResult;

import java.util.function.Consumer;

/**
 * 이동 애니메이션이 진행되는 동안 자기장 흡인 단계마다 험({@link Sfx#MAGNET})을 한 번씩 울린다.
 *
 * <p>한 턴의 결과({@link StepResult#phases()})는 [수동 이동 1개 + 흡인 단계 n개]이므로 첫 이동음은
 * {@code PlayScreen.playMoveSound}가 내고, 이 클래스는 흡인 단계 n개만 낸다. 프레임이 크게 튀어
 * 진행 위치가 한 번에 여러 단계를 건너뛰어도 건너뛴 단계마다 한 번씩 울리며, 같은 단계를 두 번
 * 울리지 않는다. 이동이 끝나 새 결과로 바뀌면 기록을 스스로 비우므로, 호출부가 초기화를 잊어
 * 다음 이동의 소리가 묵살되는 일이 없다.
 */
final class MagnetPhases {
    private final Consumer<Sfx> play;
    /** 지금까지 소리를 낸 이동 결과(참조가 바뀌면 새 이동이다). */
    private StepResult step;
    /** 이 이동에서 이미 소리를 낸 흡인 단계 번호. */
    private int sounded;

    MagnetPhases(Consumer<Sfx> play) {
        this.play = play;
    }

    /**
     * 애니메이션이 {@code elapsedMillis}만큼 진행된 뒤 프레임마다 부른다.
     *
     * @param result        지금 그리는 이동 결과(없으면 null)
     * @param elapsedMillis 이 이동을 시작한 뒤 흐른 시간
     * @param totalMillis   이 이동의 전체 애니메이션 시간
     */
    void advance(StepResult result, long elapsedMillis, long totalMillis) {
        if (result == null || result.phases().isEmpty()) {
            step = result;
            sounded = 0;
            return;
        }
        if (result != step) {
            step = result;
            sounded = 0;
        }
        int total = result.phases().size();
        int index = (int) Math.min(total - 1, elapsedMillis * total / Math.max(1, totalMillis));
        while (sounded < index) {
            sounded++;
            play.accept(Sfx.MAGNET);
        }
    }
}
