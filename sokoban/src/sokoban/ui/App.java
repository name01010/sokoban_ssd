package sokoban.ui;

import sokoban.audio.AudioAssets;
import sokoban.audio.BgmTrack;
import sokoban.audio.Sfx;
import sokoban.audio.SoundManager;
import sokoban.config.GameConfig;
import sokoban.level.LevelRepository;
import sokoban.save.GameSettings;
import sokoban.save.SaveStore;

import javax.swing.JFrame;
import javax.swing.JPanel;
import javax.swing.Timer;
import javax.swing.SwingUtilities;
import java.awt.Color;
import java.awt.Dimension;
import java.awt.Font;
import java.awt.GradientPaint;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.event.KeyAdapter;
import java.awt.event.KeyEvent;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.nio.file.Path;

/** 애플리케이션 루트: 창, 화면 전환, 공용 데이터(설정·레벨·기록). 모든 UI 갱신은 EDT에서 한다 (NFR-5). */
public final class App {
    private final Path home;
    public final GameConfig config;
    public final LevelRepository repo;
    public final SaveStore save;
    public final GameSettings settings;
    /** 합성 사운드 엔진(효과음 + 우주 BGM). 오디오 장치가 없으면 스스로 꺼진다. */
    private final SoundManager sound = new SoundManager();
    private SettingsOverlay overlay;
    final JFrame frame = new JFrame("AstroDeck");
    private final Canvas canvas = new Canvas();
    private Screen screen;
    private String notice;
    private long noticeUntil;
    /** 지금 화면이 요구하는 곡(로비·레벨 선택·에디터는 메뉴곡, 인게임은 인게임곡). */
    private BgmTrack scene = BgmTrack.MENU;

    public App(Path home) {
        this.home = home;
        // 외부 음원 폴더: 게임 폴더에 assets/audio가 있으면 실행 위치와 상관없이 그 폴더를 쓴다(없으면 합성음).
        if (System.getProperty(AudioAssets.ROOT_PROPERTY) == null) {
            Path audio = home.resolve("assets").resolve("audio");
            if (java.nio.file.Files.isDirectory(audio)) {
                System.setProperty(AudioAssets.ROOT_PROPERTY, audio.toAbsolutePath().toString());
            }
        }
        // UC-01: 설정 → 레벨 목록 → 기록 순으로 읽는다.
        this.config = GameConfig.load(home.resolve("config").resolve("game.properties"));
        this.repo = LevelRepository.load(home.resolve("levels"), config);
        this.save = new SaveStore(SaveStore.defaultFile());
        this.settings = new GameSettings(GameSettings.defaultFile());
        PlayerColors.load(clearedCount());
        config.warnings.forEach(w -> System.err.println("[설정 경고] " + w));
        repo.errors.forEach(e -> System.err.println("[레벨 오류] " + e));
        if (save.loadWarning() != null) System.err.println("[저장 경고] " + save.loadWarning());
    }

    /** 효과음·BGM 재생기(화면들이 효과음을 낼 때 쓴다). */
    SoundManager sound() {
        return sound;
    }

    public void start() {
        frame.setDefaultCloseOperation(JFrame.EXIT_ON_CLOSE);
        frame.setContentPane(canvas);
        canvas.setPreferredSize(new Dimension(1000, 700));
        frame.pack();
        frame.setMinimumSize(new Dimension(640, 480));
        frame.setLocationRelativeTo(null);
        // 설정대로 BGM을 시작하고, 창을 닫거나 프로세스가 끝나면 오디오를 정리한다.
        syncSound();
        frame.addWindowListener(new java.awt.event.WindowAdapter() {
            @Override
            public void windowClosing(java.awt.event.WindowEvent e) {
                sound.close();
            }
        });
        Runtime.getRuntime().addShutdownHook(new Thread(sound::close, "sokoban-audio-close"));
        showMainMenu();
        if (!repo.errors.isEmpty()) {
            notify("레벨 파일 오류 " + repo.errors.size() + "건: " + repo.errors.get(0));
        } else if (save.loadWarning() != null) {
            notify(save.loadWarning());
        }
        frame.setVisible(true);
        canvas.requestFocusInWindow();
        new Timer(15, new java.awt.event.ActionListener() {
            long last = System.nanoTime();

            @Override
            public void actionPerformed(java.awt.event.ActionEvent e) {
                long now = System.nanoTime();
                long dt = (now - last) / 1_000_000;
                last = now;
                if (screen != null) screen.tick(dt);
                canvas.repaint();
            }
        }).start();
        if (Boolean.getBoolean("sokoban.editor")) showLevelDesigner();
    }

