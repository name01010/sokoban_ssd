package sokoban.ui;

import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Font;
import java.awt.FontMetrics;
import java.awt.Graphics2D;
import java.awt.Rectangle;
import java.awt.event.KeyEvent;
import java.util.List;
import java.util.function.Function;
import java.util.function.IntConsumer;
import java.util.function.IntSupplier;
import java.util.function.Supplier;

/**
 * Esc로 여는 설정 창. 어느 화면 위에든 겹쳐 그려지고, 열려 있는 동안 입력을 모두 가져간다.
 * 되돌릴 수 없는 항목은 경고 문구와 [취소]/[확인] 확인창을 거쳐야 실행된다(기본 선택은 취소).
 * 코드 항목({@link Row#code})은 숫자를 입력받는 입력판을 띄우고, 제출 결과를 창 아래에 성공/오류로 보여 준다.
 * 수치 항목({@link Row#slider}: 음량)은 −/+ 버튼·막대 클릭·←→ 키로 바꾼다.
 */
final class SettingsOverlay implements Screen {
    /** 코드 입력 결과. ok면 성공(초록), 아니면 오류(빨강)로 표시한다. */
    record CodeResult(boolean ok, String message) {
        static CodeResult done(String message) {
            return new CodeResult(true, message);
        }

        static CodeResult error(String message) {
            return new CodeResult(false, message);
        }
    }

    /**
     * 한 줄. value가 있으면 값이 오른쪽에 표시되고, 실행하면 값이 바뀐다. confirm이 있으면 먼저 확인창을 띄우고,
     * code가 있으면 코드 입력판을 띄운다(제출하면 결과 메시지를 돌려받는다).
     */
    record Row(String label, Supplier<String> value, Runnable action, boolean danger, String confirm,
           Function<String, CodeResult> code, Slider slider, Swatch swatch) {
        static Row action(String label, Runnable action) {
            return new Row(label, null, action, false, null, null, null, null);
        }

        static Row option(String label, Supplier<String> value, Runnable action) {
            return new Row(label, value, action, false, null, null, null, null);
        }

        static Row danger(String label, String confirm, Runnable action) {
            return new Row(label, null, action, true, confirm, null, null, null);
        }

        /** 누르면 숫자 입력판이 열린다. Enter/확인으로 제출하고, 결과 메시지는 설정 창 아래에 남는다. */
        static Row code(String label, Function<String, CodeResult> onSubmit) {
            return new Row(label, null, null, false, null, onSubmit, null, null);
        }

        /** 누르면 −/+·막대로 음량을 조절하는 줄. */
        static Row slider(String label, int min, int max, int step, IntSupplier value, IntConsumer set) {
            return new Row(label, null, null, false, null, null, new Slider(min, max, step, value, set), null);
        }

        boolean isCode() {
            return code != null;
        }

        boolean isSlider() {
            return slider != null;
        }

                static Row swatches(String label, Swatch swatch) {
            return new Row(label, null, null, false, null, null, null, swatch);
        }

        boolean isSwatch() {
            return swatch != null;
        }
       
    }

    /**
     * 수치 조절 줄(음량). −/+ 버튼·막대 클릭·←→ 키로 값을 바꾼다. value는 표시할 현재 값, set은 새 값을 받는다.
     */
        record Slider(int min, int max, int step, IntSupplier value, IntConsumer set) {
        int clamped(int v) {
            return Math.max(min, Math.min(max, v));
        }

        /** 현재 값에서 delta만큼 옮긴다(범위를 벗어나면 멈춘다). */
        void change(int delta) {
            set.accept(clamped(value.getAsInt() + delta));
        }

        /** 막대에서 누른 위치(0.0~1.0)에 해당하는 값으로 정한다. */
        void setAt(double fraction) {
            double f = Math.max(0, Math.min(1, fraction));
            set.accept(clamped((int) Math.round(min + (max - min) * f)));
        }
    }

    /** 색 견본 줄. cleared = 클리어한 레벨 수, selected = 지금 쓰는 색 번호, choose = 색 선택. */
    record Swatch(List<PlayerColors.Entry> entries, IntSupplier cleared, IntSupplier selected, IntConsumer choose) {
    }


    /** 코드 자릿수. 입력판은 이 자릿수까지만 받는다. */
    static final int CODE_LENGTH = 6;

    /** 제목 줄 구분선처럼 쓰는 소제목. */
    private static final Row SEPARATOR = new Row(null, null, null, false, null, null, null, null);


