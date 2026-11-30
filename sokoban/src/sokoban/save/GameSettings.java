package sokoban.save;

import java.io.IOException;
import java.io.Reader;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Properties;

/**
 * 사용자 설정(Esc 설정 창). 진행 기록과 다른 파일(settings.properties)에 저장한다.
 * 파일이 없거나 손상되면 기본값으로 시작하며, 잘못된 값 하나는 그 항목만 기본값으로 대체한다.
 * 사운드 항목(bgmEnabled·sfxEnabled·bgmVolume·sfxVolume·bgmMode)이 없는 옛 설정 파일도 그대로 읽는다.
 */
public final class GameSettings {
    /** 애니메이션 속도 이름(느리게·보통·빠르게). 밖에서 고칠 수 없는 목록으로 공개한다. */
    public static final List<String> SPEED_NAMES = List.of("느리게", "보통", "빠르게");
    private static final long[] SPEED_MS = {170, 110, 70};

    /** 음량 범위(%). */
    public static final int VOLUME_MIN = 0;
    public static final int VOLUME_MAX = 100;
    /** 배경음악 곡 선택 이름. 0은 화면에 따라 자동, 1·2는 한 곡으로 고정. */
    public static final List<String> BGM_MODES = List.of("자동(화면별)", "메뉴곡 고정", "인게임곡 고정");
    /** 배경음악 기본 음량(%). 은은하게 깔리도록 효과음보다 낮다. */
    public static final int DEFAULT_BGM_VOLUME = 70;
    /** 효과음 기본 음량(%). */
    public static final int DEFAULT_SFX_VOLUME = 80;

    private final Path file;
    private int speed = 1;
    private boolean blockFlash = true;
    private boolean layerFocusDefault = false;
    private boolean bgmEnabled = true;
    private boolean sfxEnabled = true;
    private int bgmVolume = DEFAULT_BGM_VOLUME;
    private int sfxVolume = DEFAULT_SFX_VOLUME;
    /** 배경음악 곡 선택(0 자동, 1 메뉴곡 고정, 2 인게임곡 고정). */
    private int bgmMode = 0;

    public GameSettings(Path file) {
        this.file = file;
        load();
    }

    /** 진행 기록 파일과 같은 폴더의 settings.properties. */
    public static Path defaultFile() {
        String override = System.getProperty("sokoban.settings");
        if (override != null) return Path.of(override);
        return SaveStore.defaultFile().resolveSibling("settings.properties");
    }

    private void load() {
        if (file == null || !Files.isRegularFile(file)) return;
        Properties p = new Properties();
        try (Reader r = Files.newBufferedReader(file, StandardCharsets.UTF_8)) {
            p.load(r);
        } catch (IOException | IllegalArgumentException e) {
            return;
        }
        try {
            int s = Integer.parseInt(p.getProperty("animSpeed", "1").trim());
            if (s >= 0 && s < SPEED_MS.length) speed = s;
        } catch (NumberFormatException ignored) {
            // 기본값 유지
        }
        blockFlash = !"false".equalsIgnoreCase(p.getProperty("blockFlash", "true").trim());
        layerFocusDefault = "true".equalsIgnoreCase(p.getProperty("layerFocusDefault", "false").trim());
        bgmEnabled = !"false".equalsIgnoreCase(p.getProperty("bgmEnabled", "true").trim());
        sfxEnabled = !"false".equalsIgnoreCase(p.getProperty("sfxEnabled", "true").trim());
        bgmVolume = volume(p.getProperty("bgmVolume"), DEFAULT_BGM_VOLUME);
        sfxVolume = volume(p.getProperty("sfxVolume"), DEFAULT_SFX_VOLUME);
        bgmMode = mode(p.getProperty("bgmMode"));
    }