    // ---------- 설정 창 (Esc) ----------

    /**
     * 설정 창을 연다. context는 그 화면에서만 할 수 있는 항목(계속·나가기 등)이고, 비어 있으면 "닫기"만 둔다.
     * 열려 있는 동안 키·마우스 입력은 설정 창이 모두 가져간다.
     */
    void openSettings(java.util.List<SettingsOverlay.Row> context) {
        var rows = new java.util.ArrayList<SettingsOverlay.Row>(context);
        if (!rows.isEmpty()) rows.add(SettingsOverlay.separator());
                // 색 변경은 플레이 중이 아닌 화면(메인 메뉴·레벨 선택)에서만 연다
        if (!(screen instanceof PlayScreen)) {
            rows.add(SettingsOverlay.Row.swatches("플레이어 색",
                    new SettingsOverlay.Swatch(PlayerColors.ALL, this::clearedCount,
                            PlayerColors::selected, PlayerColors::select)));
            rows.add(SettingsOverlay.separator());
        }

        rows.add(SettingsOverlay.Row.option("애니메이션 속도", () -> GameSettings.SPEED_NAMES.get(settings.speed()),
                () -> { settings.cycleSpeed(); persistSettings(); }));
        rows.add(SettingsOverlay.Row.option("막힌 칸 번쩍임", () -> settings.blockFlash() ? "켜짐" : "꺼짐",
                () -> { settings.toggleBlockFlash(); persistSettings(); }));
        rows.add(SettingsOverlay.Row.option("층 강조 기본값", () -> settings.layerFocusDefault() ? "켜짐" : "꺼짐",
                () -> { settings.toggleLayerFocusDefault(); persistSettings(); }));
        rows.add(SettingsOverlay.separator());
        rows.addAll(SoundSettings.rows(settings, this::onSoundChanged));
        rows.add(SettingsOverlay.separator());
        rows.add(SettingsOverlay.Row.option("창 크기", () -> maximized() ? "최대화" : "기본",
                () -> frame.setExtendedState(maximized() ? JFrame.NORMAL : JFrame.MAXIMIZED_BOTH)));
        rows.add(SettingsOverlay.Row.option("설정 기본값으로", () -> "실행",
                () -> { settings.resetToDefaults(); persistSettings(); }));
        rows.add(SettingsOverlay.Row.code("테스트 코드", this::applyTestCode));
        rows.add(SettingsOverlay.separator());
        rows.add(SettingsOverlay.Row.danger("진행 기록 초기화",
                "모든 레벨의 클리어 기록(별·점수·최소 이동)이 삭제되고\n레벨 해금도 처음 상태로 돌아갑니다.\n이 작업은 되돌릴 수 없습니다. 계속할까요?",
                this::resetProgress));
        if (context.isEmpty()) rows.add(SettingsOverlay.Row.action("닫기", this::closeSettings));
        overlay = new SettingsOverlay(rows, this::closeSettings, () -> sound.play(Sfx.CLICK));
    }

    /** 설정 창에서 사운드 항목을 바꿨을 때: 파일에 저장하고 바로 재생에 반영한다. */
    private void onSoundChanged() {
        persistSettings();
        syncSound();
    }

    /** 설정 값 네 가지를 오디오 엔진에 반영한다(BGM 토글·음량, 효과음 토글·음량). */
    private void syncSound() {
        sound.apply(settings.bgmEnabled(), settings.bgmVolume(), settings.sfxEnabled(), settings.sfxVolume());
        sound.setBgmTrack(activeTrack());
    }

    /**
     * 지금 틀어야 하는 곡: 설정이 자동이면 화면이 고른 곡, 고정이면 그 곡.
     * 곡을 바꾸면 엔진이 0.6초 겹쳐 넘기므로 화면 전환에서도 뚝 끊기지 않는다.
     */
    private BgmTrack activeTrack() {
        return switch (settings.bgmMode()) {
            case 1 -> BgmTrack.MENU;
            case 2 -> BgmTrack.PLAY;
            default -> scene;
        };
    }