    private final List<Row> rows;
    private final Runnable onClose;
    /** 항목이 실제로 실행될 때 울리는 소리(메뉴 클릭음). 없으면 조용하다. */
    private final Runnable onClick;
    private int selected;
    private final Rectangle[] boxes;
    // 수치 조절 줄의 −/+ 버튼과 막대 영역
    private final Rectangle[] sliderMinus;
    private final Rectangle[] sliderPlus;
    private final Rectangle[] sliderBar;
    /** 마지막으로 그린 목록 영역(스크롤 클립)과 위로 밀어 올린 픽셀. */
    private final Rectangle listRect = new Rectangle();
    private int scroll;
    // 확인창
    private Row pending;
    private int confirmSel;
    private final Rectangle[] confirmBoxes = {new Rectangle(), new Rectangle()};
    /** 상단 주요 항목(계속/초기화/레벨선택/메뉴)의 줄 높이·글자 배율. */
    private static final double TOP_SCALE = 1.5;
    private final int firstSeparator;
    private static final int SWATCH_H = 76;
    private final int swatchRow;
    private final Rectangle[] swatchBoxes;
    private int swatchCursor;

    // 코드 입력판
    private final int codeRow;
    private boolean typing;
    private final StringBuilder typed = new StringBuilder();
    private String status;
    private boolean statusOk;
    private final Rectangle[] codeBoxes = {new Rectangle(), new Rectangle()};

    SettingsOverlay(List<Row> rows, Runnable onClose) {
        this(rows, onClose, null);
    }

    SettingsOverlay(List<Row> rows, Runnable onClose, Runnable onClick) {
        this.rows = rows;
        this.onClose = onClose;
        this.onClick = onClick;
        this.boxes = new Rectangle[rows.size()];
        this.sliderMinus = new Rectangle[rows.size()];
        this.sliderPlus = new Rectangle[rows.size()];
        this.sliderBar = new Rectangle[rows.size()];
        for (int i = 0; i < boxes.length; i++) {
            boxes[i] = new Rectangle();
            sliderMinus[i] = new Rectangle();
            sliderPlus[i] = new Rectangle();
            sliderBar[i] = new Rectangle();
        }
        int found = -1;
        for (int i = 0; i < rows.size(); i++) {
            if (rows.get(i).isCode()) {
                found = i;
                break;
            }
        }
        codeRow = found;
        int sep = -1;
        for (int i = 0; i < rows.size(); i++) {
            if (rows.get(i) == SEPARATOR) {
                sep = i;
                break;
            }
        }
        firstSeparator = sep;

                int sw = -1;
        for (int i = 0; i < rows.size(); i++) {
            if (rows.get(i).isSwatch()) {
                sw = i;
                break;
            }
        }
        swatchRow = sw;
        int cnt = sw < 0 ? 0 : rows.get(sw).swatch().entries().size();
        swatchBoxes = new Rectangle[cnt];
        for (int k = 0; k < cnt; k++) swatchBoxes[k] = new Rectangle();
        if (sw >= 0) swatchCursor = rows.get(sw).swatch().selected().getAsInt();

        selected = firstSelectable(0, 1);
    }

    /** 구분선은 건너뛰고 고를 수 있는 행의 번호를 찾는다. */
    private int firstSelectable(int from, int step) {
        int n = rows.size();
        for (int k = 0; k < n; k++) {
            int i = Math.floorMod(from + k * step, n);
            if (rows.get(i) != SEPARATOR) return i;
        }
        return 0;
    }

    static Row separator() {
        return SEPARATOR;
    }

        /** 상단 주요 항목인가: 첫 구분선 위의 단순 동작 줄. 구분선이 없으면 단순 동작 줄 전부. */
    private boolean isPrimary(int i) {
        Row r = rows.get(i);
        if (r == SEPARATOR || r.isSlider() || r.isCode() || r.isSwatch() || r.value() != null) return false;
        return firstSeparator < 0 ? !r.danger() : i < firstSeparator;
    }


    /** 마지막으로 그린 i번째 행의 영역(테스트용). */
    Rectangle rowBox(int i) {
        return new Rectangle(boxes[i]);
    }

    /** 마지막으로 그린 확인창 버튼(0=취소, 1=확인)의 영역(테스트용). */
    Rectangle confirmBox(int i) {
        return new Rectangle(confirmBoxes[i]);
    }

