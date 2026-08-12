package MachineLearningSystem;

import javax.swing.*;
import java.awt.*;
import java.util.Arrays;

/**
 * A Real-time Heatmap Visualizer and Command Center for the Neural Network.
 * Displays node activations, training progress, and a live mini-board.
 */
public class BrainVisualizerUI extends JFrame {

    private HeatmapPanel panel;
    private NeuralNet currentBrain;
    private double[][] previousActivations;
    private double[][] previousDNA;
    private boolean isTrainingMode = false;
    private int chosenMove = -1;
    
    // Unified Trainer UI Components
    private JLabel genLabel;
    private JLabel popLabel;
    private JLabel bestScoreLabel;
    private JLabel statusLabel;
    private JLabel lastSavedLabel;
    private JProgressBar progressBar;
    private FastTrainingBoard currentBoard;
    private Trainer trainer;

    public BrainVisualizerUI() {
        this(null);
    }

    public BrainVisualizerUI(Trainer trainer) {
        this.trainer = trainer;
        setTitle("Evo Unified Command Center");
        setSize(1000, 950);
        setDefaultCloseOperation(JFrame.DISPOSE_ON_CLOSE);
        setLocation(50, 50);

        if (trainer != null) {
            addWindowListener(new java.awt.event.WindowAdapter() {
                @Override
                public void windowClosing(java.awt.event.WindowEvent windowEvent) {
                    trainer.stopTraining();
                }
            });
        }

        setLayout(new BorderLayout());

        // Setup Top Stats Panel
        JPanel statsPanel = new JPanel(new GridLayout(2, 3, 10, 10));
        statsPanel.setBackground(new Color(20, 20, 20));
        statsPanel.setBorder(BorderFactory.createEmptyBorder(10, 10, 10, 10));

        Font font = new Font("Consolas", Font.BOLD, 16);
        Color textColor = new Color(0, 255, 150);

        genLabel = createLabel("Episode: 0", font, textColor);
        popLabel = createLabel("Progress: 0/0", font, textColor);
        bestScoreLabel = createLabel("Last Reward: 0", font, textColor);
        statusLabel = createLabel("Status: Initializing...", font, textColor);
        lastSavedLabel = createLabel("Last Saved: Never", font, new Color(150, 150, 150));
        
        progressBar = new JProgressBar();
        progressBar.setForeground(new Color(0, 150, 255));
        progressBar.setBackground(new Color(50, 50, 50));
        progressBar.setStringPainted(true);
        progressBar.setBorderPainted(false);
        progressBar.setFont(new Font("Consolas", Font.BOLD, 14));

        statsPanel.add(genLabel);
        statsPanel.add(popLabel);
        statsPanel.add(bestScoreLabel);
        statsPanel.add(statusLabel);
        statsPanel.add(progressBar);
        statsPanel.add(lastSavedLabel);

        add(statsPanel, BorderLayout.NORTH);

        // Setup Main Visualizer Panel
        panel = new HeatmapPanel();
        
        JScrollPane scrollPane = new JScrollPane(panel);
        scrollPane.getVerticalScrollBar().setUnitIncrement(16);
        scrollPane.setHorizontalScrollBarPolicy(ScrollPaneConstants.HORIZONTAL_SCROLLBAR_NEVER);
        scrollPane.setVerticalScrollBarPolicy(ScrollPaneConstants.VERTICAL_SCROLLBAR_AS_NEEDED);
        add(scrollPane, BorderLayout.CENTER);
    }

    private JLabel createLabel(String text, Font font, Color color) {
        JLabel label = new JLabel(text, SwingConstants.CENTER);
        label.setFont(font);
        label.setForeground(color);
        return label;
    }

    public void updateGeneration(int gen) {
        SwingUtilities.invokeLater(() -> { if (genLabel != null) genLabel.setText("Episode: " + gen); });
    }

    public void updatePopulationProgress(int current, int total) {
        SwingUtilities.invokeLater(() -> {
            if (popLabel != null) popLabel.setText("Training Progress: " + current + " / " + total);
            if (progressBar != null) {
                progressBar.setMaximum(total);
                progressBar.setValue(current);
                progressBar.setString(current + " / " + total);
            }
        });
    }

    private final java.util.List<Double> rewardHistory = new java.util.ArrayList<>();

