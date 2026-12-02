package ui;

import model.Chicken;
import model.ChickenConfig;
import model.ChickenState;

import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JProgressBar;
import javax.swing.border.EmptyBorder;
import javax.swing.plaf.basic.BasicProgressBarUI;
import java.awt.BasicStroke;
import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Dimension;
import java.awt.Font;
import java.awt.FontMetrics;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.GridBagConstraints;
import java.awt.GridBagLayout;
import java.awt.Insets;
import java.awt.Shape;
import java.awt.geom.RoundRectangle2D;

/**
 * Tek bir tavuğu gösteren modern, kart tabanlı panel.
 * Durum rengine göre boyanan arka plan, durum rozeti ve üç ilerleme çubuğu içerir:
 * <ol>
 *   <li>Yeme ilerlemesi ({@code eatenSeconds / C})</li>
 *   <li>Kalan tokluk ({@code remainingT / T})</li>
 *   <li>Açlık / ölüm eşiği geri sayımı ({@code remainingS / S})</li>
 * </ol>
 * Yalnızca EDT üzerinden güncellenir.
 */
public class ChickenPanel extends JPanel {

    private static final int ARC = 20;
    private static final int SHADOW = 4;
    private static final int ACCENT_WIDTH = 6;

    private final ChickenConfig config;
    private final JLabel nameLabel = new JLabel();
    private final StateBadge badge = new StateBadge();
    private final JLabel paramLabel = new JLabel();
    private final JLabel eatCaption = caption("Yeme İlerlemesi");
    private final JLabel fullCaption = caption("Kalan Tokluk");
    private final JLabel hungerCaption = caption("Açlık / Ölüm Eşiği");
    private final JProgressBar eatBar = createBar(SimulationFrame.Theme.EATING);
    private final JProgressBar fullBar = createBar(SimulationFrame.Theme.FULL);
    private final JProgressBar hungerBar = createBar(SimulationFrame.Theme.HUNGRY);
    private final JLabel footerLabel = new JLabel(" ");

    private ChickenState state = ChickenState.FULL;
    private boolean critical;

    public ChickenPanel(ChickenConfig config) {
        this.config = config;
        setOpaque(false);
        setLayout(new GridBagLayout());
        setBorder(new EmptyBorder(12, 12 + ACCENT_WIDTH, 12 + SHADOW, 12 + SHADOW));
        setPreferredSize(new Dimension(250, 238));

        nameLabel.setText(config.getName());
        nameLabel.setFont(SimulationFrame.Theme.font(Font.BOLD, 16f));
        nameLabel.setForeground(SimulationFrame.Theme.TEXT);

        paramLabel.setText(String.format("C = %d sn   •   T = %d sn   •   S = %d sn",
                config.getEatTime(), config.getFullTime(), config.getStarveTime()));
        paramLabel.setFont(SimulationFrame.Theme.font(Font.PLAIN, 12f));
        paramLabel.setForeground(SimulationFrame.Theme.MUTED);

        footerLabel.setFont(SimulationFrame.Theme.font(Font.PLAIN, 11f));
        footerLabel.setForeground(SimulationFrame.Theme.MUTED);

        JPanel header = new JPanel(new BorderLayout(8, 0));
        header.setOpaque(false);
        header.add(nameLabel, BorderLayout.WEST);
        header.add(badge, BorderLayout.EAST);

        int row = 0;
        addRow(header, row++, 0);
        addRow(paramLabel, row++, 2);
        addRow(eatCaption, row++, 8);
        addRow(eatBar, row++, 2);
        addRow(fullCaption, row++, 6);
        addRow(fullBar, row++, 2);
        addRow(hungerCaption, row++, 6);
        addRow(hungerBar, row++, 2);
        // Esnek boşluk: alt bilgi kartın altına yaslanır
        GridBagConstraints filler = new GridBagConstraints();
        filler.gridy = row++;
        filler.weighty = 1.0;
        add(new JLabel(), filler);
        addRow(footerLabel, row, 4);

        update(new Chicken.Snapshot(config, ChickenState.FULL, 0, config.getFullTime(), config.getStarveTime(),
                config.getFullTime(), -1, -1, config.getStarveTime(), 0, 0, 0));
    }

