package ui;

import model.Chicken;
import model.ChickenConfig;
import model.ChickenState;
import monitor.FeederMonitor;

import javax.swing.BorderFactory;
import javax.swing.DefaultListCellRenderer;
import javax.swing.JButton;
import javax.swing.JComboBox;
import javax.swing.JComponent;
import javax.swing.JFrame;
import javax.swing.JLabel;
import javax.swing.JList;
import javax.swing.JPanel;
import javax.swing.JProgressBar;
import javax.swing.JScrollPane;
import javax.swing.JTextArea;
import javax.swing.SwingUtilities;
import javax.swing.border.EmptyBorder;
import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Component;
import java.awt.Cursor;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.Font;
import java.awt.FontMetrics;
import java.awt.GradientPaint;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.GraphicsEnvironment;
import java.awt.GridLayout;
import java.awt.Rectangle;
import java.awt.RenderingHints;
import java.awt.event.WindowAdapter;
import java.awt.event.WindowEvent;
import java.util.Arrays;
import java.util.List;

/**
 * Ana simülasyon penceresi.
 * <ul>
 *   <li>Üst kontrol paneli: senaryo seçici, Başlat / Sıfırla / Grafik butonları</li>
 *   <li>Canlı göstergeler: süre (00 / 90 sn), yemlik doluluğu (X / 3), hayatta / ölü, kovulma</li>
 *   <li>10 tavuk kartı (2 x 5 ızgara)</li>
 *   <li>Alt bölüm: yemlik slotları + EDF kuyruğu, olay günlüğü, simülasyon özeti</li>
 * </ul>
 * Arayüz, EDT üzerinde çalışan bir {@link javax.swing.Timer} ile monitorden alınan
 * anlık görüntülerle yenilenir; simülasyon thread'leri Swing bileşenlerine asla
 * doğrudan dokunmaz.
 */
public class SimulationFrame extends JFrame {

    private static final int REFRESH_MS = 100;

    private final JComboBox<ChickenConfig.Scenario> scenarioCombo = new JComboBox<>(ChickenConfig.Scenario.values());
    private final ModernButton startButton = new ModernButton("Başlat", Theme.SUCCESS);
    private final ModernButton resetButton = new ModernButton("Sıfırla", Theme.CRITICAL);
    private final ModernButton chartButton = new ModernButton("Grafiği Göster", Theme.PRIMARY);

    private final StatTile timeTile = new StatTile("SİMÜLASYON SÜRESİ", Theme.PRIMARY);
    private final StatTile feederTile = new StatTile("YEMLİK DOLULUĞU", Theme.EATING);
    private final StatTile aliveTile = new StatTile("HAYATTA", Theme.SUCCESS);
    private final StatTile deadTile = new StatTile("ÖLÜ", Theme.DEAD);
    private final StatTile preemptTile = new StatTile("KOVULMA (PREEMPTION)", Theme.HUNGRY);
    private final JProgressBar timeBar = new JProgressBar(0, FeederMonitor.SIMULATION_SECONDS);

    private final JPanel chickenGrid = new JPanel(new GridLayout(2, 5, 12, 12));
    private ChickenPanel[] chickenPanels = new ChickenPanel[0];
    private final SlotChip[] slotChips = new SlotChip[FeederMonitor.CAPACITY];
    private final JTextArea queueArea = createTextArea();
    private final JTextArea logArea = createTextArea();
    private final JTextArea summaryArea = createTextArea();

    private final javax.swing.Timer refreshTimer = new javax.swing.Timer(REFRESH_MS, e -> refreshView());

    private FeederMonitor monitor;
    private FeederMonitor.Result lastResult;
    private SaturationChartFrame chartFrame;
    private String lastQueueText = "";