    public void updateBestFitness(double score) {
        SwingUtilities.invokeLater(() -> { 
            if (bestScoreLabel != null) bestScoreLabel.setText(String.format("Last Reward: %.2f", score)); 
            synchronized (rewardHistory) {
                rewardHistory.add(score);
                if (rewardHistory.size() > 100) {
                    rewardHistory.remove(0);
                }
            }
        });
    }

    public void updateStatus(String status) {
        SwingUtilities.invokeLater(() -> { if (statusLabel != null) statusLabel.setText("Status: " + status); });
    }

    private double[][] currentDisplayActs;

    public void showNotification(String msg) {
        SwingUtilities.invokeLater(() -> {
            if (lastSavedLabel != null) {
                lastSavedLabel.setText("Last Brain Saved: Episode " + msg);
            }
        });
    }

    public void update(NeuralNet brain, int chosenMove, boolean isTrainingMode, FastTrainingBoard board) {
        this.currentBoard = board;
        this.isTrainingMode = isTrainingMode;
        if (isTrainingMode) {
            if (brain != null) {
                this.previousDNA = extractDNA(brain);
            }
        } else {
            if (this.currentDisplayActs != null) {
                this.previousActivations = this.currentDisplayActs;
            }
            if (brain != null && brain.lastActivations != null) {
                this.currentDisplayActs = new double[brain.lastActivations.length][];
                for (int i = 0; i < brain.lastActivations.length; i++) {
                    if (brain.lastActivations[i] != null) {
                        this.currentDisplayActs[i] = brain.lastActivations[i].clone();
                    }
                }
            }
        }
        
        this.currentBrain = brain;
        this.chosenMove = chosenMove;
        if (!isVisible()) {
            setVisible(true);
        }
        panel.repaint();
    }

    private double[][] extractDNA(NeuralNet brain) {
        if (brain == null || brain.weights == null) return null;
        double[][] dna = new double[brain.weights.length + 1][];
        dna[0] = new double[0]; // Empty placeholder for input layer
        for (int i = 0; i < brain.weights.length; i++) {
            int layerSize = brain.biases[i].length;
            dna[i + 1] = new double[layerSize];
            for (int n = 0; n < layerSize; n++) {
                double maxVal = brain.biases[i][n];
                for (int w = 0; w < brain.weights[i][n].length; w++) {
                    if (Math.abs(brain.weights[i][n][w]) > Math.abs(maxVal)) {
                        maxVal = brain.weights[i][n][w];
                    }
                }
                dna[i + 1][n] = maxVal;
            }
        }
        return dna;
    }

    private class HeatmapPanel extends JPanel {
        public HeatmapPanel() {
            setBackground(new Color(15, 15, 20));
        }

        @Override
        protected void paintComponent(Graphics g) {
            super.paintComponent(g);
            Graphics2D g2 = (Graphics2D) g;
            g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);

            if (currentBrain == null || (currentBrain.lastActivations == null && currentDisplayActs == null)) {
                g2.setColor(Color.WHITE);
                g2.drawString("Waiting for brain activity...", 20, 30);
                return;
            }

            double[][] acts = currentDisplayActs != null ? currentDisplayActs : currentBrain.lastActivations;
            if (acts == null || acts.length < 3) return;

            double[][] displayData = acts;
            double[][] prevData = previousActivations;
            
            if (isTrainingMode) {
                displayData = extractDNA(currentBrain);
                prevData = previousDNA;
                if (displayData == null) return;
            }

            int panelWidth = getWidth(); 
            int inputCellSize = 12;
            int inputWidth = 16 * (inputCellSize + 4);
            int currentX = 20; // Anchor to the left side for scrolling
            int startY = 40;

            if (currentBoard != null) {
                drawMiniBoard(g2, currentX, startY);
                currentX += (16 * 15) + 40;
            }