    private void addRow(JComponent comp, int row, int topInset) {
        GridBagConstraints gc = new GridBagConstraints();
        gc.gridx = 0;
        gc.gridy = row;
        gc.weightx = 1.0;
        gc.fill = GridBagConstraints.HORIZONTAL;
        gc.anchor = GridBagConstraints.WEST;
        gc.insets = new Insets(topInset, 0, 0, 0);
        add(comp, gc);
    }

    private static JLabel caption(String text) {
        JLabel l = new JLabel(text);
        l.setFont(SimulationFrame.Theme.font(Font.BOLD, 11f));
        l.setForeground(SimulationFrame.Theme.MUTED);
        return l;
    }

    private static JProgressBar createBar(Color fill) {
        JProgressBar bar = new JProgressBar();
        bar.setUI(new ModernProgressBarUI());
        bar.setStringPainted(true);
        bar.setForeground(fill);
        bar.setBorderPainted(false);
        bar.setOpaque(false);
        bar.setFont(SimulationFrame.Theme.font(Font.BOLD, 11f));
        return bar;
    }

    /** Anlık görüntüye göre kartı günceller (EDT). */
    public void update(Chicken.Snapshot s) {
        int c = config.getEatTime();
        int t = config.getFullTime();
        int sMax = config.getStarveTime();
        state = s.state();
        boolean dead = state == ChickenState.DEAD;
        critical = state == ChickenState.HUNGRY && s.remainingS() <= Math.max(1, Math.ceil(sMax * 0.25));

        badge.setText(state.getLabel());
        badge.setBadgeColor(SimulationFrame.Theme.stateColor(state, critical));

        setBar(eatBar, s.eatenSeconds(), c);
        setBar(fullBar, s.remainingT(), t);
        setBar(hungerBar, s.remainingS(), sMax);

        if (dead) {
            eatBar.setForeground(SimulationFrame.Theme.DEAD_BAR);
            fullBar.setForeground(SimulationFrame.Theme.DEAD_BAR);
            hungerBar.setForeground(SimulationFrame.Theme.DEAD_BAR);
        } else {
            eatBar.setForeground(SimulationFrame.Theme.EATING);
            fullBar.setForeground(SimulationFrame.Theme.FULL);
            double ratio = (double) s.remainingS() / sMax;
            hungerBar.setForeground(ratio > 0.5 ? SimulationFrame.Theme.AMBER
                    : ratio > 0.25 ? SimulationFrame.Theme.HUNGRY : SimulationFrame.Theme.CRITICAL);
        }

        Color text = dead ? SimulationFrame.Theme.DEAD : SimulationFrame.Theme.TEXT;
        nameLabel.setForeground(text);

        String footer = switch (state) {
            case FULL -> String.format("Öğün: %d tam, %d kısmi  •  Kovulma: %d  •  Min S: %d",
                    s.completedMeals(), s.partialMeals(), s.preemptedCount(), s.minRemainingS());
            case HUNGRY -> String.format("Deadline: t=%d sn  •  Kovulma: %d  •  Min S: %d",
                    s.deadlineSecond(), s.preemptedCount(), s.minRemainingS());
            case EATING -> String.format("Yemlikte  •  Deadline: t=%d sn  •  Kovulma: %d",
                    s.deadlineSecond(), s.preemptedCount());
            case DEAD -> String.format("%d. saniyede öldü (deadline kaçırıldı)", s.deathSecond());
        };
        footerLabel.setText(footer);
        footerLabel.setForeground(dead ? SimulationFrame.Theme.CRITICAL : SimulationFrame.Theme.MUTED);

        setToolTipText(String.format("<html><b>%s</b><br>Durum: %s<br>Yeme: %d/%d sn<br>Tokluk: %d/%d sn"
                        + "<br>Kalan S: %d/%d sn<br>Kovulma: %d</html>", config.getName(), state.getLabel(),
                s.eatenSeconds(), c, s.remainingT(), t, s.remainingS(), sMax, s.preemptedCount()));
        repaint();
    }

    private static void setBar(JProgressBar bar, int value, int max) {
        bar.setMaximum(max);
        bar.setValue(Math.max(0, Math.min(max, value)));
        bar.setString(value + "/" + max + " sn");
    }