    public SimulationFrame() {
        super("Kesintili EDF Çizelgelemeli Tavuk Çiftliği Simülasyonu");
        setDefaultCloseOperation(JFrame.EXIT_ON_CLOSE);

        JPanel root = new JPanel(new BorderLayout(0, 12));
        root.setBackground(Theme.BG);
        root.setBorder(new EmptyBorder(14, 14, 14, 14));

        JPanel north = new JPanel(new BorderLayout(0, 12));
        north.setOpaque(false);
        north.add(buildHeader(), BorderLayout.NORTH);
        north.add(buildStatsRow(), BorderLayout.CENTER);
        root.add(north, BorderLayout.NORTH);

        chickenGrid.setOpaque(false);
        root.add(chickenGrid, BorderLayout.CENTER);
        root.add(buildBottom(), BorderLayout.SOUTH);
        setContentPane(root);

        startButton.addActionListener(e -> startSimulation());
        resetButton.addActionListener(e -> resetSimulation());
        chartButton.addActionListener(e -> showChart());
        scenarioCombo.addActionListener(e -> {
            if (monitor == null || !monitor.isRunning()) {
                resetSimulation();
            }
        });
        addWindowListener(new WindowAdapter() {
            @Override
            public void windowClosing(WindowEvent e) {
                if (monitor != null) {
                    monitor.stop();
                }
            }
        });

        resetSimulation();
        refreshTimer.start();

        Rectangle screen = GraphicsEnvironment.getLocalGraphicsEnvironment().getMaximumWindowBounds();
        setSize(Math.min(1500, screen.width), Math.min(980, screen.height));
        setMinimumSize(new Dimension(1100, 760));
        setLocationRelativeTo(null);
    }

    // =====================================================================
    //  Arayüz kurulumu
    // =====================================================================

    private JComponent buildHeader() {
        GradientPanel header = new GradientPanel();
        header.setLayout(new BorderLayout(16, 0));
        header.setBorder(new EmptyBorder(14, 20, 14, 20));

        JPanel titles = new JPanel(new GridLayout(2, 1, 0, 2));
        titles.setOpaque(false);
        JLabel title = new JLabel("Kesintili EDF Tavuk Çiftliği");
        title.setFont(Theme.font(Font.BOLD, 22f));
        title.setForeground(Color.WHITE);
        JLabel subtitle = new JLabel("10 tavuk thread'i  •  3 kişilik yemlik  •  90 sn  •  "
                + "Earliest Deadline First (preemptive)");
        subtitle.setFont(Theme.font(Font.PLAIN, 13f));
        subtitle.setForeground(new Color(0xCBD5E1));
        titles.add(title);
        titles.add(subtitle);
        header.add(titles, BorderLayout.WEST);

        JPanel controls = new JPanel(new FlowLayout(FlowLayout.RIGHT, 10, 6));
        controls.setOpaque(false);
        JLabel scenarioLabel = new JLabel("Senaryo:");
        scenarioLabel.setForeground(new Color(0xE2E8F0));
        scenarioLabel.setFont(Theme.font(Font.BOLD, 13f));
        scenarioCombo.setFont(Theme.font(Font.PLAIN, 13f));
        scenarioCombo.setBackground(Color.WHITE);
        scenarioCombo.setFocusable(false);
        scenarioCombo.setPreferredSize(new Dimension(390, 34));
        scenarioCombo.setRenderer(new DefaultListCellRenderer() {
            @Override
            public Component getListCellRendererComponent(JList<?> list, Object value, int index,
                                                          boolean isSelected, boolean cellHasFocus) {
                JLabel l = (JLabel) super.getListCellRendererComponent(list, value, index, isSelected, cellHasFocus);
                l.setBorder(new EmptyBorder(4, 8, 4, 8));
                return l;
            }
        });
        controls.add(scenarioLabel);
        controls.add(scenarioCombo);
        controls.add(startButton);
        controls.add(resetButton);
        controls.add(chartButton);
        header.add(controls, BorderLayout.EAST);
        return header;
    }

    private JComponent buildStatsRow() {
        JPanel row = new JPanel(new GridLayout(1, 5, 12, 0));
        row.setOpaque(false);
        timeBar.setUI(new ChickenPanel.ModernProgressBarUI());
        timeBar.setForeground(Theme.PRIMARY);
        timeBar.setStringPainted(false);
        timeBar.setOpaque(false);
        timeBar.setPreferredSize(new Dimension(100, 6));
        timeTile.setFooter(timeBar);
        row.add(timeTile);
        row.add(feederTile);
        row.add(aliveTile);
        row.add(deadTile);
        row.add(preemptTile);
        return row;
    }