            // Input layer: 17 cols * (12 size + 4 padding)
            int inputY = startY;
            if (currentBoard != null) {
                double[] trueInput = new double[1156];
                int inIdx = 0;
                for (int y = 0; y < 17; y++) {
                    for (int x = 0; x < 17; x++) {
                        int cellIdx = currentBoard.gridToIndex[x][y];
                        if (cellIdx != -1) {
                            int mask = currentBoard.atomMaskArr[cellIdx];
                            boolean myAtom = (mask & (1 << DataSystem.Data.TrainingPlayer.Player1.ordinal())) != 0;
                            boolean enemyAtom = (mask & ~(1 << DataSystem.Data.TrainingPlayer.Player1.ordinal())) != 0;
                            trueInput[inIdx++] = myAtom ? 1.0 : 0.0;
                            trueInput[inIdx++] = enemyAtom ? 1.0 : 0.0;
                            trueInput[inIdx++] = currentBoard.atoms[cellIdx] / 3.0;
                            trueInput[inIdx++] = (currentBoard.atoms[cellIdx] >= currentBoard.maxAtomsArr[cellIdx] - 1) ? 1.0 : 0.0;
                        } else {
                            inIdx += 4;
                        }
                    }
                }
                drawInputLayer(g2, trueInput, "Input Layer (Board Vision)", currentX, inputY, inputCellSize);
            }

            currentX += inputWidth + 40;

            int dense1X = currentX;
            // Hidden layers (acts[0] is now the 2312 CNN Output Layer, so we draw it as a hidden layer)
            for (int i = 0; i < displayData.length - 1; i++) {
                if (displayData[i] == null) continue;
                int layerSize = displayData[i].length;
                int cols = (layerSize >= 2048) ? 34 : ((layerSize >= 1024) ? 32 : (layerSize >= 512 ? 32 : 16));
                int rows = (int) Math.ceil((double) layerSize / cols);
                int nodeSize = (layerSize >= 512) ? 8 : 10;
                
                int hiddenWidth = cols * (nodeSize + 4);
                int hiddenY = startY;
                int drawX = currentX;
                
                if (i == 1) {
                    dense1X = currentX;
                } else if (i == 2) {
                    drawX = dense1X; // Draw below Dense 1
                    hiddenY = startY + 340; 
                }
                
                double[] prevLayer = (prevData != null && prevData.length > i) ? prevData[i] : null;
                
                String label = (i == 0) ? "CNN Spatial Output (2312)" : "Dense Hidden " + i;
                drawLayer(g2, displayData[i], prevLayer, label, drawX, hiddenY, cols, rows, nodeSize, false);
                
                if (i != 1) {
                    currentX += hiddenWidth + 40;
                }
            }

            // Output layer: 17 cols * 17 rows = 289.
            int outputY = startY;
            int lastIndex = displayData.length - 1;
            if (displayData[lastIndex] != null) {
                double[] prevOut = (prevData != null && prevData.length > lastIndex) ? prevData[lastIndex] : null;
                drawLayer(g2, displayData[lastIndex], prevOut, "Output Layer " + (isTrainingMode ? "(Weights DNA)" : "(Decision)"), currentX, outputY, 17, 17, 12, true);
            }
            
            // Draw visualizations at the bottom (Stacked vertically below the Live Board Game)
            int bottomY = startY + 280; 
            int panelX = 20;
            if (displayData[lastIndex] != null && !isTrainingMode) {
                drawQValueChart(g2, displayData[lastIndex], panelX, bottomY);
                
                bottomY += 170;
                if (trainer != null) {
                    drawWinLossGraph(g2, trainer.winHistory, panelX, bottomY);
                }
            }
            
            bottomY += 170;
            drawPerformanceGraph(g2, panelX, bottomY);
        }
        