    /** 마지막으로 그린 코드 입력판 버튼(0=취소, 1=확인)의 영역(테스트용). */
    Rectangle codeBox(int i) {
        return new Rectangle(codeBoxes[i]);
    }

    /** 마지막으로 그린 수치 조절 줄의 − 버튼 영역(테스트용). */
    Rectangle sliderMinusBox(int i) {
        return new Rectangle(sliderMinus[i]);
    }

    /** 마지막으로 그린 수치 조절 줄의 + 버튼 영역(테스트용). */
    Rectangle sliderPlusBox(int i) {
        return new Rectangle(sliderPlus[i]);
    }

    /** 마지막으로 그린 수치 조절 줄의 막대 영역(테스트용). */
    Rectangle sliderBarBox(int i) {
        return new Rectangle(sliderBar[i]);
    }

    boolean isConfirming() {
        return pending != null;
    }

    String confirmMessage() {
        return pending == null ? null : pending.confirm();
    }

    /** 코드 입력판이 열려 있는가(테스트용). */
    boolean isTypingCode() {
        return typing;
    }

    /** 지금까지 입력한 코드(테스트용). */
    String typedCode() {
        return typed.toString();
    }

    /** 마지막 코드 제출의 결과 메시지. 제출한 적이 없으면 null. */
    String statusMessage() {
        return status;
    }

    boolean statusOk() {
        return statusOk;
    }

    // ---------- 입력 ----------

    @Override
    public void keyPressed(KeyEvent e) {
        int k = e.getKeyCode();
        if (typing) {
            if (k == KeyEvent.VK_ESCAPE) {
                cancelTyping();
            } else if (k == KeyEvent.VK_ENTER) {
                submitCode();
            } else if (k == KeyEvent.VK_BACK_SPACE || k == KeyEvent.VK_DELETE) {
                if (typed.length() > 0) typed.deleteCharAt(typed.length() - 1);
            } else {
                int digit = digitOf(k);
                if (digit >= 0 && typed.length() < CODE_LENGTH) typed.append((char) ('0' + digit));
            }
            return;
        }
        if (pending != null) {
            switch (k) {
                case KeyEvent.VK_ESCAPE -> pending = null;
                case KeyEvent.VK_LEFT, KeyEvent.VK_RIGHT, KeyEvent.VK_TAB, KeyEvent.VK_A, KeyEvent.VK_D ->
                        confirmSel = 1 - confirmSel;
                case KeyEvent.VK_ENTER, KeyEvent.VK_SPACE -> answer(confirmSel == 1);
                default -> {
                }
            }
            return;
        }
        switch (k) {
            case KeyEvent.VK_ESCAPE -> onClose.run();
            case KeyEvent.VK_UP, KeyEvent.VK_W -> selected = firstSelectable(selected - 1, -1);
            case KeyEvent.VK_DOWN, KeyEvent.VK_S -> selected = firstSelectable(selected + 1, 1);
            case KeyEvent.VK_ENTER, KeyEvent.VK_SPACE -> activate(selected);
            case KeyEvent.VK_LEFT, KeyEvent.VK_RIGHT -> {
                Row r = rows.get(selected);
                if (r.isSlider()) adjust(r, k == KeyEvent.VK_RIGHT ? r.slider().step() : -r.slider().step());
                else if (r.isSwatch()) moveCursor(k == KeyEvent.VK_RIGHT ? 1 : -1);
                else if (r.value() != null) activate(selected);
            }
            case KeyEvent.VK_HOME, KeyEvent.VK_END -> {
                Row r = rows.get(selected);
                if (r.isSlider()) {
                    int before = r.slider().value().getAsInt();
                    r.slider().set().accept(k == KeyEvent.VK_HOME ? r.slider().min() : r.slider().max());
                    if (r.slider().value().getAsInt() != before) click();
                }
            }
            default -> {
            }
        }
    }

    /** 숫자 키(본판·숫자패드)면 0~9, 아니면 -1. */
    private static int digitOf(int keyCode) {
        if (keyCode >= KeyEvent.VK_0 && keyCode <= KeyEvent.VK_9) return keyCode - KeyEvent.VK_0;
        if (keyCode >= KeyEvent.VK_NUMPAD0 && keyCode <= KeyEvent.VK_NUMPAD9) return keyCode - KeyEvent.VK_NUMPAD0;
        return -1;
    }

