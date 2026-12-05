package ui;

import model.ChickenConfig;
import monitor.FeederMonitor;

import javax.imageio.ImageIO;
import javax.swing.JComponent;
import javax.swing.JFileChooser;
import javax.swing.JFrame;
import javax.swing.JLabel;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.border.EmptyBorder;
import javax.swing.filechooser.FileNameExtensionFilter;
import java.awt.BasicStroke;
import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Cursor;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.Font;
import java.awt.FontMetrics;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.GridLayout;
import java.awt.Rectangle;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.awt.geom.AffineTransform;
import java.awt.geom.Path2D;
import java.awt.image.BufferedImage;
import java.io.File;
import java.io.IOException;
import java.util.Arrays;

/**
 * 90 saniyelik Zaman / Doygunluk grafiği.
 * <ul>
 *   <li>X ekseni: zaman (0–90 sn)</li>
 *   <li>Y ekseni: yüzdelik doygunluk (+%100 tam tokluk, %0 acıktı, -%100 açlıktan ölüm)</li>
 *   <li>Her tavuk için ayırt edilebilir bir renk ve tıklanabilir lejant</li>
 *   <li>"Grafiği PNG Olarak Kaydet": rapor için yüksek çözünürlüklü (3200x1800) PNG</li>
 * </ul>
 * Tüm çizim {@code Graphics2D} ile, kenar yumuşatma (anti-aliasing) açık olarak yapılır.
 */
public class SaturationChartFrame extends JFrame {

    /** 10 tavuk için birbirinden kolay ayırt edilen renkler. */
    static final Color[] PALETTE = {
            new Color(0x1F77B4), // Tavuk 0 - mavi
            new Color(0xFF7F0E), // Tavuk 1 - turuncu
            new Color(0x2CA02C), // Tavuk 2 - yeşil
            new Color(0xD62728), // Tavuk 3 - kırmızı
            new Color(0x9467BD), // Tavuk 4 - mor
            new Color(0x8C564B), // Tavuk 5 - kahverengi
            new Color(0xE377C2), // Tavuk 6 - pembe
            new Color(0x1E293B), // Tavuk 7 - koyu lacivert
            new Color(0xA3A500), // Tavuk 8 - zeytin
            new Color(0x17BECF)  // Tavuk 9 - camgöbeği
    };

    private static final int EXPORT_WIDTH = 1600;
    private static final int EXPORT_HEIGHT = 900;
    private static final int EXPORT_SCALE = 2;

    private final FeederMonitor.Result result;
    private final boolean[] visible;
    private final Rectangle[] legendHitBoxes;
    private final ChartPanel chartPanel = new ChartPanel();

    public SaturationChartFrame(FeederMonitor.Result result) {
        super("Doygunluk - Zaman Grafiği (" + result.scenario().getTitle() + ")");
        this.result = result;
        int n = result.configs().size();
        this.visible = new boolean[n];
        Arrays.fill(visible, true);
        this.legendHitBoxes = new Rectangle[n];
        setDefaultCloseOperation(JFrame.DISPOSE_ON_CLOSE);

        JPanel root = new JPanel(new BorderLayout(0, 10));
        root.setBackground(SimulationFrame.Theme.BG);
        root.setBorder(new EmptyBorder(12, 12, 12, 12));

        SimulationFrame.Card toolbar = new SimulationFrame.Card(new BorderLayout(12, 0));
        JPanel texts = new JPanel(new GridLayout(2, 1));
        texts.setOpaque(false);
        JLabel title = new JLabel("90 Saniyelik Zaman / Doygunluk Grafiği");
        title.setFont(SimulationFrame.Theme.font(Font.BOLD, 16f));
        title.setForeground(SimulationFrame.Theme.TEXT);
        JLabel hint = new JLabel("İpucu: Lejanttaki bir tavuğa tıklayarak çizgisini gizleyebilir / gösterebilirsiniz.");
        hint.setFont(SimulationFrame.Theme.font(Font.PLAIN, 12f));
        hint.setForeground(SimulationFrame.Theme.MUTED);
        texts.add(title);
        texts.add(hint);
        toolbar.add(texts, BorderLayout.CENTER);

        JPanel buttons = new JPanel(new FlowLayout(FlowLayout.RIGHT, 8, 0));
        buttons.setOpaque(false);
        SimulationFrame.ModernButton showAll = new SimulationFrame.ModernButton("Tümünü Göster",
                SimulationFrame.Theme.MUTED);
        showAll.addActionListener(e -> {
            Arrays.fill(visible, true);
            chartPanel.repaint();
        });
        SimulationFrame.ModernButton save = new SimulationFrame.ModernButton("Grafiği PNG Olarak Kaydet",
                SimulationFrame.Theme.PRIMARY);
        save.addActionListener(e -> savePng());
        buttons.add(showAll);
        buttons.add(save);
        toolbar.add(buttons, BorderLayout.EAST);

        root.add(toolbar, BorderLayout.NORTH);
        root.add(chartPanel, BorderLayout.CENTER);
        setContentPane(root);
        setSize(1320, 800);
        setMinimumSize(new Dimension(900, 560));
    }

