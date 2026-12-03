package MachineLearningSystem;

import DataSystem.Data.TrainingPlayer;
import java.awt.*;
import java.awt.image.BufferedImage;
import java.util.*;
import java.util.List;
import javax.swing.*;

/**
 * Evo Neural Command Center v2 — A premium real-time training dashboard.
 * 
 * Features:
 *   - Tabbed interface: Dashboard / Strategic Vision / Neural Activity
 *   - Dark glassmorphism theme with accent gradients
 *   - Smooth anti-aliased rendering throughout
 *   - 10 named channel heatmaps with threat/opportunity/chain highlighting
 *   - Reward performance graph with moving average overlay
 *   - Rolling win-rate tracker with trend visualization
 *   - Top-5 Q-value move ranking with bar chart
 *   - Per-layer activation density gauges
 *   - Live mini-board with critical cell glow effects
 */
public class BrainVisualizerUI extends JFrame {

    // === Theme Colors ===
    private static final Color BG_DARK     = new Color(12, 12, 18);
    private static final Color BG_PANEL    = new Color(18, 18, 28);
    private static final Color BG_CARD     = new Color(24, 24, 36);
    private static final Color BG_CARD_ALT = new Color(30, 30, 44);
    private static final Color ACCENT_CYAN = new Color(0, 200, 255);
    private static final Color ACCENT_GREEN = new Color(0, 230, 120);
    private static final Color ACCENT_PINK = new Color(255, 80, 180);
    private static final Color ACCENT_ORANGE = new Color(255, 160, 40);
    private static final Color ACCENT_RED  = new Color(255, 60, 80);
    private static final Color TEXT_PRIMARY = new Color(230, 230, 240);
    private static final Color TEXT_SECONDARY = new Color(140, 140, 160);
    private static final Color TEXT_DIM    = new Color(80, 80, 100);
    private static final Color BORDER_SUBTLE = new Color(50, 50, 70);
    private static final Font FONT_TITLE   = new Font("Segoe UI", Font.BOLD, 15);
    private static final Font FONT_LABEL   = new Font("Segoe UI", Font.PLAIN, 12);
    private static final Font FONT_MONO    = new Font("Consolas", Font.PLAIN, 12);
    private static final Font FONT_MONO_SM = new Font("Consolas", Font.PLAIN, 10);
    private static final Font FONT_STAT    = new Font("Consolas", Font.BOLD, 22);
    private static final Font FONT_STAT_SM = new Font("Segoe UI", Font.PLAIN, 11);

    // === State ===
    private NeuralNet currentBrain;
    private double[][] currentDisplayActs;
    private double[][] previousActivations;
    private boolean isTrainingMode = false;
    private int chosenMove = -1;
    private FastTrainingBoard currentBoard;
    private Trainer trainer;
    // Immutable UI snapshot used by painters (swapped on EDT)
    private volatile UiSnapshot currentSnapshot = null;

    // Cached heatmap images per channel
    private BufferedImage[] channelCache = new BufferedImage[10];
    private int channelCacheCellSize = -1;
    private int channelCacheBoardHash = 0;
    private BufferedImage miniBoardCache = null;
    private int miniBoardCacheHash = 0;

    // === Stats ===
    private final List<Double> rewardHistory = new ArrayList<>();
    private final List<Double> movingAvgHistory = new ArrayList<>();
    private String statusText = "Initializing...";
    private int currentEpisode = 0;
    private int maxEpisodes = 100000;
    private int progressCurrent = 0;
    private double highestReward = 0;
    private String lastSavedEp = "Never";
    private String bestSavedEp = "Never";
    private List<Trainer.WorkerStats> workerStats = new ArrayList<>();

    // === UI Components ===
    private JTabbedPane tabbedPane;
    private DashboardPanel dashboardPanel;
    private StrategicVisionPanel visionPanel;
    private NeuralActivityPanel activityPanel;
    private JLabel statusBar;

    // =====================================================================
    // Constructors
    // =====================================================================

    public BrainVisualizerUI() {
        this(null);
    }

    public BrainVisualizerUI(Trainer trainer) {
        this.trainer = trainer;
        setTitle("Evo Neural Command Center v2");
        setSize(1200, 900);
        setMinimumSize(new Dimension(900, 600));
        setDefaultCloseOperation(JFrame.DISPOSE_ON_CLOSE);
        setLocation(40, 40);

        if (trainer != null) {
            addWindowListener(new java.awt.event.WindowAdapter() {
                @Override
                public void windowClosing(java.awt.event.WindowEvent e) {
                    trainer.stopTraining();
                }
            });
        }

        getContentPane().setBackground(BG_DARK);
        setLayout(new BorderLayout(0, 0));

        // Status bar at bottom
        statusBar = new JLabel("  Status: Initializing...");
        statusBar.setFont(FONT_MONO);
        statusBar.setForeground(ACCENT_CYAN);
        statusBar.setBackground(BG_DARK);
        statusBar.setOpaque(true);
        statusBar.setBorder(BorderFactory.createCompoundBorder(
            BorderFactory.createMatteBorder(1, 0, 0, 0, BORDER_SUBTLE),
            BorderFactory.createEmptyBorder(6, 10, 6, 10)
        ));
        add(statusBar, BorderLayout.SOUTH);

        // Tabbed Pane
        tabbedPane = new JTabbedPane(JTabbedPane.TOP);
        tabbedPane.setBackground(BG_DARK);
        tabbedPane.setForeground(TEXT_PRIMARY);
        tabbedPane.setFont(new Font("Segoe UI", Font.BOLD, 13));
        tabbedPane.setBorder(BorderFactory.createEmptyBorder(4, 4, 0, 4));

        // Customize tab appearance
        UIManager.put("TabbedPane.selected", BG_CARD);
        UIManager.put("TabbedPane.contentAreaColor", BG_DARK);

        dashboardPanel = new DashboardPanel();
        visionPanel = new StrategicVisionPanel();
        activityPanel = new NeuralActivityPanel();

        JScrollPane dashScroll = wrapInScroll(dashboardPanel);
        JScrollPane visionScroll = wrapInScroll(visionPanel);
        JScrollPane actScroll = wrapInScroll(activityPanel);

        tabbedPane.addTab("Dashboard", dashScroll);
        
        if (trainer == null || trainer.main == null || !trainer.main.TrainingOnlyMode) {
            tabbedPane.addTab("Strategic Vision", visionScroll);
            tabbedPane.addTab("Neural Activity", actScroll);
        }

        add(tabbedPane, BorderLayout.CENTER);
        // no top toolbar
    }

    private JScrollPane wrapInScroll(JPanel panel) {
        JScrollPane sp = new JScrollPane(panel);
        sp.getVerticalScrollBar().setUnitIncrement(20);
        sp.setHorizontalScrollBarPolicy(ScrollPaneConstants.HORIZONTAL_SCROLLBAR_NEVER);
        sp.setVerticalScrollBarPolicy(ScrollPaneConstants.VERTICAL_SCROLLBAR_AS_NEEDED);
        sp.setBorder(null);
        sp.getViewport().setBackground(BG_DARK);
        return sp;
    }

    // =====================================================================
    // Public API (called by Trainer and BotLogicEvo)
    // =====================================================================

    public void updateGeneration(int gen) {
        this.currentEpisode = gen;
        scheduleSnapshotUpdate();
    }

    public void updatePopulationProgress(int current, int total) {
        this.progressCurrent = current;
        this.maxEpisodes = total;
        scheduleSnapshotUpdate();
    }