        @Override
    public void mouseMoved(int x, int y) {
        if (typing) {
            if (codeBoxes[0].contains(x, y)) confirmSel = 0;
            else if (codeBoxes[1].contains(x, y)) confirmSel = 1;
            return;
        }
        if (pending != null) {
            for (int i = 0; i < 2; i++) if (confirmBoxes[i].contains(x, y)) confirmSel = i;
            return;
        }
        if (!listRect.contains(x, y)) return;   // 스크롤로 가려진 줄은 고르지 않는다
        for (int i = 0; i < boxes.length; i++) {
            if (rows.get(i) != SEPARATOR && boxes[i].contains(x, y)) selected = i;
        }
        for (int k = 0; k < swatchBoxes.length; k++) {
            if (swatchBoxes[k].contains(x, y)) swatchCursor = k;
        }
    }

    /** 작은 창에서 목록이 넘칠 때 오른쪽에 그리는 스크롤 막대. */
    private void paintScrollbar(Graphics2D g, int panelRight, int listTop, int listH, int content) {
        int x = panelRight - 10;
        g.setColor(Theme.shade(Theme.PANEL, 0.7));
        g.fillRoundRect(x, listTop, 5, listH, 4, 4);
        int thumb = Math.max(24, (int) Math.round(listH * (listH / (double) content)));
        int range = Math.max(1, content - listH);
        int y = listTop + (int) Math.round((listH - thumb) * (scroll / (double) range));
        g.setColor(Theme.ACCENT);
        g.fillRoundRect(x, y, 5, thumb, 4, 4);
    }

        @Override
    public void mouseClicked(int x, int y) {
        if (typing) {
            if (codeBoxes[0].contains(x, y)) cancelTyping();
            else if (codeBoxes[1].contains(x, y)) submitCode();
            return;
        }
        if (pending != null) {
            for (int i = 0; i < 2; i++) {
                if (confirmBoxes[i].contains(x, y)) {
                    confirmSel = i;
                    answer(i == 1);
                    return;
                }
            }
            return;
        }
        for (int i = 0; i < boxes.length; i++) {
            if (rows.get(i) != SEPARATOR && boxes[i].contains(x, y)) {
                if (!listRect.contains(x, y)) return;   // 스크롤로 가려진 줄은 누를 수 없다
                selected = i;
                Row r = rows.get(i);
                if (r.isSwatch()) {
                    for (int k = 0; k < swatchBoxes.length; k++) {
                        if (swatchBoxes[k].contains(x, y)) {
                            swatchCursor = k;
                            chooseCursor();
                        }
                    }
                    return;
                }
                if (r.isSlider()) {
                    Slider s = r.slider();
                    if (sliderMinus[i].contains(x, y)) adjust(r, -s.step());
                    else if (sliderPlus[i].contains(x, y)) adjust(r, s.step());
                    else if (sliderBar[i].contains(x, y)) {
                        int before = s.value().getAsInt();
                        s.setAt((x - sliderBar[i].x) / (double) sliderBar[i].width);
                        if (s.value().getAsInt() != before) click();
                    }
                    return;              // 줄 이름을 눌러도 음량은 그대로 둔다
                }
                activate(i);
                return;
            }
        }
    }

        private void moveCursor(int d) {
        if (swatchBoxes.length > 0) swatchCursor = Math.floorMod(swatchCursor + d, swatchBoxes.length);
    }

    /** 커서가 가리키는 색을 고른다. 잠긴 색은 무시한다. */
    private void chooseCursor() {
        if (swatchRow < 0) return;
        Swatch s = rows.get(swatchRow).swatch();
        if (s.cleared().getAsInt() < s.entries().get(swatchCursor).unlockAt()) return;
        if (s.selected().getAsInt() != swatchCursor) {
            s.choose().accept(swatchCursor);
            click();
        }
    }