        private void drawMiniBoard(Graphics2D g2, int startX, int startY) {
            g2.setColor(Color.WHITE);
            g2.setFont(new Font("Consolas", Font.BOLD, 14));
            g2.drawString("Live Game Board", startX, startY - 10);
            
            int cellSize = 15;
            for (int x = 0; x < 17; x++) {
                for (int y = 0; y < 17; y++) {
                    if (x >= Settings.SettingsCell.xCell || y >= Settings.SettingsCell.yCell) continue;
                    
                    int drawX = startX + x * cellSize;
                    int drawY = startY + y * cellSize;
                    
                    // Background
                    g2.setColor(new Color(30, 30, 40));
                    g2.fillRect(drawX, drawY, cellSize - 1, cellSize - 1);
                    
                    int idx = currentBoard.gridToIndex[x][y];
                    if (idx != -1) {
                        int count = currentBoard.atoms[idx];
                        int maxA = currentBoard.maxAtomsArr[idx];
                        count = Math.min(count, maxA);
                        
                        if (count > 0) {
                            java.util.List<DataSystem.Data.TrainingPlayer> presentPlayers = new java.util.ArrayList<>();
                            int mask = currentBoard.atomMaskArr[idx];
                            for (DataSystem.Data.TrainingPlayer p : DataSystem.Data.TrainingPlayer.values()) {
                                if (p != DataSystem.Data.TrainingPlayer.Dead && (mask & (1 << p.ordinal())) != 0) {
                                    presentPlayers.add(p);
                                }
                            }
                            // Fallback to primary owner just in case
                            if (presentPlayers.isEmpty() && currentBoard.owners[idx] != null) {
                                presentPlayers.add(currentBoard.owners[idx]);
                            }
                            
                            double atomSize = 5;
                            double atomsDistance = 3.5;
                            double centerX = drawX + cellSize / 2.0;
                            double centerY = drawY + cellSize / 2.0;
                            
                            if (count == 1 && !presentPlayers.isEmpty()) {
                                g2.setColor(presentPlayers.get(0).color);
                                g2.fillOval((int)(centerX - atomSize/2), (int)(centerY - atomSize/2), (int)atomSize, (int)atomSize);
                            } else {
                                double angleIncrement = 360.0 / count;
                                // Use a static base angle so it looks nice without spinning
                                double baseAngle = 90.0;
                                for (int i = 0; i < count; i++) {
                                    if (!presentPlayers.isEmpty()) {
                                        g2.setColor(presentPlayers.get(i % presentPlayers.size()).color);
                                    }
                                    double radians = (baseAngle + i * angleIncrement) / 180.0 * Math.PI;
                                    double x1 = atomsDistance * Math.cos(-radians);
                                    double y1 = atomsDistance * Math.sin(-radians);
                                    g2.fillOval((int)(centerX + x1 - atomSize/2), (int)(centerY + y1 - atomSize/2), (int)atomSize, (int)atomSize);
                                }
                            }
                        }
                    } else {
                        // Empty space (out of bounds)
                        g2.setColor(Color.BLACK);
                        g2.fillRect(drawX, drawY, cellSize - 1, cellSize - 1);
                    }
                }
            }
        }

        private void drawInputLayer(Graphics2D g2, double[] activations, String title, int startX, int startY, int cellSize) {
            g2.setColor(new Color(0, 255, 200));
            g2.setFont(new Font("Consolas", Font.BOLD, 14));
            g2.drawString(title, startX, startY - 10);

            int padding = 4;
            int barHeight = (cellSize - 4) / 3;

            for (int r = 0; r < 17; r++) {
                for (int c = 0; c < 17; c++) {
                    if (r >= Settings.SettingsCell.yCell || c >= Settings.SettingsCell.xCell) continue;
                    
                    int cellIdx = r * 17 + c;
                    int i = cellIdx * 4; // 4 features per cell
                    if (i + 3 >= activations.length) break;

                    int px = startX + c * (cellSize + padding);
                    int py = startY + r * (cellSize + padding);

                    // Cell Background
                    g2.setColor(new Color(25, 25, 30));
                    g2.fillRoundRect(px, py, cellSize, cellSize, 6, 6);

                    double isMine = activations[i];
                    double isEnemy = activations[i+1];
                    double atoms = activations[i+2];
                    double maxAtoms = activations[i+3];

                    // Draw Owner Bar (Top)
                    if (isMine > 0) {
                        g2.setColor(new Color(0, 255, 100)); // Green
                    } else if (isEnemy > 0) {
                        g2.setColor(new Color(255, 50, 50)); // Red
                    } else {
                        g2.setColor(new Color(40, 40, 40));
                    }
                    g2.fillRect(px + 2, py + 2, cellSize - 4, barHeight);

                    // Draw Atoms Bar (Middle)
                    int atomInt = (int) ((atoms / 4.0) * 255);
                    g2.setColor(new Color(0, 200, 255, Math.min(255, Math.max(50, atomInt)))); // Cyan
                    g2.fillRect(px + 2, py + 2 + barHeight, (int)((cellSize - 4) * Math.min(1.0, Math.max(0, atoms / 4.0))), barHeight);

                    // Draw Max Atoms Bar (Bottom)
                    int maxAtomInt = (int) ((maxAtoms / 4.0) * 255);
                    g2.setColor(new Color(255, 150, 0, Math.min(255, Math.max(50, maxAtomInt)))); // Orange
                    g2.fillRect(px + 2, py + 2 + barHeight * 2, (int)((cellSize - 4) * Math.min(1.0, Math.max(0, maxAtoms / 4.0))), barHeight);

                    // Border
                    g2.setColor(new Color(50, 50, 60));
                    g2.drawRoundRect(px, py, cellSize, cellSize, 6, 6);
                }
            }
        }