    /** 화면이 바뀔 때 그 화면의 곡을 요청한다(설정이 특정 곡을 고정했으면 그 곡이 이긴다). */
    private void enterScene(BgmTrack kind) {
        scene = kind;
        sound.setBgmTrack(activeTrack());
    }

    void closeSettings() {
        overlay = null;
        canvas.requestFocusInWindow();
    }

    boolean settingsOpen() {
        return overlay != null;
    }

    private boolean maximized() {
        return (frame.getExtendedState() & JFrame.MAXIMIZED_BOTH) == JFrame.MAXIMIZED_BOTH;
    }

    private void persistSettings() {
        try {
            settings.save();
        } catch (java.io.IOException e) {
            notify("설정을 저장하지 못했습니다: " + e.getMessage());
        }
    }

    private void resetProgress() {
        save.clearAll();
        PlayerColors.select(0);
        try {
            save.save();
            notify("진행 기록을 초기화했습니다.");
        } catch (java.io.IOException e) {
            notify("기록 파일을 쓰지 못했습니다: " + e.getMessage());
        }
        closeSettings();
        // 레벨 선택·플레이 도중이면 해금 상태가 바뀌었으니 안전한 화면으로 돌아간다.
        if (!(screen instanceof MainMenuScreen)) showMainMenu();
    }

    /**
     * 설정 창의 테스트 코드를 적용한다. 코드가 맞으면 모든 출고 레벨을 클리어 상태로 저장하고,
     * 결과 메시지를 설정 창에 그대로 돌려준다(레벨 선택은 기록을 그릴 때마다 읽으므로 바로 별이 채워진다).
     */
    private SettingsOverlay.CodeResult applyTestCode(String code) {
        try {
            var result = sokoban.save.TestCode.apply(code, repo.levels, save);
            return result.ok()
                    ? SettingsOverlay.CodeResult.done(result.message())
                    : SettingsOverlay.CodeResult.error(result.message());
        } catch (java.io.IOException e) {
            return SettingsOverlay.CodeResult.error("기록 파일을 쓰지 못했습니다: " + e.getMessage());
        }
    }

    // ---------- 화면 전환 ----------

    void setScreen(Screen s) {
        this.screen = s;
        canvas.requestFocusInWindow();
    }

    /** 모달 대화상자 등을 닫은 뒤 키 입력을 받는 캔버스로 포커스를 되돌린다. */
    void focusCanvas() {
        canvas.requestFocusInWindow();
    }

    Dimension canvasSize() {
        return canvas.getSize();
    }

    void showMainMenu() {
        enterScene(BgmTrack.MENU);
        setScreen(new MainMenuScreen(this));
    }

    void showLevelDesigner() {
        enterScene(BgmTrack.MENU);
        try {
            var editor = new sokoban.editor.LevelDesigner(home.resolve("config/editor-blocks.properties"));
            editor.setPlaytest(this::testEditorLevel);
            editor.openIn(frame, () -> { showMainMenu(); focusCanvas(); });
        } catch (Exception e) {
            notify("레벨 디자이너를 열 수 없습니다: " + e.getMessage());
        }
    }

    private void testEditorLevel(sokoban.core.Level level) {
        var editorContent = frame.getContentPane();
        String editorTitle = frame.getTitle();
        frame.setContentPane(canvas);
        frame.setTitle("레벨 테스트 — " + level.name);
        enterScene(BgmTrack.PLAY);
        setScreen(new PlayScreen(this, level, () -> {
            showMainMenu();
            frame.setContentPane(editorContent);
            frame.setTitle(editorTitle);
            frame.revalidate(); frame.repaint();
        }));
        frame.revalidate(); frame.repaint(); focusCanvas();
    }

    void showLevelSelect(int focus) {
        enterScene(BgmTrack.MENU);
        setScreen(new LevelSelectScreen(this, focus));
    }

    void startLevel(int index) {
        enterScene(BgmTrack.PLAY);
        setScreen(new PlayScreen(this, index));
    }