    public void updateWorkerStats(List<Trainer.WorkerStats> stats) {
        this.workerStats = stats;
        scheduleSnapshotUpdate();
    }

    public void updateHighestRewardText(double score) {
        this.highestReward = score;
        scheduleSnapshotUpdate();
    }

    public void addRewardToGraph(double score) {
        synchronized (rewardHistory) {
            rewardHistory.add(score);
            // Compute moving average (window=20)
            int window = 20;
            double sum = 0;
            int count = 0;
            for (int i = Math.max(0, rewardHistory.size() - window); i < rewardHistory.size(); i++) {
                sum += rewardHistory.get(i);
                count++;
            }
            movingAvgHistory.add(sum / count);
            
            if (rewardHistory.size() > 200) {
                rewardHistory.remove(0);
                movingAvgHistory.remove(0);
            }
        }
        scheduleSnapshotUpdate();
    }

    public void updateStatus(String status) {
        this.statusText = status;
        SwingUtilities.invokeLater(() -> {
            if (statusBar != null) statusBar.setText("  \u25CF " + status);
        });
    }

    public void showNotification(String msg) {
        this.lastSavedEp = msg;
        scheduleSnapshotUpdate();
    }

    public void showBestSavedNotification(String msg) {
        this.bestSavedEp = msg;
        scheduleSnapshotUpdate();
    }

    public void update(NeuralNet brain, int chosenMove, boolean isTrainingMode, FastTrainingBoard board) {
        if (trainer != null && trainer.main != null && trainer.main.TrainingOnlyMode) return;
        
        // Prepare copies on background thread then swap on EDT for painting safety
        final double[][] newActs;
        final double[][] prevActs;
        if (this.currentDisplayActs != null) prevActs = this.currentDisplayActs;
        else prevActs = null;
        if (brain != null && brain.lastActivations != null) {
            newActs = new double[brain.lastActivations.length][];
            for (int i = 0; i < brain.lastActivations.length; i++) {
                if (brain.lastActivations[i] != null) newActs[i] = brain.lastActivations[i].clone();
            }
        } else newActs = null;

        final NeuralNet snapBrain = brain;
        final FastTrainingBoard snapBoard = board;
        final int snapChosen = chosenMove;
        final boolean snapMode = isTrainingMode;

        SwingUtilities.invokeLater(() -> {
            // swap lightweight data for EDT-safe painting
            this.currentDisplayActs = newActs;
            this.previousActivations = prevActs;
            this.currentBrain = snapBrain;
            this.currentBoard = snapBoard;
            this.chosenMove = snapChosen;
            this.isTrainingMode = snapMode;
            if (!isVisible()) setVisible(true);
            scheduleSnapshotUpdate();
        });
    }

    // =====================================================================
    // Shared Drawing Utilities
    // =====================================================================

    private static void drawCardBackground(Graphics2D g2, int x, int y, int w, int h) {
        g2.setColor(BG_CARD);
        g2.fillRoundRect(x, y, w, h, 12, 12);
        g2.setColor(BORDER_SUBTLE);
        g2.drawRoundRect(x, y, w, h, 12, 12);
    }

    private static void drawSectionTitle(Graphics2D g2, String title, int x, int y, Color accent) {
        g2.setFont(FONT_TITLE);
        g2.setColor(accent);
        g2.drawString(title, x, y);
        // Subtle underline
        g2.setColor(new Color(accent.getRed(), accent.getGreen(), accent.getBlue(), 60));
        g2.fillRect(x, y + 4, g2.getFontMetrics().stringWidth(title), 2);
    }

    private static Color heatColor(double value, Color low, Color high) {
        double v = Math.max(0, Math.min(1, value));
        int r = (int) (low.getRed() + v * (high.getRed() - low.getRed()));
        int g = (int) (low.getGreen() + v * (high.getGreen() - low.getGreen()));
        int b = (int) (low.getBlue() + v * (high.getBlue() - low.getBlue()));
        return new Color(
            Math.max(0, Math.min(255, r)),
            Math.max(0, Math.min(255, g)),
            Math.max(0, Math.min(255, b))
        );
    }

    private static Color divergingColor(double value) {
        // -1 = red, 0 = dark, +1 = green
        if (value > 0) {
            int intensity = (int) (Math.min(1, value) * 220);
            return new Color(0, 40 + intensity, 20 + intensity / 2);
        } else if (value < 0) {
            int intensity = (int) (Math.min(1, -value) * 220);
            return new Color(40 + intensity, 0, 20 + intensity / 3);
        }
        return BG_CARD_ALT;
    }

    // Build and swap a UI snapshot on EDT
    private void scheduleSnapshotUpdate() {
        SwingUtilities.invokeLater(() -> {
            UiSnapshot s = new UiSnapshot();
            s.currentBrain = this.currentBrain;
            s.currentDisplayActs = cloneActs(this.currentDisplayActs);
            s.previousActivations = cloneActs(this.previousActivations);
            s.chosenMove = this.chosenMove;
            s.isTrainingMode = this.isTrainingMode;
            s.currentEpisode = this.currentEpisode;
            s.progressCurrent = this.progressCurrent;
            s.maxEpisodes = this.maxEpisodes;
            s.highestReward = this.highestReward;
            s.lastSavedEp = this.lastSavedEp;
            s.bestSavedEp = this.bestSavedEp;
            s.statusText = this.statusText;
            synchronized (rewardHistory) {
                s.rewardHistory = new ArrayList<>(rewardHistory);
                s.movingAvgHistory = new ArrayList<>(movingAvgHistory);
            }
            s.workerStats = new ArrayList<>(workerStats);
            if (trainer != null) {
                synchronized (trainer.winHistory) {
                    s.winHistory = new ArrayList<>(trainer.winHistory);
                }
            } else s.winHistory = new ArrayList<>();
            if (this.currentBoard != null) s.board = new BoardSnapshot(this.currentBoard);
            this.currentSnapshot = s;

            int boardHash = (s.board != null) ? s.board.computeHash() : 0;
            if (boardHash != channelCacheBoardHash) { channelCacheBoardHash = boardHash; Arrays.fill(channelCache, null); miniBoardCache = null; }

            int tab = tabbedPane.getSelectedIndex();
            if (tab == 0) dashboardPanel.repaint();
            else if (tab == 1) visionPanel.repaint();
            else if (tab == 2) activityPanel.repaint();
        });
    }

    private static double[][] cloneActs(double[][] src) {
        if (src == null) return null;
        double[][] out = new double[src.length][];
        for (int i = 0; i < src.length; i++) if (src[i] != null) out[i] = src[i].clone();
        return out;
    }

    private static class UiSnapshot {
        NeuralNet currentBrain;
        double[][] currentDisplayActs;
        double[][] previousActivations;
        BoardSnapshot board;
        List<Trainer.WorkerStats> workerStats;
        List<Double> rewardHistory;
        List<Double> movingAvgHistory;
        List<Boolean> winHistory;
        int chosenMove;
        boolean isTrainingMode;
        int currentEpisode;
        int progressCurrent;
        int maxEpisodes;
        double highestReward;
        String lastSavedEp;
        String bestSavedEp;
        String statusText;
        int computeBoardHash() { return board != null ? board.computeHash() : 0; }
    }

    private static class BoardSnapshot {
        int[][] gridToIndex;
        int[] atoms;
        int[] maxAtomsArr;
        TrainingPlayer[] owners;
        int[][] explosionTargetsArr;
        int[] atomMaskArr;
        int activeCellCount;
        int xCell, yCell;