        private void drawLayer(Graphics2D g2, double[] activations, double[] prevActs, String title, int startX, int startY, int cols, int rows, int nodeSize, boolean isOutputLayer) {
            g2.setColor(new Color(0, 255, 200));
            g2.setFont(new Font("Consolas", Font.BOLD, 14));
            g2.drawString(title, startX, startY - 10);

            int padding = 4;
            int idx = 0;
            
            int activeCount = 0;
            int nanCount = 0;
            
            // Normalize values for better visualization (min-max scaling per layer)
            double max = 0.01;
            double min = -0.01;
            for (double val : activations) {
                if (val > max) max = val;
                if (val < min) min = val;
            }

            for (int r = 0; r < rows; r++) {
                for (int c = 0; c < cols; c++) {
                    if (idx >= activations.length) break;
                    
                    if (isOutputLayer && (r >= Settings.SettingsCell.yCell || c >= Settings.SettingsCell.xCell)) {
                        idx++;
                        continue;
                    }
                    
                    double val = activations[idx];
                    
                    int px = startX + c * (nodeSize + padding);
                    int py = startY + r * (nodeSize + padding);

                    // 1. Calculate Fill Color
                    Color fillColor = new Color(25, 25, 30); // Default inactive glass
                    Color borderColor = new Color(60, 60, 70, 100);
                    
                    if (isTrainingMode) {
                        // Training Mode: Show raw DNA weights as Red/Green
                        if (val > 0) {
                            int intensity = (int) (val * 255 * 3); // Amplify small weights
                            intensity = Math.max(50, Math.min(255, intensity));
                            fillColor = new Color(0, intensity, 0); // Green for positive weights
                        } else if (val < 0) {
                            int intensity = (int) (-val * 255 * 3);
                            intensity = Math.max(50, Math.min(255, intensity));
                            fillColor = new Color(intensity, 0, 0); // Red for negative weights
                        }
                        
                        if (prevActs != null && prevActs.length > idx) {
                            double delta = val - prevActs[idx];
                            if (Math.abs(delta) > 0.001) {
                                borderColor = new Color(255, 255, 0); // Bright yellow border if this gene just mutated
                            }
                        }
                    } else {
                        // Game Mode: Show Absolute Activation
                        // We use a direct multiplier instead of min-max scaling because a single outlier 
                        // activation can compress all other active nodes into looking dark/grey.
                        if (Double.isNaN(val)) {
                            // Diagnostics: If the network is corrupted (Gradient Explosion), show Bright Red
                            fillColor = new Color(255, 0, 0); 
                            nanCount++;
                        } else if (val > 0) {
                            activeCount++;
                            // Map positive activations to a bright cyan, guaranteeing at least an intensity of 100
                            int intensity = 100 + (int) (Math.min(1.0, val * 5.0) * 155);
                            fillColor = new Color(0, (int)(intensity * 0.8), intensity);
                        } else {
                            fillColor = new Color(25, 25, 30); // Dark for inactive
                        }
                        
                        // Show real-time thought shockwaves (Delta) on the border
                        if (prevActs != null && prevActs.length > idx) {
                            double delta = val - prevActs[idx];
                            if (!Double.isNaN(delta) && Math.abs(delta) > 0.0001) { // Lowered threshold to see finer changes
                                int deltaInt = (int) (Math.abs(delta) * 1000);
                                deltaInt = Math.max(100, Math.min(255, deltaInt));
                                if (delta > 0) {
                                    borderColor = new Color(0, 255, 0, deltaInt); // Bright green border for increase
                                } else {
                                    borderColor = new Color(255, 100, 0, deltaInt); // Bright orange border for decrease
                                }
                            }
                        }
                    }

                    // Fill the node
                    g2.setColor(fillColor);
                    g2.fillRoundRect(px, py, nodeSize, nodeSize, 6, 6);

                    // Draw subtle border for structure
                    g2.setColor(borderColor);
                    g2.drawRoundRect(px, py, nodeSize, nodeSize, 6, 6);

                    // Highlight chosen move if this is the output layer
                    if (isOutputLayer && idx == chosenMove) {
                        g2.setColor(new Color(0, 255, 0)); // Bright glowing green
                        g2.fillRoundRect(px, py, nodeSize, nodeSize, 6, 6);
                        
                        g2.setColor(Color.WHITE);
                        g2.setStroke(new BasicStroke(2));
                        g2.drawRoundRect(px - 2, py - 2, nodeSize + 4, nodeSize + 4, 6, 6);
                        g2.setStroke(new BasicStroke(1));
                    }

                    idx++;
                }
            }
            
            // Draw Sparsity Gauge
            if (!isTrainingMode) {
                int gaugeY = startY + rows * (nodeSize + padding) + 20;
                g2.setFont(new Font("Consolas", Font.PLAIN, 11));
                if (nanCount > 0) {
                    g2.setColor(Color.RED);
                    g2.drawString("Corrupted: " + nanCount + " nodes", startX, gaugeY);
                } else {
                    double pct = (double) activeCount / (rows * cols) * 100.0;
                    g2.setColor(new Color(150, 150, 150));
                    g2.drawString(String.format("Active: %.1f%%", pct), startX, gaugeY);
                    
                    int barWidth = cols * (nodeSize + padding);
                    g2.setColor(new Color(40, 40, 50));
                    g2.fillRect(startX, gaugeY + 5, barWidth, 4);
                    g2.setColor(new Color(0, 200, 255));
                    g2.fillRect(startX, gaugeY + 5, (int)(barWidth * (pct / 100.0)), 4);
                }
            }
        }
        