    /** 색 견본 줄: 견본 칸들, 사용 중 표시(흰 테두리), 잠금(자물쇠), 아래 한 줄 안내. */
    private void paintSwatches(Graphics2D g, Row r, Rectangle b, boolean sel) {
        Swatch s = r.swatch();
        var list = s.entries();
        int cleared = s.cleared().getAsInt();
        int chosen = s.selected().getAsInt();
        int n = list.size();

        g.setFont(Theme.font(Font.BOLD, 15f));
        g.setColor(sel ? Color.WHITE : Theme.TEXT);
        g.drawString(r.label(), b.x + 16, b.y + 24);

        int gap = 10;
        int size = Math.min(34, (b.width - 32 - (n - 1) * gap) / n);
        int total = n * size + (n - 1) * gap;
        int x0 = b.x + (b.width - total) / 2, y0 = b.y + 32;
        for (int k = 0; k < n; k++) {
            var e = list.get(k);
            boolean locked = cleared < e.unlockAt();
            Rectangle sb = swatchBoxes[k];
            sb.setBounds(x0 + k * (size + gap), y0, size, size);
            g.setColor(locked ? Theme.PANEL_LOCK : e.color());
            g.fillRoundRect(sb.x, sb.y, size, size, 10, 10);
            if (k == chosen) {
                g.setColor(Color.WHITE);
                g.setStroke(new BasicStroke(3f));
                g.drawRoundRect(sb.x - 3, sb.y - 3, size + 6, size + 6, 14, 14);
            } else if (sel && k == swatchCursor) {
                g.setColor(Theme.ACCENT);
                g.setStroke(new BasicStroke(2f));
                g.drawRoundRect(sb.x - 3, sb.y - 3, size + 6, size + 6, 14, 14);
            } else {
                g.setColor(Theme.shade(Theme.PANEL, 1.4));
                g.setStroke(new BasicStroke(1f));
                g.drawRoundRect(sb.x, sb.y, size, size, 10, 10);
            }
            g.setStroke(new BasicStroke(1f));
            if (locked) {
                double cx = sb.x + size / 2.0, cy = sb.y + size / 2.0;
                g.setColor(Theme.TEXT_DIM);
                g.setStroke(new BasicStroke(2f));
                g.draw(new java.awt.geom.Arc2D.Double(cx - 5, cy - 11, 10, 10, 0, 180, java.awt.geom.Arc2D.OPEN));
                g.fill(new java.awt.geom.RoundRectangle2D.Double(cx - 8, cy - 5, 16, 12, 3, 3));
                g.setStroke(new BasicStroke(1f));
            }
        }
        // 안내 문구: 잠긴 색은 해금 조건만, 열린 색은 이름만 보여 준다
        int shown = sel ? swatchCursor : chosen;
        var e = list.get(shown);
        boolean lockedShown = cleared < e.unlockAt();
        g.setFont(Theme.font(Font.PLAIN, 13f));
        g.setColor(lockedShown ? Theme.TEXT_DIM : Theme.ACCENT);
        String msg = lockedShown ? e.unlockAt() + "레벨 클리어 시 해금"
                : e.name() + (shown == chosen ? " (사용 중)" : "");
        Gfx.centered(g, msg, b.x + b.width / 2, b.y + b.height - 10);
    }

    private void activate(int i) {
        Row r = rows.get(i);
        if (r == SEPARATOR) return;
        if (r.isSwatch()) {
            chooseCursor();
            return;
        }

        if (r.isSlider()) {
            adjust(r, r.slider().step());     // Enter/Space는 한 단계 올린다
            return;
        }
        if (r.isCode()) {
            typing = true;
            typed.setLength(0);
            confirmSel = 1;          // 기본 선택은 확인
            status = null;
            statusOk = false;
            click();
            return;
        }
        if (r.confirm() != null) {
            pending = r;
            confirmSel = 0; // 실수로 Enter를 눌러도 취소가 되게 한다
        } else {
            click();
            r.action().run();
        }
    }

    /** 수치를 옮기고, 값이 실제로 바뀌었으면 클릭음을 울린다. */
    private void adjust(Row r, int delta) {
        int before = r.slider().value().getAsInt();
        r.slider().change(delta);
        if (r.slider().value().getAsInt() != before) click();
    }

    /** 항목이 실행될 때 울리는 메뉴 클릭음. */
    private void click() {
        if (onClick != null) onClick.run();
    }

    private void answer(boolean yes) {
        Row r = pending;
        pending = null;
        if (yes && r != null) {
            click();
            r.action().run();
        }
    }

    /** 입력한 코드를 제출한다. 성공·실패 모두 설정 창 아래에 결과를 남기고 입력판은 닫는다. */
    private void submitCode() {
        CodeResult result = rows.get(codeRow).code().apply(typed.toString());
        typing = false;
        typed.setLength(0);
        status = result == null ? null : result.message();
        statusOk = result != null && result.ok();
    }

    private void cancelTyping() {
        typing = false;
        typed.setLength(0);
    }

    // ---------- 그리기 ----------

