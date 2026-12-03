package sokoban.ui;

import java.awt.Color;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Properties;

/** 플레이어(정사면체) 색 목록·해금 조건·선택값. 선택한 색은 ~/.sokoban25d/playercolor.properties에 따로 저장한다. */
final class PlayerColors {
    private PlayerColors() {
    }

    /** unlockAt = 이 색을 쓰려면 클리어해야 하는 레벨 수. */
    record Entry(String name, Color color, int unlockAt) {
    }

    static final List<Entry> ALL = List.of(
            new Entry("파랑", Theme.PLAYER, 0),
            new Entry("노랑", new Color(0xfff35c), 5),
            new Entry("초록", new Color(0x8bd62f), 10),
            new Entry("빨강", new Color(0xe5383b), 15),
            new Entry("보라", new Color(0xa24bff), 20),
            new Entry("분홍", new Color(0xff9ecb), 25),
            new Entry("하양", new Color(0xeef0f6), 30));

    private static final Path FILE =
            Path.of(System.getProperty("user.home"), ".sokoban25d", "playercolor.properties");
    private static int selected = 0;

    /** 지금 플레이어에게 칠할 색. */
    static Color current() {
        return ALL.get(selected).color();
    }

    static int selected() {
        return selected;
    }

    /** 색을 고르고 파일에 저장한다. */
    static void select(int index) {
        if (index < 0 || index >= ALL.size()) index = 0;
        selected = index;
        try {
            Files.createDirectories(FILE.getParent());
            Properties p = new Properties();
            p.setProperty("color", Integer.toString(selected));
            try (OutputStream out = Files.newOutputStream(FILE)) {
                p.store(out, "player color");
            }
        } catch (IOException e) {
            System.err.println("[색 저장 경고] " + e.getMessage());
        }
    }

    /** 실행할 때 저장된 색을 읽는다. 아직 해금되지 않은 색이면 파랑으로 돌린다. */
    static void load(int cleared) {
        int idx = 0;
        try (InputStream in = Files.newInputStream(FILE)) {
            Properties p = new Properties();
            p.load(in);
            idx = Integer.parseInt(p.getProperty("color", "0").trim());
        } catch (IOException | NumberFormatException e) {
            idx = 0;
        }
        if (idx < 0 || idx >= ALL.size() || cleared < ALL.get(idx).unlockAt()) idx = 0;
        selected = idx;
    }
}