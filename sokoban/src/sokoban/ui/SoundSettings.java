package sokoban.ui;

import sokoban.save.GameSettings;

import java.util.List;

/**
 * 설정 창의 사운드 항목: 배경음악 켜기/끄기·음량·곡 선택과 효과음 켜기/끄기·음량.
 *
 * <p>항목을 누를 때마다 {@code changed}를 실행하므로, 저장과 재생 반영은 부르는 쪽(App)이 한 곳에서 한다.
 * 음량 줄은 5%씩 움직이며 −/+ 버튼·막대 클릭·←→ 키로 조절한다. 곡 선택은 누를 때마다
 * 자동(화면별) → 메뉴곡 고정 → 인게임곡 고정 순서로 돌고, 바꾸는 즉시 재생에 반영된다.
 */
final class SoundSettings {
    /** 음량 한 단계(%). */
    static final int STEP = 5;

    private SoundSettings() {
    }

    /** 설정 창에 넣을 사운드 줄 5개(BGM 토글·음량·곡, 효과음 토글·음량). */
    static List<SettingsOverlay.Row> rows(GameSettings settings, Runnable changed) {
        return List.of(
                SettingsOverlay.Row.option("배경음악 (BGM)", () -> onOff(settings.bgmEnabled()),
                        () -> {
                            settings.toggleBgm();
                            changed.run();
                        }),
                SettingsOverlay.Row.slider("배경음악 음량", GameSettings.VOLUME_MIN, GameSettings.VOLUME_MAX, STEP,
                        settings::bgmVolume,
                        v -> {
                            settings.setBgmVolume(v);
                            changed.run();
                        }),
                SettingsOverlay.Row.option("배경음악 곡", settings::bgmModeName,
                        () -> {
                            settings.cycleBgmMode();
                            changed.run();
                        }),
                SettingsOverlay.Row.option("효과음 (SFX)", () -> onOff(settings.sfxEnabled()),
                        () -> {
                            settings.toggleSfx();
                            changed.run();
                        }),
                SettingsOverlay.Row.slider("효과음 음량", GameSettings.VOLUME_MIN, GameSettings.VOLUME_MAX, STEP,
                        settings::sfxVolume,
                        v -> {
                            settings.setSfxVolume(v);
                            changed.run();
                        })
        );
    }

    private static String onOff(boolean on) {
        return on ? "켜짐" : "꺼짐";
    }
}