    /** 저장된 곡 선택을 읽는다. 범위를 벗어나거나 숫자가 아니면 자동(0). */
    private static int mode(String raw) {
        if (raw == null) return 0;
        try {
            int v = Integer.parseInt(raw.trim());
            return v >= 0 && v < BGM_MODES.size() ? v : 0;
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    /** 저장된 음량을 읽는다. 숫자가 아니면 기본값, 범위를 벗어나면 0~100으로 자른다. */
    private static int volume(String raw, int fallback) {
        if (raw == null) return fallback;
        try {
            return Math.max(VOLUME_MIN, Math.min(VOLUME_MAX, Integer.parseInt(raw.trim())));
        } catch (NumberFormatException e) {
            return fallback;
        }
    }

    public int speed() {
        return speed;
    }

    /** 이동 한 칸 애니메이션 시간(ms). */
    public long animMs() {
        return SPEED_MS[speed];
    }

    public boolean blockFlash() {
        return blockFlash;
    }

    public boolean layerFocusDefault() {
        return layerFocusDefault;
    }

    public boolean bgmEnabled() {
        return bgmEnabled;
    }

    public boolean sfxEnabled() {
        return sfxEnabled;
    }

    /** 배경음악 음량(0~100%). */
    public int bgmVolume() {
        return bgmVolume;
    }

    /** 효과음 음량(0~100%). */
    public int sfxVolume() {
        return sfxVolume;
    }

    /** 배경음악 곡 선택(0 자동, 1 메뉴곡 고정, 2 인게임곡 고정). */
    public int bgmMode() {
        return bgmMode;
    }

    /** 곡 선택 이름(설정 창 표시용). */
    public String bgmModeName() {
        return BGM_MODES.get(bgmMode);
    }

    public void cycleSpeed() {
        speed = (speed + 1) % SPEED_MS.length;
    }

    public void toggleBlockFlash() {
        blockFlash = !blockFlash;
    }

    public void toggleLayerFocusDefault() {
        layerFocusDefault = !layerFocusDefault;
    }

    public void toggleBgm() {
        bgmEnabled = !bgmEnabled;
    }

    public void toggleSfx() {
        sfxEnabled = !sfxEnabled;
    }

    /** 배경음악 음량을 정한다. 범위를 벗어난 값은 0~100으로 자른다. */
    public void setBgmVolume(int percent) {
        bgmVolume = clampVolume(percent);
    }

    /** 효과음 음량을 정한다. 범위를 벗어난 값은 0~100으로 자른다. */
    public void setSfxVolume(int percent) {
        sfxVolume = clampVolume(percent);
    }

    /** 곡 선택을 한 단계씩 돌린다(자동 → 메뉴곡 → 인게임곡 → 자동). */
    public void cycleBgmMode() {
        bgmMode = (bgmMode + 1) % BGM_MODES.size();
    }

    /** 곡 선택을 정한다. 범위를 벗어난 값은 가장 가까운 값으로 자른다. */
    public void setBgmMode(int mode) {
        bgmMode = Math.max(0, Math.min(BGM_MODES.size() - 1, mode));
    }

    private static int clampVolume(int percent) {
        return Math.max(VOLUME_MIN, Math.min(VOLUME_MAX, percent));
    }

    /** 기본값으로 되돌린다(저장은 save()). */
    public void resetToDefaults() {
        speed = 1;
        blockFlash = true;
        layerFocusDefault = false;
        bgmEnabled = true;
        sfxEnabled = true;
        bgmVolume = DEFAULT_BGM_VOLUME;
        sfxVolume = DEFAULT_SFX_VOLUME;
        bgmMode = 0;
    }

    public void save() throws IOException {
        if (file == null) return;
        Properties p = new Properties();
        p.setProperty("animSpeed", String.valueOf(speed));
        p.setProperty("blockFlash", String.valueOf(blockFlash));
        p.setProperty("layerFocusDefault", String.valueOf(layerFocusDefault));
        p.setProperty("bgmEnabled", String.valueOf(bgmEnabled));
        p.setProperty("sfxEnabled", String.valueOf(sfxEnabled));
        p.setProperty("bgmVolume", String.valueOf(bgmVolume));
        p.setProperty("sfxVolume", String.valueOf(sfxVolume));
        p.setProperty("bgmMode", String.valueOf(bgmMode));
        Path parent = file.toAbsolutePath().getParent();
        if (parent != null) Files.createDirectories(parent);
        try (Writer w = Files.newBufferedWriter(file, StandardCharsets.UTF_8)) {
            p.store(w, "AstroDeck settings");
        }
    }
}