    @Override
    public void paint(Graphics2D g, int w, int h) {
        g.setColor(new Color(0, 0, 0, 170));
        g.fillRect(0, 0, w, h);

                int pw = Math.min(w - 20, 540);
        int n = rows.size();
        int head = 70, foot = status == null ? 36 : 64;
        int gap = n > 14 ? 6 : 8;
        int usable = Math.max(120, h - 20 - head - foot);
        // 상단 주요 항목은 TOP_SCALE배, 색 견본 줄은 SWATCH_H 고정, 나머지는 기존 방식
        int topCount = 0;
        for (int i = 0; i < n; i++) if (isPrimary(i)) topCount++;
        int swatchCount = swatchRow >= 0 ? 1 : 0;
        double weight = (n - topCount - swatchCount) + topCount * TOP_SCALE;
        int rowH = (int) Math.max(22, Math.min(46,
                (usable - (n - 1) * gap - swatchCount * SWATCH_H) / weight));
        int topH = (int) Math.min(60, Math.round(rowH * TOP_SCALE));
        int[] hs = new int[n];
        int[] tops = new int[n];
        int content = 0;
        for (int i = 0; i < n; i++) {
            hs[i] = isPrimary(i) ? topH : i == swatchRow ? SWATCH_H : rowH;
            tops[i] = content;
            content += hs[i] + (i < n - 1 ? gap : 0);
        }
        int ph = Math.min(h - 20, head + content + foot);
        int px = (w - pw) / 2, py = Math.max(10, (h - ph) / 2);
        int listH = Math.max(1, ph - head - foot);
        int maxScroll = Math.max(0, content - listH);
        int selTop = tops[selected];
        if (selTop - scroll < 0) scroll = selTop;
        if (selTop + hs[selected] - scroll > listH) scroll = selTop + hs[selected] - listH;
        scroll = Math.max(0, Math.min(maxScroll, scroll));
        listRect.setBounds(px + 8, py + head, pw - 16, listH);

        g.setColor(Theme.PANEL);
        g.fillRoundRect(px, py, pw, ph, 24, 24);
        g.setColor(Theme.ACCENT);
        g.drawRoundRect(px, py, pw, ph, 24, 24);
        g.setColor(Theme.TEXT);
        g.setFont(Theme.font(Font.BOLD, 30f));
        Gfx.centered(g, "설정", w / 2, py + 46);

        var clip = g.getClip();
        g.clipRect(listRect.x, listRect.y, listRect.width, listRect.height);
        int y = listRect.y - scroll;
        for (int i = 0; i < n; i++) {
            Row r = rows.get(i);
            Rectangle b = boxes[i];
            int rh = hs[i];
            if (r == SEPARATOR) {
                b.setBounds(0, 0, 0, 0);
                g.setColor(Theme.shade(Theme.PANEL, 1.6));
                g.drawLine(px + 24, y + rh / 2, px + pw - 24, y + rh / 2);
                y += rh + gap;
                continue;
            }
            boolean primary = isPrimary(i);
            b.setBounds(px + 24, y, pw - 48, rh);
            boolean sel = i == selected && pending == null && !typing;
            g.setColor(sel ? Theme.PANEL_SEL : Theme.shade(Theme.PANEL, 0.8));
            g.fillRoundRect(b.x, b.y, b.width, b.height, 14, 14);
            if (sel) {
                g.setColor(Theme.ACCENT);
                g.drawRoundRect(b.x, b.y, b.width, b.height, 14, 14);
            }
            // 색 견본 줄은 전용 메서드로 그리고 다음 줄로 넘어간다
            if (r.isSwatch()) {
                paintSwatches(g, r, b, sel);
                y += rh + gap;
                continue;
            }
            g.setFont(Theme.font(Font.BOLD, primary ? Math.max(20f, rh * 0.5f) : Math.max(13f, rh * 0.42f)));
            FontMetrics fm = g.getFontMetrics();
            int base = b.y + (rh + fm.getAscent() - fm.getDescent()) / 2;
            g.setColor(r.danger() ? Theme.BLOCKED : (sel ? Color.WHITE : Theme.TEXT));
            g.drawString(r.label(), b.x + (primary ? 20 : 16), base);
            if (r.value() != null) {
                String v = "◀ " + r.value().get() + " ▶";
                g.setColor(Theme.ACCENT);
                g.drawString(v, b.x + b.width - 16 - fm.stringWidth(v), base);
            } else if (r.isSlider()) {
                paintSlider(g, r, b, i, sel);
            } else if (r.isCode() && i == codeRow) {
                g.setColor(Theme.TEXT_DIM);
                String v = "Enter";
                g.drawString(v, b.x + b.width - 16 - fm.stringWidth(v), base);
            }
            y += rh + gap;
        }
        g.setClip(clip);

        g.setClip(clip);
        if (maxScroll > 0) paintScrollbar(g, px + pw, py + head, listH, content);
        if (status != null) {
            g.setFont(Theme.font(Font.BOLD, 14f));
            g.setColor(statusOk ? Theme.GOOD : Theme.BLOCKED);
            Gfx.centered(g, status, w / 2, py + ph - 38);
        }
        g.setColor(Theme.TEXT_DIM);
        g.setFont(Theme.font(Font.PLAIN, 13f));
        Gfx.centered(g, "↑↓ 선택   Enter/클릭 실행   ←→ 음량   Esc 닫기", w / 2, py + ph - 14);

        if (pending != null) paintConfirm(g, w, h);
        if (typing) paintCodeEntry(g, w, h);
    }