    @Override
    protected void paintComponent(Graphics g) {
        Graphics2D g2 = (Graphics2D) g.create();
        SimulationFrame.Theme.enableQuality(g2);
        int w = getWidth() - SHADOW;
        int h = getHeight() - SHADOW;

        // Yumuşak gölge
        g2.setColor(new Color(15, 23, 42, 22));
        g2.fillRoundRect(2, 3, w, h, ARC, ARC);

        // Duruma göre renklendirilmiş kart
        Shape card = new RoundRectangle2D.Float(0, 0, w, h, ARC, ARC);
        g2.setColor(SimulationFrame.Theme.stateBackground(state, critical));
        g2.fill(card);

        // Sol vurgu şeridi
        Shape oldClip = g2.getClip();
        g2.clip(card);
        g2.setColor(SimulationFrame.Theme.stateColor(state, critical));
        g2.fillRect(0, 0, ACCENT_WIDTH, h);
        g2.setClip(oldClip);

        // İnce kenarlık
        Color accent = SimulationFrame.Theme.stateColor(state, critical);
        g2.setColor(new Color(accent.getRed(), accent.getGreen(), accent.getBlue(), critical ? 160 : 70));
        g2.setStroke(new BasicStroke(critical ? 2f : 1.2f));
        g2.draw(new RoundRectangle2D.Float(0.5f, 0.5f, w - 1, h - 1, ARC, ARC));
        g2.dispose();
    }

    // =====================================================================
    //  Yardımcı bileşenler
    // =====================================================================

    /** Yuvarlatılmış, renkli durum rozeti. */
    static final class StateBadge extends JLabel {
        private Color badgeColor = SimulationFrame.Theme.FULL;

        StateBadge() {
            setOpaque(false);
            setForeground(Color.WHITE);
            setFont(SimulationFrame.Theme.font(Font.BOLD, 11f));
            setHorizontalAlignment(CENTER);
            setBorder(new EmptyBorder(3, 10, 3, 10));
        }

        void setBadgeColor(Color c) {
            this.badgeColor = c;
            repaint();
        }

        @Override
        protected void paintComponent(Graphics g) {
            Graphics2D g2 = (Graphics2D) g.create();
            SimulationFrame.Theme.enableQuality(g2);
            g2.setColor(badgeColor);
            g2.fillRoundRect(0, 0, getWidth(), getHeight(), getHeight(), getHeight());
            g2.dispose();
            super.paintComponent(g);
        }
    }

    /**
     * Yuvarlatılmış, metni iki renkli (dolgu üzerinde beyaz, boş alanda koyu)
     * çizen modern ilerleme çubuğu arayüzü.
     */
    static final class ModernProgressBarUI extends BasicProgressBarUI {

        private static final Color TRACK = new Color(0, 0, 0, 22);

        @Override
        public void paint(Graphics g, JComponent c) {
            Graphics2D g2 = (Graphics2D) g.create();
            SimulationFrame.Theme.enableQuality(g2);
            int w = c.getWidth();
            int h = c.getHeight();
            Shape track = new RoundRectangle2D.Float(0, 0, w, h, h, h);

            g2.setColor(TRACK);
            g2.fill(track);

            int fillW = (int) Math.round(w * progressBar.getPercentComplete());
            if (fillW > 0) {
                g2.clip(track);
                g2.setColor(progressBar.getForeground());
                g2.fillRect(0, 0, fillW, h);
                g2.setClip(null);
            }

            if (progressBar.isStringPainted()) {
                String text = progressBar.getString();
                g2.setFont(progressBar.getFont());
                FontMetrics fm = g2.getFontMetrics();
                int tx = (w - fm.stringWidth(text)) / 2;
                int ty = (h - fm.getHeight()) / 2 + fm.getAscent();
                // Boş alan üzerindeki metin: koyu
                g2.setColor(SimulationFrame.Theme.TEXT);
                g2.drawString(text, tx, ty);
                // Dolgu üzerindeki metin: beyaz (dolgu bölgesine kırpılarak)
                if (fillW > 0) {
                    g2.clipRect(0, 0, fillW, h);
                    g2.setColor(Color.WHITE);
                    g2.drawString(text, tx, ty);
                }
            }
            g2.dispose();
        }

        @Override
        public Dimension getPreferredSize(JComponent c) {
            return new Dimension(140, 18);
        }

        @Override
        public Dimension getMinimumSize(JComponent c) {
            return new Dimension(60, 16);
        }
    }
}