        /** 지금까지 클리어한 레벨 수(플레이어 색 해금 기준). */
    int clearedCount() {
        int c = 0;
        for (var lv : repo.levels) if (save.cleared(lv.id)) c++;
        return c;
    }

    /** 이전 레벨을 별 1개 이상으로 클리어하면 해금 (FR-5.7). */
    boolean isUnlocked(int index) {
        return index == 0 || save.cleared(repo.levels.get(index - 1).id);
    }

    int firstOpenLevel() {
        for (int i = 0; i < repo.levels.size(); i++) {
            if (isUnlocked(i) && !save.cleared(repo.levels.get(i).id)) return i;
        }
        return Math.max(0, repo.levels.size() - 1);
    }

    /** 잠깐 떠 있는 안내 메시지. */
    void notify(String msg) {
        notice = msg;
        noticeUntil = System.currentTimeMillis() + 5000;
    }

    // ---------- 화면 호스트 ----------

    private final class Canvas extends JPanel {
        private static final long serialVersionUID = 1L;

        Canvas() {
            setFocusable(true);
            setFocusTraversalKeysEnabled(false); // Tab을 게임 키로 쓴다
            enableInputMethods(false);          // 한글 입력기가 단축키를 가로채지 않게 한다
            setDoubleBuffered(true);
            addKeyListener(new KeyAdapter() {
                @Override
                public void keyPressed(KeyEvent e) {
                    if (overlay != null) overlay.keyPressed(KeyNormalizer.normalize(e));
                    else if (screen != null) screen.keyPressed(KeyNormalizer.normalize(e));
                }
            });
            MouseAdapter m = new MouseAdapter() {
                @Override
                public void mouseMoved(MouseEvent e) {
                    if (overlay != null) overlay.mouseMoved(e.getX(), e.getY());
                    else if (screen != null) screen.mouseMoved(e.getX(), e.getY());
                }

                @Override
                public void mouseExited(MouseEvent e) {
                    if (screen != null) screen.mouseExited();
                }

                @Override
                public void mouseDragged(MouseEvent e) {
                    if (overlay == null && screen != null) screen.mouseDragged(e.getX(), e.getY());
                }

                @Override
                public void mousePressed(MouseEvent e) {
                    if (overlay == null && screen != null) screen.mousePressed(e.getX(), e.getY());
                }

                @Override
                public void mouseReleased(MouseEvent e) {
                    if (overlay == null && screen != null) screen.mouseReleased(e.getX(), e.getY());
                }

                @Override
                public void mouseClicked(MouseEvent e) {
                    requestFocusInWindow();
                    if (SwingUtilities.isLeftMouseButton(e) && e.getClickCount() == 1) {
                        if (overlay != null) overlay.mouseClicked(e.getX(), e.getY());
                        else if (screen != null) screen.mouseClicked(e.getX(), e.getY());
                    }
                }
            };
            addMouseListener(m);
            addMouseMotionListener(m);
        }

        @Override
        protected void paintComponent(Graphics g0) {
            Graphics2D g = (Graphics2D) g0.create();
            g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
            int w = getWidth(), h = getHeight();
            g.setPaint(new GradientPaint(0, 0, Theme.BG_TOP, 0, h, Theme.BG_BOTTOM));
            g.fillRect(0, 0, w, h);
            if (screen != null) screen.paint(g, w, h);
            if (overlay != null) overlay.paint(g, w, h);
            if (notice != null) {
                if (System.currentTimeMillis() > noticeUntil) {
                    notice = null;
                } else {
                    g.setFont(Theme.font(Font.PLAIN, 15f));
                    int tw = g.getFontMetrics().stringWidth(notice);
                    int bw = Math.min(w - 20, tw + 30);
                    g.setColor(new Color(0, 0, 0, 200));
                    g.fillRoundRect((w - bw) / 2, h - 60, bw, 36, 12, 12);
                    g.setColor(Theme.ACCENT);
                    g.setClip((w - bw) / 2, h - 60, bw, 36);
                    g.drawString(notice, (w - tw) / 2 > 10 ? (w - tw) / 2 : (w - bw) / 2 + 15, h - 37);
                }
            }
            g.dispose();
        }
    }
}