    /** 음량 줄: − 버튼, 채워지는 막대와 백분율, + 버튼을 오른쪽에 붙인다. */
    private void paintSlider(Graphics2D g, Row r, Rectangle b, int i, boolean sel) {
        Slider s = r.slider();
        int v = s.value().getAsInt();
        int box = Math.min(24, Math.max(16, b.height - 6));
        int gap = 6, barW = 104, pctW = 44;
        int right = b.x + b.width - 10;
        int cy = b.y + b.height / 2;
        sliderPlus[i].setBounds(right - box, cy - box / 2, box, box);
        Rectangle pct = new Rectangle(sliderPlus[i].x - gap - pctW, b.y, pctW, b.height);
        sliderBar[i].setBounds(pct.x - gap - barW, cy - 6, barW, 12);
        sliderMinus[i].setBounds(sliderBar[i].x - gap - box, cy - box / 2, box, box);

        g.setFont(Theme.font(Font.BOLD, Math.max(11f, box * 0.72f)));
        String[] marks = {"−", "+"};
        for (int k = 0; k < 2; k++) {
            Rectangle bb = k == 0 ? sliderMinus[i] : sliderPlus[i];
            g.setColor(Theme.shade(Theme.PANEL, sel ? 1.15 : 0.95));
            g.fillRoundRect(bb.x, bb.y, bb.width, bb.height, 7, 7);
            g.setColor(Theme.ACCENT);
            g.drawRoundRect(bb.x, bb.y, bb.width, bb.height, 7, 7);
            g.setColor(Color.WHITE);
            Gfx.centered(g, marks[k], bb.x + bb.width / 2, bb.y + bb.height / 2 + 4);
        }
        // 막대: 전체 트랙 위에 현재 음량만큼 채운다
        Rectangle bar = sliderBar[i];
        g.setColor(Theme.shade(Theme.PANEL, 0.65));
        g.fillRoundRect(bar.x, bar.y, bar.width, bar.height, 6, 6);
        int fill = (int) Math.round(bar.width * (v / 100.0));
        if (fill > 0) {
            g.setColor(Theme.ACCENT);
            g.fillRoundRect(bar.x, bar.y, Math.max(4, fill), bar.height, 6, 6);
        }
        g.setColor(Theme.shade(Theme.PANEL, 1.4));
        g.drawRoundRect(bar.x, bar.y, bar.width, bar.height, 6, 6);

        String pctText = v + "%";
        g.setFont(Theme.font(Font.BOLD, Math.max(11f, b.height * 0.34f)));
        g.setColor(v > 0 ? Theme.ACCENT : Theme.TEXT_DIM);
        FontMetrics fm = g.getFontMetrics();
        g.drawString(pctText, pct.x + pct.width - fm.stringWidth(pctText),
                b.y + (b.height + fm.getAscent() - fm.getDescent()) / 2);
    }