    private JComponent buildBottom() {
        JPanel bottom = new JPanel(new GridLayout(1, 3, 12, 0));
        bottom.setOpaque(false);
        bottom.setPreferredSize(new Dimension(100, 215));

        // Yemlik slotları + EDF kuyruğu
        Card feederCard = new Card(new BorderLayout(0, 8));
        feederCard.add(sectionTitle("Yemlik & EDF Bekleme Kuyruğu"), BorderLayout.NORTH);
        JPanel feederContent = new JPanel(new BorderLayout(0, 8));
        feederContent.setOpaque(false);
        JPanel slots = new JPanel(new GridLayout(1, FeederMonitor.CAPACITY, 8, 0));
        slots.setOpaque(false);
        for (int i = 0; i < slotChips.length; i++) {
            slotChips[i] = new SlotChip();
            slots.add(slotChips[i]);
        }
        feederContent.add(slots, BorderLayout.NORTH);
        feederContent.add(scroll(queueArea), BorderLayout.CENTER);
        feederCard.add(feederContent, BorderLayout.CENTER);

        // Olay günlüğü
        Card logCard = new Card(new BorderLayout(0, 8));
        logCard.add(sectionTitle("Olay Günlüğü"), BorderLayout.NORTH);
        logCard.add(scroll(logArea), BorderLayout.CENTER);

        // Özet
        Card summaryCard = new Card(new BorderLayout(0, 8));
        summaryCard.add(sectionTitle("Simülasyon Özeti / Rapor"), BorderLayout.NORTH);
        summaryCard.add(scroll(summaryArea), BorderLayout.CENTER);

        bottom.add(feederCard);
        bottom.add(logCard);
        bottom.add(summaryCard);
        return bottom;
    }

    private static JLabel sectionTitle(String text) {
        JLabel l = new JLabel(text);
        l.setFont(Theme.font(Font.BOLD, 14f));
        l.setForeground(Theme.TEXT);
        return l;
    }

    private static JTextArea createTextArea() {
        JTextArea area = new JTextArea();
        area.setEditable(false);
        area.setLineWrap(true);
        area.setWrapStyleWord(true);
        area.setFont(Theme.monoFont(12f));
        area.setForeground(Theme.TEXT);
        area.setBackground(new Color(0xF8FAFC));
        area.setBorder(new EmptyBorder(6, 8, 6, 8));
        return area;
    }

    private static JScrollPane scroll(JComponent c) {
        JScrollPane sp = new JScrollPane(c);
        sp.setBorder(BorderFactory.createLineBorder(Theme.BORDER));
        sp.getVerticalScrollBar().setUnitIncrement(14);
        return sp;
    }

    // =====================================================================
    //  Kontrol akışı
    // =====================================================================

    /** Seçili senaryo için yeni (henüz başlatılmamış) bir simülasyon hazırlar. */
    private void resetSimulation() {
        if (monitor != null) {
            monitor.stop();
        }
        ChickenConfig.Scenario scenario = (ChickenConfig.Scenario) scenarioCombo.getSelectedItem();
        monitor = new FeederMonitor(scenario);
        lastResult = null;

        List<ChickenConfig> configs = scenario.createConfigs();
        chickenGrid.removeAll();
        chickenPanels = new ChickenPanel[configs.size()];
        for (int i = 0; i < configs.size(); i++) {
            chickenPanels[i] = new ChickenPanel(configs.get(i));
            chickenGrid.add(chickenPanels[i]);
        }
        chickenGrid.revalidate();
        chickenGrid.repaint();

        logArea.setText("");
        lastQueueText = null;
        summaryArea.setText(introText(scenario));
        summaryArea.setCaretPosition(0);
        startButton.setText("Başlat");
        startButton.setEnabled(true);
        scenarioCombo.setEnabled(true);
        chartButton.setEnabled(false);
        refreshView();
    }