        BoardSnapshot(FastTrainingBoard b) {
            this.xCell = Settings.SettingsCell.xCell;
            this.yCell = Settings.SettingsCell.yCell;
            if (b.gridToIndex != null) {
                this.gridToIndex = new int[b.gridToIndex.length][b.gridToIndex[0].length];
                for (int i = 0; i < b.gridToIndex.length; i++) System.arraycopy(b.gridToIndex[i], 0, this.gridToIndex[i], 0, b.gridToIndex[i].length);
            }
            this.atoms = b.atoms != null ? b.atoms.clone() : null;
            this.maxAtomsArr = b.maxAtomsArr != null ? b.maxAtomsArr.clone() : null;
            this.owners = b.owners != null ? b.owners.clone() : null;
            if (b.explosionTargetsArr != null) {
                this.explosionTargetsArr = new int[b.explosionTargetsArr.length][];
                for (int i = 0; i < b.explosionTargetsArr.length; i++) if (b.explosionTargetsArr[i] != null) this.explosionTargetsArr[i] = b.explosionTargetsArr[i].clone();
            }
            this.atomMaskArr = b.atomMaskArr != null ? b.atomMaskArr.clone() : null;
            this.activeCellCount = b.activeCellCount;
        }

        int computeHash() {
            int h = Arrays.hashCode(atoms);
            h = h * 31 + Arrays.hashCode(maxAtomsArr);
            h = h * 31 + Arrays.hashCode(atomMaskArr);
            return h;
        }
    }

    // =====================================================================
    // TAB 1: Dashboard
    // =====================================================================

    private class DashboardPanel extends JPanel {
        private int computedHeight = 950;

        DashboardPanel() {
            setBackground(BG_DARK);
        }

        @Override
        public Dimension getPreferredSize() {
            return new Dimension(getWidth(), computedHeight);
        }

        @Override
        protected void paintComponent(Graphics g) {
            super.paintComponent(g);
            Graphics2D g2 = (Graphics2D) g;
            g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            g2.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_LCD_HRGB);

            UiSnapshot s = currentSnapshot;
            int dispEpisode = s != null ? s.currentEpisode : currentEpisode;
            double dispHighest = s != null ? s.highestReward : highestReward;
            String dispLastSaved = s != null ? s.lastSavedEp : lastSavedEp;
            String dispBestSaved = s != null ? s.bestSavedEp : bestSavedEp;
            int dispProgress = s != null ? s.progressCurrent : progressCurrent;
            int dispMax = s != null ? s.maxEpisodes : maxEpisodes;
            FastTrainingBoard boardForDraw = currentBoard;

            int pw = getWidth();
            int pad = 16;
            int cardW = pw - pad * 2;

            int y = pad;

            // === Stats Cards Row ===
            int statW = (cardW - pad * 4) / 5;
            int statH = 80;
            drawStatCard(g2, pad, y, statW, statH, "EPISODE", String.format("%,d", dispEpisode), ACCENT_CYAN);
            drawStatCard(g2, pad + statW + pad, y, statW, statH, "HIGHEST REWARD", String.format("%,.0f", dispHighest), dispHighest >= 0 ? ACCENT_GREEN : ACCENT_RED);
            drawStatCard(g2, pad + (statW + pad) * 2, y, statW, statH, "LAST SAVED", dispLastSaved, ACCENT_ORANGE);
            drawStatCard(g2, pad + (statW + pad) * 3, y, statW, statH, "BEST SAVED", dispBestSaved, new Color(255, 215, 0));
            drawStatCard(g2, pad + (statW + pad) * 4, y, statW, statH, "PROGRESS", String.format("%.1f%%", (dispEpisode / (double) Math.max(1, dispMax)) * 100), ACCENT_PINK);

            y += statH + pad;

            // === Progress Bar ===
            drawCardBackground(g2, pad, y, cardW, 30);
            double pct = progressCurrent / (double) Math.max(1, maxEpisodes);
            int barW = (int) ((cardW - 8) * pct);
            GradientPaint gp = new GradientPaint(pad + 4, 0, ACCENT_CYAN, pad + 4 + barW, 0, ACCENT_PINK);
            g2.setPaint(gp);
            g2.fillRoundRect(pad + 4, y + 4, barW, 22, 8, 8);
            g2.setFont(FONT_MONO_SM);
            g2.setColor(TEXT_PRIMARY);
            String pctStr = String.format("%.1f%%", pct * 100);
            int pctW = g2.getFontMetrics().stringWidth(pctStr);
            g2.drawString(pctStr, pad + cardW / 2 - pctW / 2, y + 20);

            y += 30 + pad;

            boolean trainingOnly = trainer != null && trainer.main != null && trainer.main.TrainingOnlyMode;

            if (!trainingOnly) {
                // === Row: Live Board + Top 5 Moves + Worker Stats + Active Players ===
                int quarterW = (cardW - pad * 3) / 4;

                // Live Board Card
                drawCardBackground(g2, pad, y, quarterW, 300);
                drawSectionTitle(g2, "Live Game Board", pad + 12, y + 22, ACCENT_CYAN);
                if (boardForDraw != null) {
                    drawMiniBoard(g2, pad + 12, y + 36, quarterW - 24, 250);
                } else {
                    g2.setFont(FONT_LABEL);
                    g2.setColor(TEXT_DIM);
                    g2.drawString("Waiting for board data...", pad + 30, y + 150);
                }

                // Top Moves Card
                int movesX = pad + quarterW + pad;
                drawCardBackground(g2, movesX, y, quarterW, 300);
                drawSectionTitle(g2, "Top Considered Moves", movesX + 12, y + 22, ACCENT_GREEN);
                drawTopMoves(g2, movesX + 12, y + 40, quarterW - 24, 250);

                // Thread Stats Card
                int statsX = movesX + quarterW + pad;
                drawCardBackground(g2, statsX, y, quarterW, 300);
                drawSectionTitle(g2, "Active Worker Threads", statsX + 12, y + 22, ACCENT_ORANGE);
                drawWorkerStats(g2, statsX + 12, y + 40, quarterW - 24, 250);

                // Active Players Card
                int playersX = statsX + quarterW + pad;
                drawCardBackground(g2, playersX, y, quarterW, 300);
                drawSectionTitle(g2, "Active Players", playersX + 12, y + 22, ACCENT_PINK);
                drawActivePlayers(g2, playersX + 12, y + 40, quarterW - 24, 250, boardForDraw);

                y += 300 + pad;

                // === Reward Performance Graph ===
                drawCardBackground(g2, pad, y, cardW, 220);
                drawSectionTitle(g2, "\u25B2 Reward Performance (Last 200 Episodes)", pad + 12, y + 22, ACCENT_PINK);
                drawRewardGraph(g2, pad + 12, y + 36, cardW - 24, 170);

                y += 220 + pad;

                // === Win Rate Graph ===
                drawCardBackground(g2, pad, y, cardW, 200);
                drawSectionTitle(g2, "\u25CF Win Rate Tracker", pad + 12, y + 22, ACCENT_ORANGE);
                drawWinRateGraph(g2, pad + 12, y + 36, cardW - 24, 150);

                y += 200 + pad;
            } else {
                // Thread Stats Card (Full Width)
                drawCardBackground(g2, pad, y, cardW, 300);
                drawSectionTitle(g2, "\u2699 Active Worker Threads", pad + 12, y + 22, ACCENT_ORANGE);
                drawWorkerStats(g2, pad + 12, y + 40, cardW - 24, 250);

                y += 300 + pad;
            }