    // =====================================================================
    //  PNG dışa aktarma
    // =====================================================================

    private void savePng() {
        JFileChooser chooser = new JFileChooser();
        chooser.setDialogTitle("Grafiği PNG Olarak Kaydet");
        chooser.setFileFilter(new FileNameExtensionFilter("PNG Görüntüsü (*.png)", "png"));
        String suffix = switch (result.scenario()) {
            case STANDARD -> "senaryo1";
            case CHALLENGING -> "senaryo2";
            case OVERLOAD -> "senaryo3";
        };
        chooser.setSelectedFile(new File("doygunluk_grafigi_" + suffix + ".png"));
        if (chooser.showSaveDialog(this) != JFileChooser.APPROVE_OPTION) {
            return;
        }
        File file = chooser.getSelectedFile();
        if (!file.getName().toLowerCase().endsWith(".png")) {
            file = new File(file.getParentFile(), file.getName() + ".png");
        }
        try {
            writePng(file);
            JOptionPane.showMessageDialog(this, "Grafik kaydedildi:\n" + file.getAbsolutePath(),
                    "Kaydedildi", JOptionPane.INFORMATION_MESSAGE);
        } catch (IOException ex) {
            JOptionPane.showMessageDialog(this, "PNG kaydedilemedi:\n" + ex.getMessage(),
                    "Hata", JOptionPane.ERROR_MESSAGE);
        }
    }

    /** Grafiği 2x ölçekli (3200x1800) yüksek çözünürlüklü PNG olarak yazar. */
    public void writePng(File file) throws IOException {
        BufferedImage img = new BufferedImage(EXPORT_WIDTH * EXPORT_SCALE, EXPORT_HEIGHT * EXPORT_SCALE,
                BufferedImage.TYPE_INT_RGB);
        Graphics2D g = img.createGraphics();
        try {
            g.scale(EXPORT_SCALE, EXPORT_SCALE);
            paintChart(g, EXPORT_WIDTH, EXPORT_HEIGHT, false);
        } finally {
            g.dispose();
        }
        if (!ImageIO.write(img, "png", file)) {
            throw new IOException("PNG yazıcısı bulunamadı");
        }
    }

    // =====================================================================
    //  Grafik çizimi
    // =====================================================================