    private void startSimulation() {
        if (monitor == null || monitor.isStarted()) {
            resetSimulation();
        }
        FeederMonitor m = monitor;
        // Bitiş bildirimi saat thread'inden gelir; EDT'ye aktarılır.
        m.setFinishListener(result -> SwingUtilities.invokeLater(() -> onSimulationFinished(m, result)));
        m.start();
        startButton.setEnabled(false);
        scenarioCombo.setEnabled(false);
        chartButton.setEnabled(false);
        summaryArea.setText("Simülasyon çalışıyor...\n\n" + introText(m.getScenario()));
        summaryArea.setCaretPosition(0);
    }

    private void onSimulationFinished(FeederMonitor m, FeederMonitor.Result result) {
        if (m != monitor) {
            return; // bu arada sıfırlanmış eski bir simülasyon
        }
        lastResult = result;
        refreshView();
        summaryArea.setText(result.report());
        summaryArea.setCaretPosition(0);
        startButton.setText("Yeniden Başlat");
        startButton.setEnabled(true);
        scenarioCombo.setEnabled(true);
        chartButton.setEnabled(true);
        showChart();
    }

    private void showChart() {
        if (lastResult == null) {
            return;
        }
        if (chartFrame != null) {
            chartFrame.dispose();
        }
        chartFrame = new SaturationChartFrame(lastResult);
        chartFrame.setLocationRelativeTo(this);
        chartFrame.setVisible(true);
    }

    private static String introText(ChickenConfig.Scenario scenario) {
        StringBuilder sb = new StringBuilder();
        sb.append(scenario.getTitle()).append("\n\n");
        for (ChickenConfig c : scenario.createConfigs()) {
            sb.append(String.format("  %-9s C=%2d  T=%2d  S=%2d%n", c.getName(),
                    c.getEatTime(), c.getFullTime(), c.getStarveTime()));
        }
        sb.append("\nKurallar:\n");
        sb.append("• Yemlik aynı anda en fazla ").append(FeederMonitor.CAPACITY).append(" tavuk alır.\n");
        sb.append("• EDF: mutlak deadline'ı en yakın aç tavuk önce yer.\n");
        sb.append("• Kesinti: yemlik doluyken daha acil bir tavuk gelirse, deadline'ı en uzak ");
        sb.append("olan yiyen tavuk kovulur ve yediği süre oranında kısmi tokluk kazanır.\n");
        sb.append("• S süresi dolan tavuk ölür; simülasyon ").append(FeederMonitor.SIMULATION_SECONDS)
                .append(" sn'ye kadar devam eder.\n");
        return sb.toString();
    }

    // =====================================================================
    //  Periyodik yenileme (EDT)
    // =====================================================================