            if (computedHeight != y) {
                computedHeight = y;
                SwingUtilities.invokeLater(() -> revalidate());
            }
        }

        private void drawStatCard(Graphics2D g2, int x, int y, int w, int h, String label, String value, Color accent) {
            // Card bg with subtle accent gradient at top
            drawCardBackground(g2, x, y, w, h);
            g2.setColor(new Color(accent.getRed(), accent.getGreen(), accent.getBlue(), 15));
            g2.fillRoundRect(x, y, w, h, 12, 12);

            // Accent line at top
            g2.setColor(accent);
            g2.fillRoundRect(x + 8, y + 4, w - 16, 3, 2, 2);

            // Label
            g2.setFont(FONT_STAT_SM);
            g2.setColor(TEXT_SECONDARY);
            g2.drawString(label, x + 12, y + 28);

            // Value
            g2.setFont(FONT_STAT);
            g2.setColor(TEXT_PRIMARY);
            // Truncate if too wide
            String display = value;
            if (g2.getFontMetrics().stringWidth(display) > w - 24) {
                g2.setFont(new Font("Consolas", Font.BOLD, 16));
            }
            g2.drawString(display, x + 12, y + 60);
        }

        private void drawTopMoves(Graphics2D g2, int x, int y, int w, int h) {
            double[][] acts = currentDisplayActs;
            if (acts == null || acts.length == 0) {
                g2.setFont(FONT_LABEL);
                g2.setColor(TEXT_DIM);
                g2.drawString("Waiting for neural output...", x + 10, y + 40);
                return;
            }
            double[] output = acts[acts.length - 1];
            if (output == null) return;

            // Gather and sort
            int[][] indexed = new int[output.length][1];
            double[] sorted = new double[output.length];
            int count = 0;
            for (int i = 0; i < output.length; i++) {
                if (!Double.isNaN(output[i])) {
                    indexed[count][0] = i;
                    sorted[count] = output[i];
                    count++;
                }
            }
            // Simple selection of top 5
            for (int i = 0; i < Math.min(5, count); i++) {
                for (int j = i + 1; j < count; j++) {
                    if (sorted[j] > sorted[i]) {
                        double tmpD = sorted[i]; sorted[i] = sorted[j]; sorted[j] = tmpD;
                        int tmpI = indexed[i][0]; indexed[i][0] = indexed[j][0]; indexed[j][0] = tmpI;
                    }
                }
            }

            int maxBars = Math.min(5, count);
            if (maxBars == 0) return;
            double maxQ = sorted[0];
            double minQ = sorted[Math.min(maxBars - 1, count - 1)];
            double range = Math.max(0.01, maxQ - Math.min(0, minQ));

            int barH = 28;
            int spacing = 8;
            int barAreaW = w - 180;

            for (int i = 0; i < maxBars; i++) {
                int moveIdx = indexed[i][0];
                double qVal = sorted[i];
                int rx = moveIdx % 17;
                int ry = moveIdx / 17;

                int by = y + 10 + i * (barH + spacing);
                boolean isChosen = moveIdx == chosenMove;

                // Rank badge
                g2.setFont(new Font("Segoe UI", Font.BOLD, 14));
                Color rankColor = isChosen ? ACCENT_GREEN : TEXT_SECONDARY;
                g2.setColor(rankColor);
                g2.drawString("#" + (i + 1), x, by + 20);

                // Coordinate label
                g2.setFont(FONT_MONO);
                g2.setColor(isChosen ? ACCENT_GREEN : TEXT_PRIMARY);
                g2.drawString(String.format("(%2d,%2d)", rx, ry), x + 30, by + 20);

                // Bar background
                int barX = x + 100;
                g2.setColor(BG_CARD_ALT);
                g2.fillRoundRect(barX, by + 2, barAreaW, barH - 4, 6, 6);

                // Bar fill
                double pct = (qVal - Math.min(0, minQ)) / range;
                pct = Math.max(0, Math.min(1, pct));
                int fillW = (int) (barAreaW * pct);
                if (isChosen) {
                    GradientPaint gp = new GradientPaint(barX, 0, ACCENT_GREEN, barX + fillW, 0, ACCENT_CYAN);
                    g2.setPaint(gp);
                } else {
                    g2.setColor(new Color(ACCENT_CYAN.getRed(), ACCENT_CYAN.getGreen(), ACCENT_CYAN.getBlue(), 140));
                }
                g2.fillRoundRect(barX, by + 2, fillW, barH - 4, 6, 6);

                // Chosen move marker
                if (isChosen) {
                    g2.setColor(ACCENT_GREEN);
                    g2.setStroke(new BasicStroke(2));
                    g2.drawRoundRect(barX - 1, by + 1, barAreaW + 1, barH - 3, 6, 6);
                    g2.setStroke(new BasicStroke(1));
                }

                // Q-value label
                g2.setFont(FONT_MONO_SM);
                g2.setColor(TEXT_PRIMARY);
                g2.drawString(String.format("%.2f", qVal), barX + barAreaW + 8, by + 18);
            }
        }

        private void drawWorkerStats(Graphics2D g2, int x, int y, int w, int h) {
            if (workerStats == null || workerStats.isEmpty()) {
                g2.setFont(FONT_LABEL);
                g2.setColor(TEXT_DIM);
                g2.drawString("Waiting for worker data...", x + 20, y + h / 2);
                return;
            }

            int rowH = 26;
            int numWorkers = Math.min(workerStats.size(), h / rowH - 1);
            
            int col1 = x + 5;
            int col2 = x + w / 3;
            int col3 = x + w * 2 / 3;

            g2.setFont(FONT_LABEL);
            g2.setColor(TEXT_SECONDARY);
            g2.drawString("WORKER", col1, y + 15);
            g2.drawString("LOCAL EP", col2, y + 15);
            g2.drawString("LAST REWARD", col3, y + 15);
            
            g2.setColor(BORDER_SUBTLE);
            g2.drawLine(x, y + 20, x + w, y + 20);

            g2.setFont(FONT_MONO_SM);
            for (int i = 0; i < numWorkers; i++) {
                Trainer.WorkerStats stat = workerStats.get(i);
                int rowY = y + 42 + (i * rowH);
                
                if (i % 2 == 0) {
                    g2.setColor(new Color(255, 255, 255, 5));
                    g2.fillRect(x, rowY - 18, w, rowH);
                }
                
                g2.setColor(TEXT_PRIMARY);
                g2.drawString("T-" + stat.id, col1, rowY);
                
                g2.setColor(ACCENT_CYAN);
                g2.drawString(String.format("%,d", stat.localEpisodes), col2, rowY);
                
                g2.setColor(stat.lastReward >= 0 ? ACCENT_GREEN : ACCENT_RED);
                g2.drawString(String.format("%,.0f", stat.lastReward), col3, rowY);
            }
        }