        private void drawQValueChart(Graphics2D g2, double[] outputActs, int startX, int startY) {
            if (outputActs == null) return;
            g2.setColor(new Color(0, 255, 200));
            g2.setFont(new Font("Consolas", Font.BOLD, 16));
            g2.drawString("Top 5 Considered Moves (Q-Values)", startX, startY);
            
            class MoveQ implements Comparable<MoveQ> {
                int idx; double q;
                MoveQ(int i, double q) { idx = i; this.q = q; }
                public int compareTo(MoveQ o) { return Double.compare(o.q, this.q); }
            }
            java.util.List<MoveQ> moves = new java.util.ArrayList<>();
            for (int i = 0; i < outputActs.length; i++) {
                if (!Double.isNaN(outputActs[i])) moves.add(new MoveQ(i, outputActs[i]));
            }
            java.util.Collections.sort(moves);
            
            int maxBars = Math.min(5, moves.size());
            if (maxBars == 0) return;
            
            double maxQ = Math.max(0.01, moves.get(0).q);
            double minQ = Math.min(0.0, moves.get(moves.size()-1).q);
            double range = maxQ - minQ;
            if (range < 0.01) range = 0.01;

            int barWidth = 250;
            for (int i = 0; i < maxBars; i++) {
                MoveQ m = moves.get(i);
                int rx = m.idx % 17;
                int ry = m.idx / 17;
                
                int y = startY + 30 + i * 25;
                g2.setColor(Color.WHITE);
                g2.setFont(new Font("Consolas", Font.PLAIN, 12));
                g2.drawString(String.format("Move(%d,%d)", rx, ry), startX, y + 12);
                
                // Draw bar background
                g2.setColor(new Color(40, 40, 40));
                g2.fillRect(startX + 80, y, barWidth, 14);
                
                // Draw bar fill
                double pct = (m.q - Math.min(0, minQ)) / range;
                pct = Math.max(0, Math.min(1.0, pct));
                g2.setColor(m.idx == chosenMove ? new Color(0, 255, 0) : new Color(0, 150, 255));
                g2.fillRect(startX + 80, y, (int)(barWidth * pct), 14);
                
                g2.setColor(Color.WHITE);
                g2.drawString(String.format("%.2f", m.q), startX + 80 + barWidth + 10, y + 12);
            }
        }
        