    private void refreshView() {
        if (monitor == null) {
            return;
        }
        FeederMonitor.Status st = monitor.status();
        List<Chicken.Snapshot> snaps = st.chickens();
        for (int i = 0; i < chickenPanels.length && i < snaps.size(); i++) {
            chickenPanels[i].update(snaps.get(i));
        }

        int alive = st.aliveCount();
        timeTile.setValue(String.format("%02d / %d sn", st.second(), FeederMonitor.SIMULATION_SECONDS));
        timeTile.setSub(st.finished() ? "Tamamlandı" : st.running() ? "Çalışıyor" : "Hazır");
        timeBar.setValue(st.second());
        feederTile.setValue(st.eatingIds().size() + " / " + FeederMonitor.CAPACITY);
        feederTile.setSub("Bekleyen: " + st.queueIds().size());
        aliveTile.setValue(alive + " / " + snaps.size());
        aliveTile.setSub("Hayatta kalan tavuk");
        deadTile.setValue(String.valueOf(snaps.size() - alive));
        deadTile.setSub("Deadline kaçıran");
        deadTile.setAccent(snaps.size() - alive > 0 ? Theme.CRITICAL : Theme.DEAD);
        preemptTile.setValue(String.valueOf(st.totalPreemptions()));
        preemptTile.setSub("Toplam kesinti");

        // Yemlik slotları
        for (int i = 0; i < slotChips.length; i++) {
            if (i < st.eatingIds().size()) {
                Chicken.Snapshot s = snaps.get(st.eatingIds().get(i));
                slotChips[i].setSlot(s.config().getName(),
                        s.eatenSeconds() + "/" + s.config().getEatTime() + " sn", true);
            } else {
                slotChips[i].setSlot("Boş", "slot " + (i + 1), false);
            }
        }

        // EDF kuyruğu (yalnızca değiştiğinde yeniden yazılır)
        StringBuilder q = new StringBuilder();
        if (st.queueIds().isEmpty()) {
            q.append("Kuyruk boş - bekleyen aç tavuk yok.");
        } else {
            int order = 1;
            for (int id : st.queueIds()) {
                Chicken.Snapshot s = snaps.get(id);
                q.append(String.format("%d) %-9s kalan S: %2d sn  (deadline t=%d)%n", order++,
                        s.config().getName(), s.remainingS(), s.deadlineSecond()));
            }
        }
        String queueText = q.toString();
        if (!queueText.equals(lastQueueText)) {
            queueArea.setText(queueText);
            queueArea.setCaretPosition(0);
            lastQueueText = queueText;
        }

        // Olay günlüğü
        List<String> events = monitor.drainEvents();
        if (!events.isEmpty()) {
            StringBuilder sb = new StringBuilder();
            for (String e : events) {
                sb.append(e).append('\n');
            }
            logArea.append(sb.toString());
            logArea.setCaretPosition(logArea.getDocument().getLength());
        }
    }

    // =====================================================================
    //  Tema ve yeniden kullanılabilir bileşenler
    // =====================================================================

    /** Uygulama genelindeki renk paleti ve yazı tipleri. */
    static final class Theme {
        static final Color BG = new Color(0xEEF2F7);
        static final Color CARD = Color.WHITE;
        static final Color BORDER = new Color(0xE2E8F0);
        static final Color TEXT = new Color(0x0F172A);
        static final Color MUTED = new Color(0x64748B);
        static final Color PRIMARY = new Color(0x2563EB);
        static final Color SUCCESS = new Color(0x16A34A);
        static final Color AMBER = new Color(0xF59E0B);

        static final Color FULL = new Color(0x2563EB);
        static final Color FULL_BG = new Color(0xEFF6FF);
        static final Color EATING = new Color(0x16A34A);
        static final Color EATING_BG = new Color(0xECFDF3);
        static final Color HUNGRY = new Color(0xEA580C);
        static final Color HUNGRY_BG = new Color(0xFFF4E8);
        static final Color CRITICAL = new Color(0xDC2626);
        static final Color CRITICAL_BG = new Color(0xFEE2E2);
        static final Color DEAD = new Color(0x475569);
        static final Color DEAD_BG = new Color(0xD5DCE5);
        static final Color DEAD_BAR = new Color(0x94A3B8);

        private static final String FONT_FAMILY = pickFamily("Segoe UI", "Inter", "Helvetica Neue", "Arial");
        private static final String MONO_FAMILY = pickFamily("Consolas", "JetBrains Mono", "Menlo", "Monospaced");

        private Theme() {
        }

        private static String pickFamily(String... candidates) {
            try {
                List<String> available = Arrays.asList(
                        GraphicsEnvironment.getLocalGraphicsEnvironment().getAvailableFontFamilyNames());
                for (String c : candidates) {
                    if (available.contains(c)) {
                        return c;
                    }
                }
            } catch (Exception ignored) {
                // yazı tipi listesi alınamazsa varsayılana düş
            }
            return Font.SANS_SERIF;
        }

        static Font font(int style, float size) {
            return new Font(FONT_FAMILY, style, Math.round(size)).deriveFont(size);
        }

        static Font monoFont(float size) {
            return new Font(MONO_FAMILY, Font.PLAIN, Math.round(size)).deriveFont(size);
        }

        static Color stateColor(ChickenState s, boolean critical) {
            return switch (s) {
                case FULL -> FULL;
                case EATING -> EATING;
                case HUNGRY -> critical ? CRITICAL : HUNGRY;
                case DEAD -> DEAD;
            };
        }