        private void drawActivePlayers(Graphics2D g2, int x, int y, int w, int h, FastTrainingBoard board) {
            if (board == null) {
                g2.setFont(FONT_LABEL);
                g2.setColor(TEXT_DIM);
                g2.drawString("Waiting for data...", x + 20, y + h / 2);
                return;
            }

            int rowH = 26;
            
            int col1 = x + 5;
            int col2 = x + w / 2;
            int col3 = x + w * 3 / 4;

            g2.setFont(FONT_LABEL);
            g2.setColor(TEXT_SECONDARY);
            g2.drawString("PLAYER", col1, y + 15);
            g2.drawString("TYPE", col2, y + 15);
            g2.drawString("CELLS", col3, y + 15);
            
            g2.setColor(BORDER_SUBTLE);
            g2.drawLine(x, y + 20, x + w, y + 20);

            g2.setFont(FONT_MONO_SM);
            
            int drawIndex = 0;
            for (DataSystem.Data.TrainingPlayer p : DataSystem.Data.TrainingPlayer.values()) {
                if (p == DataSystem.Data.TrainingPlayer.Dead) continue;
                if (!board.isPlayerInGame[p.ordinal()]) continue;
                
                int rowY = y + 42 + (drawIndex * rowH);
                
                if (drawIndex % 2 == 0) {
                    g2.setColor(new Color(255, 255, 255, 5));
                    g2.fillRect(x, rowY - 18, w, rowH);
                }
                
                g2.setColor(TEXT_PRIMARY);
                g2.drawString(p.name(), col1, rowY);
                
                String displayType = p.botType.name();
                if (trainer != null && !trainer.selfPlayMode && p != DataSystem.Data.TrainingPlayer.Player1 && p.botType == DataSystem.Data.BotType.EVO) {
                    displayType = "GEM3 (Frcd)";
                    g2.setColor(ACCENT_RED);
                } else {
                    g2.setColor(ACCENT_ORANGE);
                }
                
                g2.drawString(displayType, col2, rowY);
                
                g2.setColor(ACCENT_CYAN);
                g2.drawString(String.format("%,d", board.cellCounts[p.ordinal()]), col3, rowY);
                
                drawIndex++;
            }
        }

        private void drawRewardGraph(Graphics2D g2, int x, int y, int w, int h) {
            List<Double> history;
            List<Double> avgHistory;
            synchronized (rewardHistory) {
                history = new ArrayList<>(rewardHistory);
                avgHistory = new ArrayList<>(movingAvgHistory);
            }
            if (history.isEmpty()) {
                g2.setFont(FONT_LABEL);
                g2.setColor(TEXT_DIM);
                g2.drawString("Collecting reward data...", x + 20, y + h / 2);
                return;
            }

            // Background
            g2.setColor(BG_CARD_ALT);
            g2.fillRoundRect(x, y, w, h, 8, 8);

            double minR = Double.MAX_VALUE, maxR = -Double.MAX_VALUE;
            for (double r : history) { if (r < minR) minR = r; if (r > maxR) maxR = r; }
            for (double r : avgHistory) { if (r < minR) minR = r; if (r > maxR) maxR = r; }
            if (maxR == minR) { maxR += 1; minR -= 1; }
            
            // Add 10% padding to top and bottom
            double rangePad = (maxR - minR) * 0.1;
            minR -= rangePad;
            maxR += rangePad;
            
            double range = maxR - minR;

            // Grid lines
            g2.setColor(new Color(40, 40, 55));
            for (int i = 0; i <= 4; i++) {
                int gy = y + (int)(h * i / 4.0);
                g2.drawLine(x, gy, x + w, gy);
            }

            // Zero line
            if (minR < 0 && maxR > 0) {
                int zy = y + h - (int)((0 - minR) / range * h);
                g2.setColor(new Color(80, 40, 40));
                g2.setStroke(new BasicStroke(1, BasicStroke.CAP_BUTT, BasicStroke.JOIN_MITER, 10, new float[]{4, 4}, 0));
                g2.drawLine(x, zy, x + w, zy);
                g2.setStroke(new BasicStroke(1));
            }

            // Raw reward line (dim)
            g2.setColor(new Color(ACCENT_PINK.getRed(), ACCENT_PINK.getGreen(), ACCENT_PINK.getBlue(), 80));
            g2.setStroke(new BasicStroke(1));
            for (int i = 0; i < history.size() - 1; i++) {
                int x1 = x + (int)(i * w / (double)(history.size() - 1));
                int y1 = y + h - (int)((history.get(i) - minR) / range * h);
                int x2 = x + (int)((i + 1) * w / (double)(history.size() - 1));
                int y2 = y + h - (int)((history.get(i + 1) - minR) / range * h);
                g2.drawLine(x1, y1, x2, y2);
            }

            // Moving average line (bright)
            if (avgHistory.size() > 1) {
                g2.setColor(ACCENT_PINK);
                g2.setStroke(new BasicStroke(2.5f));
                double avgMin = minR, avgMax = maxR;
                for (int i = 0; i < avgHistory.size() - 1; i++) {
                    int x1 = x + (int)(i * w / (double)(avgHistory.size() - 1));
                    int y1 = y + h - (int)((avgHistory.get(i) - minR) / range * h);
                    int x2 = x + (int)((i + 1) * w / (double)(avgHistory.size() - 1));
                    int y2 = y + h - (int)((avgHistory.get(i + 1) - minR) / range * h);
                    g2.drawLine(x1, y1, x2, y2);
                }
                g2.setStroke(new BasicStroke(1));
            }

            // Legend
            g2.setFont(FONT_MONO_SM);
            int legendX = x + w - 160;
            g2.setColor(new Color(ACCENT_PINK.getRed(), ACCENT_PINK.getGreen(), ACCENT_PINK.getBlue(), 80));
            g2.fillRect(legendX, y + 6, 12, 3);
            g2.setColor(TEXT_SECONDARY);
            g2.drawString("Raw", legendX + 16, y + 12);
            g2.setColor(ACCENT_PINK);
            g2.fillRect(legendX + 60, y + 6, 12, 3);
            g2.setColor(TEXT_SECONDARY);
            g2.drawString("Avg(20)", legendX + 76, y + 12);

            // Axis labels
            g2.setColor(TEXT_DIM);
            g2.drawString(String.format("%.0f", maxR), x + w + 4, y + 12);
            g2.drawString(String.format("%.0f", minR), x + w + 4, y + h);
        }

