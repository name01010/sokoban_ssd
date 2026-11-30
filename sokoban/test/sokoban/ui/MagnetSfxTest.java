package sokoban.ui;

import sokoban.audio.Sfx;
import sokoban.core.Direction;
import sokoban.core.Engine;
import sokoban.core.Level;
import sokoban.core.StepResult;
import sokoban.level.LevelParser;

import java.util.ArrayList;
import java.util.List;

/**
 * 화면 효과음 배선 회귀: 자기장이 상자를 끌어당기는 동안 흡인 단계마다 {@link Sfx#MAGNET}이
 * 정확히 한 번씩 울린다. (b6ba4e3에서 이 소리를 내는 메서드가 아무 데서도 불리지 않아
 * 흡인 연출에 소리만 빠졌던 문제를 다시 막는다.)
 */
public final class MagnetSfxTest {
    private MagnetSfxTest() {
    }

    private static void check(boolean c, String msg) {
        if (!c) throw new AssertionError(msg);
    }

    /** 흡인이 일어나는 한 턴(철 상자가 여러 칸 끌려온다)을 만든다. */
    private static StepResult pull() throws Exception {
        Level level = LevelParser.parse("magnet-sfx", List.of(
                "id: magnet-sfx", "magnet.0,1,0: +X,7", "layer 0", "@S------", "M----I-."));
        StepResult r = Engine.step(level, level.initial, Direction.RIGHT);
        check(r != null, "이동이 성립해야 한다");
        check(r.phases().size() > 2, "흡인 단계가 여러 개인 이동이어야 한다: phases=" + r.phases().size());
        return r;
    }

    /** 애니메이션 프레임을 60fps로 끝까지 돌린다(PlayScreen.tick과 같은 호출 순서). */
    private static void runFrames(MagnetPhases phases, StepResult step, long totalMs) {
        for (long t = 0; t < totalMs; t += 16) phases.advance(step, t, totalMs);
    }

    /** 이동 애니메이션이 진행되면 흡인 단계마다 험이 한 번씩 울린다. */
    public static void magnetPhasesSound() throws Exception {
        StepResult step = pull();
        int hums = step.phases().size() - 1;            // 첫 항목은 수동 이동(이동음은 playMoveSound가 낸다)
        long totalMs = 110L * step.phases().size();     // PlayScreen.animationMillis와 같은 식(1800ms 상한 이하)

        List<Sfx> played = new ArrayList<>();
        MagnetPhases phases = new MagnetPhases(played::add);

        // 1) 시작 프레임(elapsed 0)에는 아직 흡인음이 없다.
        phases.advance(step, 0, totalMs);
        check(played.isEmpty(), "시작 프레임에는 흡인음이 없다: " + played);

        // 2) 60fps로 끝까지 진행하면 흡인 단계마다 정확히 한 번씩 MAGNET이 울린다.
        runFrames(phases, step, totalMs);
        check(played.size() == hums, "흡인 " + hums + "단계 → 흡인음 " + hums + "회, 실제=" + played);
        check(played.stream().allMatch(s -> s == Sfx.MAGNET), "흡인음은 Sfx.MAGNET: " + played);

        // 3) 애니메이션이 끝난 뒤 프레임이 더 와도 같은 단계를 다시 울리지 않는다.
        for (int i = 0; i < 10; i++) phases.advance(step, totalMs, totalMs);
        check(played.size() == hums, "같은 단계를 두 번 울리지 않는다: " + played);

        // 4) 프레임이 크게 튀어 한 번에 끝까지 가도 건너뛴 단계를 빠짐없이 울린다.
        List<Sfx> jumped = new ArrayList<>();
        new MagnetPhases(jumped::add).advance(step, totalMs, totalMs);
        check(jumped.size() == hums, "한 프레임에 몰아쳐도 " + hums + "회: " + jumped);

        // 5) 다음 이동(새 결과)이 시작되면 스스로 기록을 비운다 — 초기화를 잊어도 소리가 묵살되지 않는다.
        StepResult next = pull();
        List<Sfx> reused = new ArrayList<>();
        MagnetPhases again = new MagnetPhases(reused::add);
        again.advance(step, totalMs, totalMs);
        again.advance(next, totalMs, totalMs);
        check(reused.size() == 2 * hums, "새 이동에서도 같은 횟수로 울린다: " + reused);

        // 6) 흡인이 없는 보통 이동과 애니메이션 없음(null)은 험을 내지 않는다.
        Level plain = LevelParser.parse("plain", List.of("id: plain", "layer 0", "#@$.#"));
        StepResult walk = Engine.step(plain, plain.initial, Direction.RIGHT);
        List<Sfx> quiet = new ArrayList<>();
        MagnetPhases none = new MagnetPhases(quiet::add);
        runFrames(none, walk, 110);
        none.advance(null, 0, 110);
        check(quiet.isEmpty(), "흡인 없는 이동에는 험이 없다: " + quiet);
    }
}