        static Color stateBackground(ChickenState s, boolean critical) {
            return switch (s) {
                case FULL -> FULL_BG;
                case EATING -> EATING_BG;
                case HUNGRY -> critical ? CRITICAL_BG : HUNGRY_BG;
                case DEAD -> DEAD_BG;
            };
        }

        static void enableQuality(Graphics2D g2) {
            g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            g2.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
            g2.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY);
            g2.setRenderingHint(RenderingHints.KEY_STROKE_CONTROL, RenderingHints.VALUE_STROKE_PURE);
            g2.setRenderingHint(RenderingHints.KEY_FRACTIONALMETRICS, RenderingHints.VALUE_FRACTIONALMETRICS_ON);
        }
    }

    /** Beyaz, yuvarlatılmış ve gölgeli kart paneli. */
    static class Card extends JPanel {
        private static final int ARC = 18;

        Card(java.awt.LayoutManager layout) {
            super(layout);
            setOpaque(false);
            setBorder(new EmptyBorder(12, 14, 15, 17));
        }

        @Override
        protected void paintComponent(Graphics g) {
            Graphics2D g2 = (Graphics2D) g.create();
            Theme.enableQuality(g2);
            int w = getWidth() - 3;
            int h = getHeight() - 3;
            g2.setColor(new Color(15, 23, 42, 18));
            g2.fillRoundRect(2, 3, w, h, ARC, ARC);
            g2.setColor(Theme.CARD);
            g2.fillRoundRect(0, 0, w, h, ARC, ARC);
            g2.setColor(Theme.BORDER);
            g2.drawRoundRect(0, 0, w - 1, h - 1, ARC, ARC);
            g2.dispose();
        }
    }

    /** Koyu degrade başlık bandı. */
    static final class GradientPanel extends JPanel {
        GradientPanel() {
            setOpaque(false);
        }

        @Override
        protected void paintComponent(Graphics g) {
            Graphics2D g2 = (Graphics2D) g.create();
            Theme.enableQuality(g2);
            g2.setPaint(new GradientPaint(0, 0, new Color(0x0F172A), getWidth(), getHeight(), new Color(0x1E40AF)));
            g2.fillRoundRect(0, 0, getWidth(), getHeight(), 20, 20);
            g2.dispose();
        }
    }

    /** Düz, yuvarlatılmış modern buton (metni kendisi çizer). */
    static final class ModernButton extends JButton {
        private final Color base;

        ModernButton(String text, Color base) {
            super(text);
            this.base = base;
            setContentAreaFilled(false);
            setBorderPainted(false);
            setFocusPainted(false);
            setOpaque(false);
            setRolloverEnabled(true);
            setForeground(Color.WHITE);
            setFont(Theme.font(Font.BOLD, 13f));
            setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
            setBorder(new EmptyBorder(8, 18, 8, 18));
        }

        @Override
        public Dimension getPreferredSize() {
            FontMetrics fm = getFontMetrics(getFont());
            return new Dimension(fm.stringWidth(getText()) + 36, 34);
        }

        @Override
        protected void paintComponent(Graphics g) {
            Graphics2D g2 = (Graphics2D) g.create();
            Theme.enableQuality(g2);
            Color fill;
            if (!isEnabled()) {
                fill = new Color(255, 255, 255, 45);
            } else if (getModel().isPressed()) {
                fill = base.darker();
            } else if (getModel().isRollover()) {
                fill = blend(base, Color.WHITE, 0.15f);
            } else {
                fill = base;
            }
            g2.setColor(fill);
            g2.fillRoundRect(0, 0, getWidth(), getHeight(), 12, 12);
            g2.setFont(getFont());
            FontMetrics fm = g2.getFontMetrics();
            g2.setColor(isEnabled() ? Color.WHITE : new Color(255, 255, 255, 130));
            g2.drawString(getText(), (getWidth() - fm.stringWidth(getText())) / 2,
                    (getHeight() - fm.getHeight()) / 2 + fm.getAscent());
            g2.dispose();
        }

        private static Color blend(Color a, Color b, float t) {
            return new Color(
                    Math.round(a.getRed() + (b.getRed() - a.getRed()) * t),
                    Math.round(a.getGreen() + (b.getGreen() - a.getGreen()) * t),
                    Math.round(a.getBlue() + (b.getBlue() - a.getBlue()) * t));
        }
    }

    /** Başlık, büyük değer ve alt açıklamadan oluşan gösterge kartı. */
    static final class StatTile extends Card {
        private final JLabel valueLabel = new JLabel("-");
        private final JLabel subLabel = new JLabel(" ");
        private final JPanel south = new JPanel(new BorderLayout(0, 4));
        private Color accent;

        StatTile(String caption, Color accent) {
            super(new BorderLayout(0, 2));
            this.accent = accent;
            setBorder(new EmptyBorder(10, 22, 13, 17));
            JLabel captionLabel = new JLabel(caption);
            captionLabel.setFont(Theme.font(Font.BOLD, 11f));
            captionLabel.setForeground(Theme.MUTED);
            valueLabel.setFont(Theme.font(Font.BOLD, 24f));
            valueLabel.setForeground(Theme.TEXT);
            subLabel.setFont(Theme.font(Font.PLAIN, 11f));
            subLabel.setForeground(Theme.MUTED);
            south.setOpaque(false);
            south.add(subLabel, BorderLayout.NORTH);
            add(captionLabel, BorderLayout.NORTH);
            add(valueLabel, BorderLayout.CENTER);
            add(south, BorderLayout.SOUTH);
        }

        void setValue(String v) {
            if (!v.equals(valueLabel.getText())) {
                valueLabel.setText(v);
            }
        }

        void setSub(String s) {
            if (!s.equals(subLabel.getText())) {
                subLabel.setText(s);
            }
        }

        void setAccent(Color c) {
            if (!c.equals(accent)) {
                accent = c;
                repaint();
            }
        }

        void setFooter(JComponent c) {
            south.add(c, BorderLayout.SOUTH);
        }

        @Override
        protected void paintComponent(Graphics g) {
            super.paintComponent(g);
            Graphics2D g2 = (Graphics2D) g.create();
            Theme.enableQuality(g2);
            g2.setColor(accent);
            g2.fillRoundRect(8, 12, 5, getHeight() - 27, 5, 5);
            g2.dispose();
        }
    }

    /** Yemlikteki bir slotu gösteren renkli kutucuk. */
    static final class SlotChip extends JComponent {
        private String title = "Boş";
        private String detail = "";
        private boolean occupied;

        SlotChip() {
            setPreferredSize(new Dimension(100, 46));
        }

        void setSlot(String title, String detail, boolean occupied) {
            if (!title.equals(this.title) || !detail.equals(this.detail) || occupied != this.occupied) {
                this.title = title;
                this.detail = detail;
                this.occupied = occupied;
                repaint();
            }
        }

        @Override
        protected void paintComponent(Graphics g) {
            Graphics2D g2 = (Graphics2D) g.create();
            Theme.enableQuality(g2);
            int w = getWidth();
            int h = getHeight();
            g2.setColor(occupied ? Theme.EATING_BG : new Color(0xF1F5F9));
            g2.fillRoundRect(0, 0, w - 1, h - 1, 12, 12);
            g2.setColor(occupied ? Theme.EATING : new Color(0xCBD5E1));
            g2.drawRoundRect(0, 0, w - 1, h - 1, 12, 12);
            g2.setFont(Theme.font(Font.BOLD, 13f));
            FontMetrics fm = g2.getFontMetrics();
            g2.setColor(occupied ? new Color(0x166534) : Theme.MUTED);
            g2.drawString(title, (w - fm.stringWidth(title)) / 2, h / 2 - 2);
            g2.setFont(Theme.font(Font.PLAIN, 11f));
            fm = g2.getFontMetrics();
            g2.drawString(detail, (w - fm.stringWidth(detail)) / 2, h / 2 + fm.getAscent());
            g2.dispose();
        }
    }
}