        private void drawWinRateGraph(Graphics2D g2, int x, int y, int w, int h) {
            List<Boolean> safeHistory;
            if (trainer == null) {
                g2.setFont(FONT_LABEL);
                g2.setColor(TEXT_DIM);
                g2.drawString("No trainer connected", x + 20, y + h / 2);
                return;
            }
            synchronized (trainer.winHistory) {
                safeHistory = new ArrayList<>(trainer.winHistory);
            }
            if (safeHistory.isEmpty()) {
                g2.setFont(FONT_LABEL);
                g2.setColor(TEXT_DIM);
                g2.drawString("Waiting for match outcomes...", x + 20, y + h / 2);
                return;
            }

            g2.setColor(BG_CARD_ALT);
            g2.fillRoundRect(x, y, w, h, 8, 8);

            List<Double> winRates;
            synchronized (trainer.winHistory) {
                winRates = new ArrayList<>(trainer.winRateEmaHistory);
            }

            // 50% reference line
            int midY = y + h / 2;
            g2.setColor(new Color(60, 60, 80));
            g2.setStroke(new BasicStroke(1, BasicStroke.CAP_BUTT, BasicStroke.JOIN_MITER, 10, new float[]{4, 4}, 0));
            g2.drawLine(x, midY, x + w, midY);
            g2.setStroke(new BasicStroke(1));
            g2.setFont(FONT_MONO_SM);
            g2.setColor(TEXT_DIM);
            g2.drawString("50%", x + w + 4, midY + 4);

            // Win/loss bar ticks at bottom
            int tickH = 6;
            int tickW = Math.max(1, w / Math.max(1, safeHistory.size()));
            for (int i = 0; i < safeHistory.size(); i++) {
                int tx = x + (int)(i * w / (double) safeHistory.size());
                g2.setColor(safeHistory.get(i) ? new Color(0, 200, 100, 120) : new Color(200, 50, 50, 120));
                g2.fillRect(tx, y + h - tickH, Math.max(1, tickW), tickH);
            }

            // Win rate line (EMA)
            if (winRates.size() > 1) {
                g2.setColor(ACCENT_ORANGE);
                g2.setStroke(new BasicStroke(2.5f));
                for (int i = 0; i < winRates.size() - 1; i++) {
                    int x1 = x + (int)(i * w / (double)(winRates.size() - 1));
                    int y1 = y + h - tickH - (int)(winRates.get(i) * (h - tickH));
                    int x2 = x + (int)((i + 1) * w / (double)(winRates.size() - 1));
                    int y2 = y + h - tickH - (int)(winRates.get(i + 1) * (h - tickH));
                    g2.drawLine(x1, y1, x2, y2);
                }
                g2.setStroke(new BasicStroke(1));
            }

            // Current win rate text
            if (!winRates.isEmpty()) {
                double currentWR = winRates.get(winRates.size() - 1) * 100;
                g2.setFont(new Font("Consolas", Font.BOLD, 14));
                g2.setColor(currentWR >= 50 ? ACCENT_GREEN : ACCENT_RED);
                g2.drawString(String.format("Win Rate: %.1f%%", currentWR), x + 10, y + 18);
            }
        }
    }

    // =====================================================================
    // TAB 2: Strategic Vision
    // =====================================================================

    private class StrategicVisionPanel extends JPanel {
        private int computedHeight = 900;
        private static final String[] CHANNEL_NAMES = {
            "My Fill Level", "Enemy Fill Level", "Pressure", "Vacancy",
            "Threat", "Opportunity", "Chain Potential", "Territory",
            "Cell Capacity", "Valid Moves"
        };
        private static final Color[] CHANNEL_COLORS = {
            ACCENT_GREEN, ACCENT_RED, ACCENT_ORANGE, new Color(100, 150, 255),
            new Color(255, 50, 80), new Color(255, 200, 0), new Color(0, 255, 180),
            new Color(120, 120, 255), new Color(180, 180, 200), new Color(0, 200, 100)
        };

        StrategicVisionPanel() {
            setBackground(BG_DARK);
        }

        @Override
        public Dimension getPreferredSize() {
            return new Dimension(getWidth(), computedHeight);
        }

        @Override
        protected void paintComponent(Graphics g) {
            super.paintComponent(g);
            Graphics2D g2 = (Graphics2D) g;
            g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            g2.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_LCD_HRGB);

            if (currentBoard == null) {
                g2.setFont(FONT_LABEL);
                g2.setColor(TEXT_DIM);
                g2.drawString("Waiting for board data...", 30, 40);
                return;
            }

            int pad = 16;
            int pw = getWidth();
            int y = pad;

            // === Live Board (large) ===
            int boardCardW = pw - pad * 2;
            int boardCardH = 320;
            drawCardBackground(g2, pad, y, boardCardW, boardCardH);
            drawSectionTitle(g2, "\u25A0 Live Game Board — Strategic Overlay", pad + 12, y + 22, ACCENT_CYAN);
            drawMiniBoard(g2, pad + 12, y + 36, boardCardW - 24, boardCardH - 50);
            y += boardCardH + pad;

            // === Channel Heatmaps (2 rows of 5) ===
            drawSectionTitle(g2, "\u25A6 Input Channels — What the AI Sees", pad, y, ACCENT_GREEN);
            y += 20;

            int cols = 5;
            int channelPad = 8;
            int channelCardW = (pw - pad * 2 - channelPad * (cols - 1)) / cols;
            int xCells = Settings.SettingsCell.xCell;
            int yCells = Settings.SettingsCell.yCell;
            int cellSize = Math.max(6, (channelCardW - 24) / xCells);
            int channelCardH = cellSize * yCells + 46;

            // Build input data
            double[][] channelData = extractChannels();

            for (int ch = 0; ch < 10; ch++) {
                int col = ch % cols;
                int row = ch / cols;
                int cx = pad + col * (channelCardW + channelPad);
                int cy = y + row * (channelCardH + channelPad);

                drawCardBackground(g2, cx, cy, channelCardW, channelCardH);

                // Channel title
                g2.setFont(FONT_MONO_SM);
                g2.setColor(CHANNEL_COLORS[ch]);
                g2.drawString("Ch" + ch + ": " + CHANNEL_NAMES[ch], cx + 6, cy + 14);

                // Heatmap
                if (channelData != null) {
                    drawChannelHeatmap(g2, channelData[ch], cx + 6, cy + 22, cellSize, CHANNEL_COLORS[ch]);
                }
            }

            y += 2 * (channelCardH + channelPad) + pad;

            if (computedHeight != y) {
                computedHeight = y;
                SwingUtilities.invokeLater(() -> revalidate());
            }
        }

        private double[][] extractChannels() {
            UiSnapshot s = currentSnapshot;
            BoardSnapshot b = s != null ? s.board : null;
            if (b == null && currentBoard == null) return null;
            double[][] channels = new double[10][17 * 17];

            TrainingPlayer perspective = TrainingPlayer.Player1;
            int[] vMoves;
            boolean[] isValidArr;
            if (b != null) {
                // Recreate valid moves from snapshot is not available; mark all as valid
                vMoves = new int[0];
                isValidArr = new boolean[b.atoms.length];
                for (int i = 0; i < isValidArr.length; i++) isValidArr[i] = true;
            } else {
                vMoves = currentBoard.getValidMoveIndices(perspective);
                isValidArr = new boolean[currentBoard.activeCellCount];
                for (int v : vMoves) isValidArr[v] = true;
            }

            for (int yy = 0; yy < 17; yy++) {
                for (int xx = 0; xx < 17; xx++) {
                    int gridIdx = yy * 17 + xx;
                    int cellIdx = (b != null) ? b.gridToIndex[xx][yy] : currentBoard.gridToIndex[xx][yy];

                    if (cellIdx != -1) {
                        int atoms = (b != null) ? b.atoms[cellIdx] : currentBoard.atoms[cellIdx];
                        int maxA = (b != null) ? b.maxAtomsArr[cellIdx] : currentBoard.maxAtomsArr[cellIdx];
                        TrainingPlayer owner = (b != null) ? b.owners[cellIdx] : currentBoard.owners[cellIdx];
                        boolean isMine = owner == perspective;
                        boolean isEnemy = owner != null && owner != perspective && owner != TrainingPlayer.Dead;
                        double fill = maxA > 0 ? (double) atoms / maxA : 0;

                        channels[0][gridIdx] = isMine ? fill : 0;
                        channels[1][gridIdx] = isEnemy ? fill : 0;
                        channels[2][gridIdx] = (atoms >= maxA - 1 && atoms > 0) ? 1.0 : 0.0;
                        channels[3][gridIdx] = maxA > 0 ? 1.0 - fill : 0;

                        int threatCount = 0, oppCount = 0, chainCount = 0;
                        int[] targets = (b != null) ? b.explosionTargetsArr[cellIdx] : currentBoard.explosionTargetsArr[cellIdx];
                        for (int adj : targets) {
                            TrainingPlayer ao = (b != null) ? b.owners[adj] : currentBoard.owners[adj];
                            if (ao != null && ao != perspective && ao != TrainingPlayer.Dead) {
                                oppCount++;
                                int adjAtoms = (b != null) ? b.atoms[adj] : currentBoard.atoms[adj];
                                int adjMax = (b != null) ? b.maxAtomsArr[adj] : currentBoard.maxAtomsArr[adj];
                                if (adjAtoms >= adjMax - 1) threatCount++;
                            }
                            if (ao == perspective) {
                                int adjAtoms = (b != null) ? b.atoms[adj] : currentBoard.atoms[adj];
                                int adjMax = (b != null) ? b.maxAtomsArr[adj] : currentBoard.maxAtomsArr[adj];
                                if (adjAtoms >= adjMax - 1) chainCount++;
                            }
                        }
                        channels[4][gridIdx] = threatCount / 8.0;
                        channels[5][gridIdx] = oppCount / 8.0;
                        channels[6][gridIdx] = chainCount / 8.0;
                        channels[7][gridIdx] = isMine ? 1.0 : (isEnemy ? -1.0 : 0.0);
                        channels[8][gridIdx] = Math.min(maxA, 8) / 8.0;
                        channels[9][gridIdx] = isValidArr[cellIdx] ? 1.0 : 0.0;
                    } else {
                        channels[7][gridIdx] = -99; // Sentinel for "not a cell"
                    }
                }
            }
            return channels;
        }

        private void drawChannelHeatmap(Graphics2D g2, double[] data, int x, int y, int cellSize, Color accent) {
            Color low = BG_CARD_ALT;
            int xCells = Settings.SettingsCell.xCell;
            int yCells = Settings.SettingsCell.yCell;

            for (int r = 0; r < yCells; r++) {
                for (int c = 0; c < xCells; c++) {
                    int idx = r * 17 + c;
                    double val = data[idx];

                    int px = x + c * cellSize;
                    int py = y + r * cellSize;

                    if (val == -99) {
                        // Not a cell
                        g2.setColor(new Color(8, 8, 12));
                        g2.fillRect(px, py, cellSize - 1, cellSize - 1);
                    } else if (val < 0) {
                        // Diverging (territory channel): negative = enemy
                        int intensity = (int)(Math.min(1, -val) * 200);
                        g2.setColor(new Color(40 + intensity, 10, 20));
                        g2.fillRect(px, py, cellSize - 1, cellSize - 1);
                    } else {
                        g2.setColor(heatColor(val, low, accent));
                        g2.fillRect(px, py, cellSize - 1, cellSize - 1);
                    }
                }
            }
        }
    }

    // =====================================================================
    // TAB 3: Neural Activity
    // =====================================================================

    private class NeuralActivityPanel extends JPanel {
        private int computedHeight = 1200;

        NeuralActivityPanel() {
            setBackground(BG_DARK);
        }

        @Override
        public Dimension getPreferredSize() {
            return new Dimension(getWidth(), computedHeight);
        }

        @Override
        protected void paintComponent(Graphics g) {
            super.paintComponent(g);
            Graphics2D g2 = (Graphics2D) g;
            g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            g2.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_LCD_HRGB);

            double[][] acts = currentDisplayActs;
            if (acts == null || acts.length < 2) {
                g2.setFont(FONT_LABEL);
                g2.setColor(TEXT_DIM);
                g2.drawString("Waiting for neural activity...", 30, 40);
                return;
            }

            int pad = 16;
            int pw = getWidth();
            int y = pad;

            // === Architecture Summary ===
            drawCardBackground(g2, pad, y, pw - pad * 2, 50);
            g2.setFont(FONT_TITLE);
            g2.setColor(ACCENT_CYAN);
            StringBuilder archStr = new StringBuilder("\u26A1 Architecture: Conv(10\u219216) \u2192 Conv(16\u219216) \u2192 ");
            if (currentBrain != null) {
                for (int i = 0; i < currentBrain.layerSizes.length; i++) {
                    archStr.append(currentBrain.layerSizes[i]);
                    if (i < currentBrain.layerSizes.length - 1) archStr.append(" \u2192 ");
                }
            }
            g2.drawString(archStr.toString(), pad + 12, y + 32);
            y += 50 + pad;

            // === Draw each layer ===
            String[] layerNames = getLayerNames();

            for (int li = 0; li < acts.length; li++) {
                if (acts[li] == null) continue;
                double[] layer = acts[li];
                int layerSize = layer.length;
                boolean isOutput = (li == acts.length - 1);

                String name = li < layerNames.length ? layerNames[li] : "Layer " + li;
                int cols, nodeSize;
                if (isOutput) { cols = 17; nodeSize = 14; }
                else if (layerSize >= 2048) { cols = 48; nodeSize = 7; }
                else if (layerSize >= 1024) { cols = 40; nodeSize = 8; }
                else if (layerSize >= 512) { cols = 32; nodeSize = 9; }
                else { cols = 17; nodeSize = 10; }

                int rows = (int) Math.ceil((double) layerSize / cols);
                int nodePad = 2;
                int cardW = pw - pad * 2;
                int cardH = rows * (nodeSize + nodePad) + 60;
                
                drawCardBackground(g2, pad, y, cardW, cardH);
                Color accent = isOutput ? ACCENT_GREEN : ACCENT_CYAN;
                drawSectionTitle(g2, name + " (" + layerSize + " neurons)", pad + 12, y + 22, accent);

                // Activation density
                int activeCount = 0;
                for (double v : layer) if (v > 0) activeCount++;
                double density = (double) activeCount / layerSize * 100;
                g2.setFont(FONT_MONO_SM);
                g2.setColor(TEXT_SECONDARY);
                g2.drawString(String.format("Active: %.1f%%", density), pad + cardW - 120, y + 20);

                // Draw density bar
                int barW = 100;
                int barH = 4;
                int barX = pad + cardW - 120;
                int barY = y + 26;
                g2.setColor(BG_CARD_ALT);
                g2.fillRect(barX, barY, barW, barH);
                g2.setColor(accent);
                g2.fillRect(barX, barY, (int)(barW * density / 100), barH);

                // Draw nodes
                int nodeY = y + 40;
                int idx = 0;
                for (int r = 0; r < rows; r++) {
                    for (int c = 0; c < cols; c++) {
                        if (idx >= layerSize) break;

                        if (isOutput) {
                            int cc = idx % 17;
                            int cr = idx / 17;
                            if (cr >= Settings.SettingsCell.yCell || cc >= Settings.SettingsCell.xCell) {
                                idx++;
                                continue;
                            }
                        }

                        double val = layer[idx];
                        int px = pad + 12 + c * (nodeSize + nodePad);
                        int py = nodeY + r * (nodeSize + nodePad);

                        // Color
                        Color fill;
                        if (Double.isNaN(val)) {
                            fill = ACCENT_RED;
                        } else if (isOutput) {
                            // Q-value: diverging green/red
                            fill = divergingColor(val / Math.max(1, Math.abs(val) * 2));
                        } else if (val > 0) {
                            int intensity = (int)(Math.min(1.0, val * 3) * 200);
                            fill = new Color(0, 20 + intensity / 2, 40 + intensity);
                        } else {
                            fill = BG_CARD_ALT;
                        }

                        g2.setColor(fill);
                        g2.fillRect(px, py, nodeSize, nodeSize);

                        // Highlight chosen move on output
                        if (isOutput && idx == chosenMove) {
                            g2.setColor(ACCENT_GREEN);
                            g2.setStroke(new BasicStroke(2));
                            g2.drawRect(px - 1, py - 1, nodeSize + 2, nodeSize + 2);
                            g2.setStroke(new BasicStroke(1));
                        }

                        // Delta border
                        if (previousActivations != null && li < previousActivations.length && previousActivations[li] != null && idx < previousActivations[li].length) {
                            double delta = val - previousActivations[li][idx];
                            if (Math.abs(delta) > 0.01) {
                                int a = Math.min(200, (int)(Math.abs(delta) * 500));
                                g2.setColor(delta > 0 ? new Color(0, 255, 100, a) : new Color(255, 80, 0, a));
                                g2.drawRect(px, py, nodeSize - 1, nodeSize - 1);
                            }
                        }

                        idx++;
                    }
                }

                y += cardH + pad;
            }

            if (computedHeight != y) {
                computedHeight = y;
                SwingUtilities.invokeLater(() -> revalidate());
            }
        }

        private String[] getLayerNames() {
            return new String[]{
                "\u25A6 Conv Output (Spatial Features)",
                "\u25C9 FC Hidden 1 (Strategy)",
                "\u25C9 FC Hidden 2 (Tactics)",
                "\u25C9 FC Hidden 3 (Reasoning)",
                "\u2605 Output (Q-Values / Decisions)"
            };
        }
    }

    // =====================================================================
    // Shared: Mini Board Drawing
    // =====================================================================

    private void drawMiniBoard(Graphics2D g2, int startX, int startY, int areaW, int areaH) {
        UiSnapshot s = currentSnapshot;
        BoardSnapshot b = s != null ? s.board : null;
        if (b == null && currentBoard == null) return;

        int xCells = (b != null) ? b.xCell : Settings.SettingsCell.xCell;
        int yCells = (b != null) ? b.yCell : Settings.SettingsCell.yCell;
        int cellSize = Math.min(areaW / xCells, areaH / yCells);
        cellSize = Math.max(8, Math.min(cellSize, 28));

        int boardHash = (b != null) ? b.computeHash() : (currentBoard != null ? Arrays.hashCode(currentBoard.atoms) : 0);
        if (miniBoardCache == null || miniBoardCacheHash != boardHash) {
            // Render into buffered image once
            int imgW = xCells * cellSize;
            int imgH = yCells * cellSize;
            BufferedImage img = new BufferedImage(imgW, imgH, BufferedImage.TYPE_INT_ARGB);
            Graphics2D ig = img.createGraphics();
            ig.setBackground(new Color(0,0,0,0));
            ig.clearRect(0,0,imgW,imgH);

            for (int xx = 0; xx < xCells; xx++) {
                for (int yy = 0; yy < yCells; yy++) {
                    int drawX = xx * cellSize;
                    int drawY = yy * cellSize;
                    int idx = -1;
                    if (b != null) {
                        idx = b.gridToIndex[xx][yy];
                    } else {
                        idx = currentBoard.gridToIndex[xx][yy];
                    }

                    if (idx == -1) {
                        ig.setColor(new Color(6, 6, 10));
                        ig.fillRoundRect(drawX, drawY, cellSize - 1, cellSize - 1, 3, 3);
                        continue;
                    }

                    int maxA = (b != null) ? b.maxAtomsArr[idx] : currentBoard.maxAtomsArr[idx];
                    int capShade = 16 + Math.min(20, maxA * 3);
                    ig.setColor(new Color(capShade, capShade, capShade + 10));
                    ig.fillRoundRect(drawX, drawY, cellSize - 1, cellSize - 1, 3, 3);

                    int count = (b != null) ? b.atoms[idx] : currentBoard.atoms[idx];
                    TrainingPlayer owner = (b != null) ? b.owners[idx] : currentBoard.owners[idx];

                    if (count > 0 && count >= maxA - 1) {
                        Color ownerColor = owner != null && owner != TrainingPlayer.Dead ? owner.color : Color.GRAY;
                        ig.setColor(new Color(ownerColor.getRed(), ownerColor.getGreen(), ownerColor.getBlue(), 40));
                        ig.fillRoundRect(drawX - 1, drawY - 1, cellSize + 1, cellSize + 1, 5, 5);
                        ig.setColor(new Color(ownerColor.getRed(), ownerColor.getGreen(), ownerColor.getBlue(), 100));
                        ig.drawRoundRect(drawX, drawY, cellSize - 2, cellSize - 2, 3, 3);
                    }

                    if (count > 0) {
                        java.util.List<TrainingPlayer> presentPlayers = new java.util.ArrayList<>();
                        int mask = (b != null) ? b.atomMaskArr[idx] : currentBoard.atomMaskArr[idx];
                        for (TrainingPlayer p : TrainingPlayer.values()) {
                            if (p != TrainingPlayer.Dead && (mask & (1 << p.ordinal())) != 0) presentPlayers.add(p);
                        }
                        if (presentPlayers.isEmpty()) {
                            if (owner != null) presentPlayers.add(owner);
                            else presentPlayers.add(TrainingPlayer.Dead);
                        }

                        double centerX = drawX + cellSize / 2.0;
                        double centerY = drawY + cellSize / 2.0;
                        double atomR = Math.max(2, cellSize / 6.0);
                        double dist = cellSize / 4.5;

                        if (count == 1) {
                            ig.setColor(presentPlayers.get(0).color);
                            ig.fillOval((int)(centerX - atomR), (int)(centerY - atomR), (int)(atomR * 2), (int)(atomR * 2));
                        } else {
                            double angleInc = 360.0 / count;
                            for (int i = 0; i < Math.min(count, maxA); i++) {
                                ig.setColor(presentPlayers.get(i % presentPlayers.size()).color);
                                double rad = Math.toRadians(90 + i * angleInc);
                                double ax = centerX + dist * Math.cos(rad);
                                double ay = centerY - dist * Math.sin(rad);
                                ig.fillOval((int)(ax - atomR), (int)(ay - atomR), (int)(atomR * 2), (int)(atomR * 2));
                            }
                        }
                    }

                    ig.setColor(new Color(40, 40, 55, 60));
                    ig.drawRoundRect(drawX, drawY, cellSize - 1, cellSize - 1, 3, 3);
                }
            }

            ig.dispose();
            miniBoardCache = img;
            miniBoardCacheHash = boardHash;
        }

        // Draw cached image scaled
        if (miniBoardCache != null) {
            g2.drawImage(miniBoardCache, startX, startY, xCells * cellSize, yCells * cellSize, null);
        }

        // Chosen move highlight (draw on top)
        int chosen = (s != null) ? s.chosenMove : chosenMove;
        if (chosen >= 0 && chosen < 289) {
            int cx = chosen % 17;
            int cy = chosen / 17;
            if (cx < xCells && cy < yCells) {
                int drawX = startX + cx * cellSize;
                int drawY = startY + cy * cellSize;
                g2.setColor(ACCENT_GREEN);
                g2.setStroke(new BasicStroke(2));
                g2.drawRoundRect(drawX - 1, drawY - 1, cellSize + 1, cellSize + 1, 4, 4);
                g2.setStroke(new BasicStroke(1));
                g2.setFont(FONT_MONO_SM);
                g2.setColor(ACCENT_GREEN);
                g2.drawString("\u25B6", drawX + cellSize + 2, drawY + cellSize / 2 + 4);
            }
        }
    }
}