    /**
     * Grafiği verilen boyutlara çizer. Hem ekran hem de PNG dışa aktarma için kullanılır.
     *
     * @param interactive true ise lejant tıklama alanları kaydedilir
     */
    void paintChart(Graphics2D g, int w, int h, boolean interactive) {
        SimulationFrame.Theme.enableQuality(g);
        int total = FeederMonitor.SIMULATION_SECONDS;
        double[][] data = result.saturation();
        int n = data.length;

        g.setColor(Color.WHITE);
        g.fillRect(0, 0, w, h);

        int left = 150;
        int right = w - 215;
        int top = 84;
        int bottom = h - 70;
        int pw = right - left;
        int ph = bottom - top;

        // --- Başlık ---
        g.setColor(SimulationFrame.Theme.TEXT);
        g.setFont(SimulationFrame.Theme.font(Font.BOLD, 20f));
        g.drawString("Doygunluk - Zaman Grafiği (0-" + total + " sn)", left, 36);
        g.setFont(SimulationFrame.Theme.font(Font.PLAIN, 13f));
        g.setColor(SimulationFrame.Theme.MUTED);
        g.drawString(String.format("%s   •   Kesintili EDF, yemlik kapasitesi %d   •   Toplam kovulma: %d   •   "
                        + "Ölen tavuk: %d / %d", result.scenario().getTitle(), FeederMonitor.CAPACITY,
                result.totalPreemptions(), result.deadlineMisses(), n), left, 60);

        // --- Pozitif (tokluk) ve negatif (açlık) bölgeleri ---
        int yZero = yOf(0, top, ph);
        g.setColor(new Color(0xEFF6FF));
        g.fillRect(left, top, pw, yZero - top);
        g.setColor(new Color(0xFEF2F2));
        g.fillRect(left, yZero, pw, bottom - yZero);

        // --- Izgara ---
        g.setStroke(new BasicStroke(1f));
        for (int v = -100; v <= 100; v += 25) {
            int y = yOf(v, top, ph);
            g.setColor(v % 50 == 0 ? new Color(0xCBD5E1) : new Color(0xE2E8F0));
            g.drawLine(left, y, right, y);
        }
        for (int s = 0; s <= total; s += 5) {
            int x = xOf(s, left, pw, total);
            g.setColor(s % 10 == 0 ? new Color(0xCBD5E1) : new Color(0xE9EEF4));
            g.drawLine(x, top, x, bottom);
        }

        // --- Referans çizgileri ---
        g.setStroke(new BasicStroke(1.8f, BasicStroke.CAP_BUTT, BasicStroke.JOIN_MITER, 10f,
                new float[]{9f, 6f}, 0f));
        g.setColor(new Color(0x334155));
        g.drawLine(left, yZero, right, yZero); // %0 Acıktı (kesikli)
        g.setStroke(new BasicStroke(1.8f));
        g.setColor(new Color(0x2563EB));
        g.drawLine(left, yOf(100, top, ph), right, yOf(100, top, ph));
        g.setColor(new Color(0xDC2626));
        g.drawLine(left, yOf(-100, top, ph), right, yOf(-100, top, ph));

        // --- Eksen çerçevesi ---
        g.setColor(new Color(0x94A3B8));
        g.setStroke(new BasicStroke(1.2f));
        g.drawRect(left, top, pw, ph);

        // --- Y ekseni etiketleri ---
        String[][] yLabels = {
                {"100", "+%100", "Tam Tokluk"},
                {"50", "+%50", ""},
                {"0", "%0", "Acıktı"},
                {"-50", "-%50", ""},
                {"-100", "-%100", "Açlıktan Ölüm"}
        };
        for (String[] lbl : yLabels) {
            int v = Integer.parseInt(lbl[0]);
            int y = yOf(v, top, ph);
            g.setFont(SimulationFrame.Theme.font(Font.BOLD, 13f));
            g.setColor(v > 0 ? new Color(0x1D4ED8) : v < 0 ? new Color(0xB91C1C) : new Color(0x334155));
            FontMetrics fm = g.getFontMetrics();
            g.drawString(lbl[1], left - 10 - fm.stringWidth(lbl[1]), y + (lbl[2].isEmpty() ? 5 : 0));
            if (!lbl[2].isEmpty()) {
                g.setFont(SimulationFrame.Theme.font(Font.PLAIN, 11f));
                fm = g.getFontMetrics();
                g.drawString(lbl[2], left - 10 - fm.stringWidth(lbl[2]), y + 14);
            }
        }
        g.setFont(SimulationFrame.Theme.font(Font.PLAIN, 11f));
        g.setColor(SimulationFrame.Theme.MUTED);
        for (int v : new int[]{75, 25, -25, -75}) {
            String s = (v > 0 ? "+%" : "-%") + Math.abs(v);
            FontMetrics fm = g.getFontMetrics();
            g.drawString(s, left - 10 - fm.stringWidth(s), yOf(v, top, ph) + 4);
        }

        // --- X ekseni etiketleri ---
        g.setFont(SimulationFrame.Theme.font(Font.PLAIN, 12f));
        g.setColor(SimulationFrame.Theme.TEXT);
        for (int s = 0; s <= total; s += 10) {
            String txt = String.valueOf(s);
            FontMetrics fm = g.getFontMetrics();
            g.drawString(txt, xOf(s, left, pw, total) - fm.stringWidth(txt) / 2, bottom + 20);
        }

        // --- Eksen başlıkları ---
        g.setFont(SimulationFrame.Theme.font(Font.BOLD, 13f));
        g.setColor(SimulationFrame.Theme.TEXT);
        String xTitle = "Zaman (sn)";
        g.drawString(xTitle, left + (pw - g.getFontMetrics().stringWidth(xTitle)) / 2, bottom + 48);
        String yTitle = "Yüzdelik Doygunluk (%)";
        AffineTransform old = g.getTransform();
        g.translate(28, top + (ph + g.getFontMetrics().stringWidth(yTitle)) / 2.0);
        g.rotate(-Math.PI / 2);
        g.drawString(yTitle, 0, 0);
        g.setTransform(old);

        // --- Tavuk çizgileri ---
        java.awt.Shape oldClip = g.getClip();
        g.clipRect(left - 4, top - 4, pw + 8, ph + 8);
        for (int i = 0; i < n; i++) {
            if (!visible[i]) {
                continue;
            }
            Path2D path = new Path2D.Double();
            for (int s = 0; s <= total && s < data[i].length; s++) {
                double x = left + (double) s / total * pw;
                double y = top + (100.0 - data[i][s]) / 200.0 * ph;
                if (s == 0) {
                    path.moveTo(x, y);
                } else {
                    path.lineTo(x, y);
                }
            }
            g.setColor(PALETTE[i % PALETTE.length]);
            g.setStroke(new BasicStroke(2.3f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
            g.draw(path);

            // Ölüm işareti (X)
            int death = result.deathSeconds()[i];
            if (death >= 0) {
                int dx = xOf(death, left, pw, total);
                int dy = yOf(-100, top, ph);
                g.setStroke(new BasicStroke(2.6f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
                g.drawLine(dx - 6, dy - 6, dx + 6, dy + 6);
                g.drawLine(dx - 6, dy + 6, dx + 6, dy - 6);
            }
        }
        g.setClip(oldClip);

        paintLegend(g, right + 22, top, n, interactive);
    }

    private void paintLegend(Graphics2D g, int x, int y, int n, boolean interactive) {
        int rowH = 30;
        int boxW = 180;
        int boxH = 40 + n * rowH;
        g.setColor(new Color(0xF8FAFC));
        g.fillRoundRect(x, y, boxW, boxH, 14, 14);
        g.setColor(new Color(0xCBD5E1));
        g.setStroke(new BasicStroke(1f));
        g.drawRoundRect(x, y, boxW, boxH, 14, 14);

        g.setFont(SimulationFrame.Theme.font(Font.BOLD, 13f));
        g.setColor(SimulationFrame.Theme.TEXT);
        g.drawString("Lejant", x + 14, y + 24);

        for (int i = 0; i < n; i++) {
            int ry = y + 36 + i * rowH;
            boolean on = visible[i];
            Color c = PALETTE[i % PALETTE.length];
            g.setColor(on ? c : new Color(0xCBD5E1));
            g.setStroke(new BasicStroke(4f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
            g.drawLine(x + 14, ry + 11, x + 38, ry + 11);

            ChickenConfig cfg = result.configs().get(i);
            g.setFont(SimulationFrame.Theme.font(Font.BOLD, 12f));
            g.setColor(on ? SimulationFrame.Theme.TEXT : new Color(0x94A3B8));
            g.drawString(cfg.getName(), x + 48, ry + 10);
            int death = result.deathSeconds()[i];
            g.setFont(SimulationFrame.Theme.font(Font.PLAIN, 10.5f));
            g.setColor(!on ? new Color(0xCBD5E1) : death >= 0 ? new Color(0xB91C1C) : SimulationFrame.Theme.MUTED);
            g.drawString(death >= 0 ? "öldü: " + death + ". sn" : String.format("C=%d T=%d S=%d",
                    cfg.getEatTime(), cfg.getFullTime(), cfg.getStarveTime()), x + 48, ry + 23);
            if (interactive) {
                legendHitBoxes[i] = new Rectangle(x + 4, ry - 2, boxW - 8, rowH);
            }
        }
    }

    private static int xOf(int second, int left, int pw, int total) {
        return (int) Math.round(left + (double) second / total * pw);
    }

    private static int yOf(double value, int top, int ph) {
        return (int) Math.round(top + (100.0 - value) / 200.0 * ph);
    }

    /** Ekrandaki grafik paneli; lejant tıklamalarıyla çizgi gizleme/gösterme destekler. */
    private final class ChartPanel extends JComponent {

        ChartPanel() {
            setPreferredSize(new Dimension(1280, 700));
            MouseAdapter mouse = new MouseAdapter() {
                @Override
                public void mouseClicked(MouseEvent e) {
                    int idx = hit(e);
                    if (idx >= 0) {
                        visible[idx] = !visible[idx];
                        repaint();
                    }
                }

                @Override
                public void mouseMoved(MouseEvent e) {
                    setCursor(hit(e) >= 0 ? Cursor.getPredefinedCursor(Cursor.HAND_CURSOR) : Cursor.getDefaultCursor());
                }
            };
            addMouseListener(mouse);
            addMouseMotionListener(mouse);
        }

        private int hit(MouseEvent e) {
            for (int i = 0; i < legendHitBoxes.length; i++) {
                if (legendHitBoxes[i] != null && legendHitBoxes[i].contains(e.getPoint())) {
                    return i;
                }
            }
            return -1;
        }

        @Override
        protected void paintComponent(Graphics g) {
            Graphics2D g2 = (Graphics2D) g.create();
            try {
                paintChart(g2, getWidth(), getHeight(), true);
            } finally {
                g2.dispose();
            }
        }
    }
}