        private void drawWinLossGraph(Graphics2D g2, java.util.List<Boolean> history, int startX, int startY) {
            g2.setColor(new Color(0, 255, 200));
            g2.setFont(new Font("Consolas", Font.BOLD, 16));
            g2.drawString(String.format("Best Evo Win Rate (vs Current Evo)"), startX, startY);
            
            java.util.List<Boolean> safeHistory;
            synchronized (history) {
                safeHistory = new java.util.ArrayList<>(history);
            }
            
            if (safeHistory.isEmpty()) {
                g2.setColor(Color.GRAY);
                g2.setFont(new Font("Consolas", Font.PLAIN, 12));
                g2.drawString("Waiting for outcomes...", startX, startY + 30);
                return;
            }
            
            int width = 380;
            int height = 120;
            int chartX = startX;
            int chartY = startY + 20;
            
            g2.setColor(new Color(30, 30, 40));
            g2.fillRect(chartX, chartY, width, height);
            
            int barWidth = Math.max(1, width / 200);
            int wins = 0;
            for (int i = 0; i < safeHistory.size(); i++) {
                boolean won = safeHistory.get(i);
                if (won) wins++;
                g2.setColor(won ? new Color(0, 255, 100) : new Color(255, 50, 50));
                
                int x = chartX + (int)((i / 200.0) * width);
                int h = won ? height : height / 2;
                int y = chartY + height - h;
                g2.fillRect(x, y, barWidth, h);
            }
            
            g2.setColor(Color.WHITE);
            g2.setFont(new Font("Consolas", Font.BOLD, 14));
            double winRate = (wins / (double)safeHistory.size()) * 100.0;
            g2.drawString(String.format("Win Rate: %.1f%%", winRate), chartX + 10, chartY + 20);
        }

        private void drawPerformanceGraph(Graphics2D g2, int startX, int startY) {
            g2.setColor(new Color(0, 255, 200));
            g2.setFont(new Font("Consolas", Font.BOLD, 16));
            g2.drawString("Training Performance (Last 100 Episodes)", startX, startY);
            
            java.util.List<Double> history;
            synchronized (rewardHistory) {
                history = new java.util.ArrayList<>(rewardHistory);
            }
            if (history.isEmpty()) {
                g2.setColor(Color.GRAY);
                g2.setFont(new Font("Consolas", Font.PLAIN, 12));
                g2.drawString("Waiting for rewards...", startX, startY + 30);
                return;
            }
            
            int width = 400;
            int height = 120;
            int chartX = startX;
            int chartY = startY + 20;
            
            g2.setColor(new Color(30, 30, 40));
            g2.fillRect(chartX, chartY, width, height);
            
            double minR = Double.MAX_VALUE;
            double maxR = -Double.MAX_VALUE;
            for (double r : history) {
                if (r < minR) minR = r;
                if (r > maxR) maxR = r;
            }
            if (maxR == minR) { maxR += 1; minR -= 1; }
            
            // Draw zero line
            if (minR < 0 && maxR > 0) {
                int zeroY = chartY + height - (int)((0 - minR) / (maxR - minR) * height);
                g2.setColor(new Color(100, 50, 50));
                g2.drawLine(chartX, zeroY, chartX + width, zeroY);
            }
            
            g2.setColor(new Color(255, 100, 255)); // Pink line for rewards
            g2.setStroke(new BasicStroke(2));
            for (int i = 0; i < history.size() - 1; i++) {
                int x1 = chartX + (i * width / Math.max(1, history.size() - 1));
                int y1 = chartY + height - (int)((history.get(i) - minR) / (maxR - minR) * height);
                int x2 = chartX + ((i + 1) * width / Math.max(1, history.size() - 1));
                int y2 = chartY + height - (int)((history.get(i + 1) - minR) / (maxR - minR) * height);
                g2.drawLine(x1, y1, x2, y2);
            }
            g2.setStroke(new BasicStroke(1));
            
            g2.setColor(Color.WHITE);
            g2.setFont(new Font("Consolas", Font.PLAIN, 10));
            g2.drawString(String.format("Max: %.1f", maxR), chartX + width + 5, chartY + 10);
            g2.drawString(String.format("Min: %.1f", minR), chartX + width + 5, chartY + height);
        }
    }
}