    private void paintConfirm(Graphics2D g, int w, int h) {
        g.setColor(new Color(0, 0, 0, 120));
        g.fillRect(0, 0, w, h);
        int pw = Math.min(w - 20, 460), ph = 230;
        int px = (w - pw) / 2, py = Math.max(10, (h - ph) / 2);
        g.setColor(Theme.PANEL);
        g.fillRoundRect(px, py, pw, ph, 22, 22);
        g.setColor(Theme.BLOCKED);
        g.setStroke(new BasicStroke(2f));
        g.drawRoundRect(px, py, pw, ph, 22, 22);
        g.setStroke(new BasicStroke(1f));

        g.setColor(Theme.BLOCKED);
        g.setFont(Theme.font(Font.BOLD, 24f));
        Gfx.centered(g, "⚠ 경고", w / 2, py + 44);
        g.setColor(Theme.TEXT);
        g.setFont(Theme.font(Font.PLAIN, 15f));
        int ly = py + 82;
        for (String line : pending.confirm().split("\n")) {
            Gfx.centered(g, line, w / 2, ly);
            ly += 24;
        }
        String[] names = {"취소", "확인"};
        int bw = 140, bh = 42, by = py + ph - bh - 22;
        for (int i = 0; i < 2; i++) {
            int bx = w / 2 + (i == 0 ? -bw - 12 : 12);
            confirmBoxes[i].setBounds(bx, by, bw, bh);
            boolean sel = i == confirmSel;
            Color base = i == 1 ? Theme.BLOCKED : Theme.PANEL_SEL;
            g.setColor(sel ? base : Theme.shade(base, 0.6));
            g.fillRoundRect(bx, by, bw, bh, 14, 14);
            if (sel) {
                g.setColor(Color.WHITE);
                g.drawRoundRect(bx, by, bw, bh, 14, 14);
            }
            g.setColor(Color.WHITE);
            g.setFont(Theme.font(Font.BOLD, 17f));
            Gfx.centered(g, names[i], bx + bw / 2, by + bh / 2 + 6);
        }
    }

    /** 숫자 입력판: 자릿수만큼 칸을 그려 지금까지 입력한 숫자를 보여 준다. */
    private void paintCodeEntry(Graphics2D g, int w, int h) {
        g.setColor(new Color(0, 0, 0, 140));
        g.fillRect(0, 0, w, h);
        int pw = Math.min(w - 20, 460), ph = 264;
        int px = (w - pw) / 2, py = Math.max(10, (h - ph) / 2);
        g.setColor(Theme.PANEL);
        g.fillRoundRect(px, py, pw, ph, 22, 22);
        g.setColor(Theme.ACCENT);
        g.setStroke(new BasicStroke(2f));
        g.drawRoundRect(px, py, pw, ph, 22, 22);
        g.setStroke(new BasicStroke(1f));

        g.setColor(Theme.TEXT);
        g.setFont(Theme.font(Font.BOLD, 24f));
        Gfx.centered(g, "테스트 코드", w / 2, py + 44);
        g.setColor(Theme.TEXT_DIM);
        g.setFont(Theme.font(Font.PLAIN, 14f));
        Gfx.centered(g, "숫자 " + CODE_LENGTH + "자리를 입력하고 Enter로 확인하세요 (Esc 취소)", w / 2, py + 70);

        int iw = pw - 80, ih = 58, ix = px + 40, iy = py + 88;
        g.setColor(Theme.shade(Theme.PANEL, 0.7));
        g.fillRoundRect(ix, iy, iw, ih, 16, 16);
        g.setColor(Theme.ACCENT);
        g.drawRoundRect(ix, iy, iw, ih, 16, 16);
        g.setFont(Theme.font(Font.BOLD, 28f));
        FontMetrics fm = g.getFontMetrics();
        double slot = (iw - 40) / (double) CODE_LENGTH;
        for (int i = 0; i < CODE_LENGTH; i++) {
            String s = i < typed.length() ? String.valueOf(typed.charAt(i)) : "·";
            int cx = (int) (ix + 20 + slot * (i + 0.5));
            g.setColor(i < typed.length() ? Theme.TEXT : Theme.TEXT_DIM);
            Gfx.centered(g, s, cx, iy + ih / 2 + fm.getAscent() / 2 - 2);
        }

        String[] names = {"취소", "확인"};
        int bw = 130, bh = 42, by = py + ph - bh - 22;
        for (int i = 0; i < 2; i++) {
            int bx = w / 2 + (i == 0 ? -bw - 10 : 10);
            codeBoxes[i].setBounds(bx, by, bw, bh);
            boolean sel = i == confirmSel;
            Color base = Theme.PANEL_SEL;
            g.setColor(sel ? base : Theme.shade(base, 0.6));
            g.fillRoundRect(bx, by, bw, bh, 14, 14);
            if (sel) {
                g.setColor(i == 1 ? Theme.ACCENT : Color.WHITE);
                g.drawRoundRect(bx, by, bw, bh, 14, 14);
            }
            g.setColor(Color.WHITE);
            g.setFont(Theme.font(Font.BOLD, 17f));
            Gfx.centered(g, names[i], bx + bw / 2, by + bh / 2 + 6);
        }
    }
}
