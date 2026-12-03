package MachineLearningSystem;

import DataSystem.Data.TrainingPlayer;
import MainSystem.Main.Main;
import java.io.*;
import java.util.List;

/**
 * Deep Q-Learning Trainer v3 for Evo with:
 * - 10-channel strategic input encoding (threat/opportunity/chain/territory)
 * - Double DQN (eliminates Q-value overestimation)
 * - Prioritized Experience Replay with Sum Tree (O(log n) sampling)
 * - 3-step returns (faster reward propagation)
 * - Boltzmann softmax exploration (smarter than epsilon-greedy)
 * - Cosine LR annealing (stable late-stage training)
 * - Curriculum training (1v1 → 1v2 vs Gemini3)
 * - Normalized reward shaping [-1, +1] (stable Q-values)
 * - Win-rate based best brain selection (consistency over luck)
 * - Polyak soft target updates (smooth target network evolution)
 * - Fixed stale activations bug (backwardWithState)
 */
public class Trainer extends Thread {
    public static final String SAVE_FILE = "evo_best_brain.dat";
    public static final String LAST_SAVE_FILE = "evo_last_brain.dat";

    public static TrainingPlayer[] TRAINING_ENEMIES = {
            TrainingPlayer.Player2, TrainingPlayer.Player3, TrainingPlayer.Player4,
            TrainingPlayer.Player5, TrainingPlayer.Player6, TrainingPlayer.Player7, TrainingPlayer.Player8
    };

    public final Main main;

    private final int maxEpisodes = 1000000;
    private final int[] architecture = { 4624, 1024, 512, 256, 289 };

    private NeuralNet brain;
    private NeuralNet targetBrain;
    private NeuralNet bestBrain;
    private ReplayBuffer replayBuffer;
    public final java.util.List<Boolean> winHistory = new java.util.ArrayList<>();
    public final java.util.List<Double> winRateEmaHistory = new java.util.ArrayList<>();
    private double currentWinRateEma = 0.5;

    public void recordGameOutcome(boolean isWin) {
        synchronized (winHistory) {
            winHistory.add(isWin);
            if (winHistory.size() > 200)
                winHistory.remove(0);

            currentWinRateEma = currentWinRateEma * 0.99 + (isWin ? 1.0 : 0.0) * 0.01;
            winRateEmaHistory.add(currentWinRateEma);
            if (winRateEmaHistory.size() > 200)
                winRateEmaHistory.remove(0);
        }
    }

    /**
     * Compute the rolling win rate over the last N games.
     */
    private double computeRollingWinRate(int window) {
        synchronized (winHistory) {
            if (winHistory.isEmpty()) return 0.0;
            int count = Math.min(window, winHistory.size());
            int wins = 0;
            for (int i = winHistory.size() - count; i < winHistory.size(); i++) {
                if (winHistory.get(i)) wins++;
            }
            return (double) wins / count;
        }
    }

    private volatile double epsilon = 1.0;
    private final double epsilonMin = 0.03;
    private final double gamma = 0.99;
    private final int batchSize = 64;
    private final int nSteps = 3; // N-step returns for faster reward propagation

    // Cosine annealing learning rate
    private final double lrMax = 0.0005;  // Reduced from 0.001 for stability with normalized rewards
    private final double lrMin = 0.00005;
    private volatile double currentLR = 0.0005;

    // Boltzmann exploration temperature
    private volatile double temperature = 2.0;
    private final double temperatureMin = 0.1;

    // Polyak soft update rate for target network
    private static final double TAU = 0.005;

    // === Self-Play Graduation System ===
    // Phase 1: Train against Gemini3 until win rate >= 80%
    // Phase 2: Graduate to self-play (bestBrain vs brain)
    // Safety net: if self-play win rate drops below 55%, fall back to Gemini3
    private static final double SELF_PLAY_GRADUATION_WR = 0.80;
    private static final double SELF_PLAY_FALLBACK_WR = 0.55;
    public volatile boolean selfPlayMode = false;

    public volatile boolean isRunning = true;
    private BrainVisualizerUI visualizer;

    public final java.util.concurrent.atomic.AtomicInteger totalEpisodesPlayed = new java.util.concurrent.atomic.AtomicInteger(
            0);
    private double bestWinRate = 0.0;  // Best brain selected by win rate, not raw reward
    private double currentBestReward = -Double.MAX_VALUE; // Keep for UI display
    private final Object rewardLock = new Object();

    public Trainer(Main main) {
        this.main = main;
        this.visualizer = new BrainVisualizerUI(this);
        this.visualizer.setVisible(true);

        this.replayBuffer = new ReplayBuffer(200000); // 200k experiences for diverse training

        File fLast = new File(LAST_SAVE_FILE);
        File fBest = new File(SAVE_FILE);

        // Load best brain separately (used for self-play opponents)
        if (fBest.exists()) {
            bestBrain = loadBrain(SAVE_FILE);
            if (bestBrain == null) bestBrain = new NeuralNet(architecture);
        }

        if (fLast.exists()) {
            brain = loadBrain(LAST_SAVE_FILE);
            if (brain == null) {
                brain = new NeuralNet(architecture);
            }
            // Restore ALL training state: episodes, epsilon, temperature, selfPlayMode, winHistory, etc.
            TrainerState lastState = loadTrainerState(LAST_SAVE_FILE);
            restoreFromState(lastState);
            
            String phase = getCurriculumPhase(totalEpisodesPlayed.get());
            if (visualizer != null)
                visualizer.updateStatus(String.format(
                    "Resumed [%s] Ep %,d | ε=%.4f | T=%.3f | WR=%.0f%%",
                    phase, totalEpisodesPlayed.get(), epsilon, temperature,
                    computeRollingWinRate(100) * 100));
        } else if (fBest.exists()) {
            brain = loadBrain(SAVE_FILE);
            if (brain == null) brain = new NeuralNet(architecture);
            TrainerState bestState = loadTrainerState(SAVE_FILE);
            restoreFromState(bestState);
            if (visualizer != null)
                visualizer.updateStatus("Loaded best brain fallback (Ep " + bestState.episodes + ")");
        } else {
            brain = new NeuralNet(architecture);
            if (visualizer != null)
                visualizer.updateStatus("Created new brain");
        }
        targetBrain = brain.cloneNet();
        if (bestBrain == null) bestBrain = brain.cloneNet();
    }

    public void stopTraining() {
        isRunning = false;
        if (visualizer != null) {
            visualizer.dispose();
            visualizer = null;
        }
    }

    public static class WorkerStats {
        public final int id;
        public final int localEpisodes;
        public final double lastReward;

        public WorkerStats(int id, int localEpisodes, double lastReward) {
            this.id = id;
            this.localEpisodes = localEpisodes;
            this.lastReward = lastReward;
        }
    }

    private class WorkerThread extends Thread {
        public boolean isRunning = true;
        private final Main mainRef;
        private NeuralNet localBrain;
        private NeuralNet localBestBrain;
        public final int id;
        public int localEpisodes = 0;
        public double lastReward = 0;

        public WorkerThread(int id, Main main) {
            super("Trainer-Worker-" + id);
            this.id = id;
            this.mainRef = main;
            this.localBrain = new NeuralNet(architecture);
            this.localBrain.copyWeightsFrom(brain);
            this.localBestBrain = new NeuralNet(architecture);
            if (bestBrain != null) {
                this.localBestBrain.copyWeightsFrom(bestBrain);
            }
        }

        @Override
        public void run() {
            FastTrainingBoard baseBoard = new FastTrainingBoard(mainRef);
            while (isRunning && Trainer.this.isRunning) {
                if (localEpisodes % 10 == 0) {
                    localBrain.copyWeightsFrom(brain);
                    if (bestBrain != null) {
                        localBestBrain.copyWeightsFrom(bestBrain);
                    }
                }
                boolean visualize = (this.getName().endsWith("-0")) && (localEpisodes % 5 == 0);
                double reward = playEpisode(baseBoard, visualize, localEpisodes, localBrain, localBestBrain);

                int globalEp = totalEpisodesPlayed.incrementAndGet();

                // Win-rate based best brain selection (replaces raw reward comparison)
                if (globalEp > 200 && globalEp % 50 == 0) { // Check every 50 episodes
                    double winRate = computeRollingWinRate(100);
                    synchronized (rewardLock) {
                        if (winRate > bestWinRate) {
                            bestWinRate = winRate;
                            synchronized (bestBrain) {
                                bestBrain.copyWeightsFrom(brain); // Save the shared brain
                                saveBrain(bestBrain, SAVE_FILE);
                                saveTrainerState(globalEp, bestWinRate, SAVE_FILE);
                            }
                            if (visualizer != null) {
                                final double wr = winRate;
                                javax.swing.SwingUtilities.invokeLater(() -> {
                                    visualizer.showBestSavedNotification(
                                        String.format("Ep %,d | WR %.1f%%", globalEp, wr * 100));
                                });
                            }
                        }

                        // === Self-Play Graduation ===
                        if (!selfPlayMode && winRate >= SELF_PLAY_GRADUATION_WR) {
                            selfPlayMode = true;
                            bestWinRate = 0.0; // Reset so self-play has its own best tracking
                            if (visualizer != null) {
                                javax.swing.SwingUtilities.invokeLater(() -> {
                                    visualizer.updateStatus("★ GRADUATED TO SELF-PLAY! WR " + 
                                        String.format("%.0f%%", winRate * 100) + " vs Gemini3 ★");
                                });
                            }
                        }

                        // === Self-Play Safety Net ===
                        // If win rate drops too low during self-play, fall back to Gemini3
                        if (selfPlayMode && winRate < SELF_PLAY_FALLBACK_WR && globalEp > 500) {
                            selfPlayMode = false;
                            if (visualizer != null) {
                                javax.swing.SwingUtilities.invokeLater(() -> {
                                    visualizer.updateStatus("⚠ Self-play regression! Falling back to Gemini3 (WR " +
                                        String.format("%.0f%%", winRate * 100) + ")");
                                });
                            }
                        }
                    }
                }

                // Track max reward for UI display only
                synchronized (rewardLock) {
                    if (reward > currentBestReward) {
                        currentBestReward = reward;
                    }
                }

                if (visualize && visualizer != null) {
                    // Board is already updated inside playEpisode.
                }
                this.lastReward = reward;
                this.localEpisodes++;
                if (visualizer != null) {
                    visualizer.addRewardToGraph(reward);
                }

                // NOTE: Exploration decay moved to main thread to prevent 8x faster decay
            }
        }
    }

    @Override
    public void run() {
        if (visualizer != null)
            visualizer.updateStatus("Starting Async Deep Q-Learning v3...");

        int numWorkers = Runtime.getRuntime().availableProcessors();
        if (numWorkers < 2)
            numWorkers = 2;
        if (numWorkers > 8)
            numWorkers = 8;

        WorkerThread[] workers = new WorkerThread[numWorkers];
        for (int i = 0; i < numWorkers; i++) {
            workers[i] = new WorkerThread(i, main);
            workers[i].start();
        }

        long lastSaveTime = System.currentTimeMillis();
        long lastUITime = System.currentTimeMillis();
        int totalBatches = 0;
        int lastDecayEpisode = 0; // Track when we last decayed exploration

        while (isRunning) {
            if (replayBuffer.size() >= batchSize) {
                trainBatch();
                totalBatches++;
            } else {
                try {
                    Thread.sleep(100);
                } catch (InterruptedException e) {
                }
            }

            long now = System.currentTimeMillis();
            int globalEp = totalEpisodesPlayed.get();

            // === Exploration Decay: per global episode, NOT per worker ===
            // This runs in the main thread so it decays at the correct rate
            if (globalEp > lastDecayEpisode) {
                int episodeDelta = globalEp - lastDecayEpisode;
                lastDecayEpisode = globalEp;
                for (int i = 0; i < episodeDelta; i++) {
                    if (epsilon > epsilonMin) {
                        epsilon = Math.max(epsilonMin, epsilon * 0.9995);
                    }
                    if (temperature > temperatureMin) {
                        temperature = Math.max(temperatureMin, temperature * 0.9995);
                    }
                }
                // Cosine annealing LR based on global episode count
                double progress = Math.min(1.0, (double) globalEp / maxEpisodes);
                currentLR = lrMin + 0.5 * (lrMax - lrMin) * (1.0 + Math.cos(Math.PI * progress));
            }

            if (now - lastSaveTime > 15000) { // Every 15 seconds
                // Soft update target network (Polyak averaging)
                targetBrain.softUpdateFrom(brain, TAU);

                if (visualizer != null) {
                    final int savedEp = globalEp;
                    javax.swing.SwingUtilities.invokeLater(() -> {
                        visualizer.updateStatus("Saving Last Brain...");
                        visualizer.showNotification(String.format("%,d", savedEp));
                    });
                }
                saveBrain(brain, LAST_SAVE_FILE);
                saveFullTrainerState(LAST_SAVE_FILE);
                lastSaveTime = now;
            }

            // Continuous soft target updates every 10 batches
            if (totalBatches > 0 && totalBatches % 10 == 0) {
                targetBrain.softUpdateFrom(brain, TAU);
            }

            if (now - lastUITime > 500) { // Twice a second
                if (visualizer != null) {
                    final int bat = totalBatches;
                    final int mem = replayBuffer.size();
                    final double eps = epsilon;
                    final double temp = temperature;
                    final double lr = currentLR;
                    final int nw = numWorkers;
                    final int gEp = globalEp;

                    final double bestR;
                    synchronized (rewardLock) {
                        bestR = currentBestReward;
                    }
                    final double winRate = computeRollingWinRate(100);

                    final List<WorkerStats> statsList = new java.util.ArrayList<>();
                    for (WorkerThread w : workers) {
                        statsList.add(new WorkerStats(w.id, w.localEpisodes, w.lastReward));
                    }

                    final String phase = getCurriculumPhase(gEp);

                    javax.swing.SwingUtilities.invokeLater(() -> {
                        visualizer.updateGeneration(gEp);
                        visualizer.updatePopulationProgress(gEp, maxEpisodes);
                        visualizer.updateWorkerStats(statsList);
                        if (bestR > -1000000)
                            visualizer.updateHighestRewardText(bestR);
                        visualizer.updateStatus(String.format("[%s] W:%d | WR:%.0f%% | T:%.3f | LR:%.6f | Mem:%,d | Bat:%,d",
                                phase, nw, winRate * 100, temp, lr, mem, bat));
                    });
                }
                lastUITime = now;
            }
        }

        for (WorkerThread w : workers)
            w.isRunning = false;

        saveBrain(brain, LAST_SAVE_FILE);
        saveFullTrainerState(LAST_SAVE_FILE);
        if (visualizer != null) {
            javax.swing.SwingUtilities.invokeLater(() -> visualizer.updateStatus("Training Complete!"));
        }
    }

    /**
     * Curriculum training phases:
     * - 1v1 Gemini3: Learn fundamentals (episodes 0-10k)
     * - 1v2 Gemini3: Learn multi-player dynamics (10k+ until graduation)
     * - Self-Play: Surpass Gemini3 ceiling (after 80% WR graduation)
     */
    private String getCurriculumPhase(int episode) {
        if (selfPlayMode)
            return "Self-Play";
        if (episode <= 10000)
            return "1v1";
        return "1v2";
    }

    /**
     * Get active enemies for the current episode.
     * Phase 1 (0-10k): 1v1 against Gemini3 (Player8) — learn fundamentals
     * Phase 2 (10k+): 1v2 against two Gemini3 opponents — learn multi-player dynamics
     * Self-Play: 1v1 against bestBrain (Player2) — surpass Gemini3 ceiling
     */
    private TrainingPlayer[] getActiveEnemies(int episode) {
        if (selfPlayMode) {
            // Self-play: 1v1 against a copy of itself (Player2 will use bestBrain)
            return new TrainingPlayer[] { TrainingPlayer.Player2 };
        }
        if (episode <= 10000) {
            return new TrainingPlayer[] { TrainingPlayer.Player8 }; // 1v1 vs Gemini3/Claude
        } else {
            // 1v2: two strong heuristic opponents
            return new TrainingPlayer[] { TrainingPlayer.Player6, TrainingPlayer.Player8 };
        }
    }

    /**
     * Double DQN training with Prioritized Experience Replay.
     * 
     * FIXED: Uses backwardWithState() to ensure activations match the training sample,
     * eliminating the stale activations bug where forward() on nextState would
     * overwrite lastActivations before backward() was called.
     */
    private void trainBatch() {
        List<ReplayBuffer.PrioritizedSample> batch = replayBuffer.samplePrioritized(batchSize);
        
        for (ReplayBuffer.PrioritizedSample sample : batch) {
            ReplayBuffer.Experience exp = sample.experience;

            double targetQ = exp.reward;

            // Compute target Q-value using Double DQN
            double[] currentQs;
            synchronized (brain) {
                currentQs = brain.forward(exp.state);
            }

            if (!exp.done && exp.nextState != null) {
                double[] brainNextQs;
                double[] targetNextQs;
                synchronized (brain) {
                    brainNextQs = brain.forward(exp.nextState);
                }
                targetNextQs = targetBrain.forward(exp.nextState);

                // Brain selects action, target network evaluates it
                int bestAction = 0;
                double bestQ = brainNextQs[0];
                for (int i = 1; i < brainNextQs.length; i++) {
                    if (brainNextQs[i] > bestQ) {
                        bestQ = brainNextQs[i];
                        bestAction = i;
                    }
                }
                double nStepGamma = Math.pow(gamma, nSteps);
                targetQ += nStepGamma * targetNextQs[bestAction];
            }

            // Clamp target Q to reasonable range to prevent explosion
            targetQ = Math.max(-2.0, Math.min(2.0, targetQ));

            // Compute TD-error and update priority
            double tdError = Math.abs(targetQ - currentQs[exp.actionIndex]);
            replayBuffer.updatePriority(sample.bufferIndex, tdError);

            double[] targetOutputs = currentQs.clone();
            targetOutputs[exp.actionIndex] = targetQ;

            double adjustedLR = currentLR * sample.isWeight;

            // FIXED: Use backwardWithState() to guarantee correct activations
            synchronized (brain) {
                brain.backwardWithState(exp.state, targetOutputs, adjustedLR);
            }
        }
    }

    /**
     * N-step transition buffer entry. Collects (state, action, reward) tuples
     * for computing multi-step discounted returns before storing to replay buffer.
     */
    private static class NStepEntry {
        final double[] state;
        final int action;
        double reward;
        NStepEntry(double[] state, int action, double reward) {
            this.state = state;
            this.action = action;
            this.reward = reward;
        }
    }

    /**
     * Flush the n-step buffer into the replay buffer.
     * Computes the discounted n-step return for each entry and stores
     * the (s, a, R_n, s_n) tuple where R_n = r1 + γr2 + γ²r3 + ...
     */
    private void flushNStepBuffer(java.util.Deque<NStepEntry> nStepBuffer, double[] finalNextState, boolean done) {
        while (!nStepBuffer.isEmpty()) {
            NStepEntry oldest = nStepBuffer.pollFirst();
            double nStepReturn = oldest.reward;
            double discount = gamma;
            for (NStepEntry remaining : nStepBuffer) {
                nStepReturn += discount * remaining.reward;
                discount *= gamma;
            }
            replayBuffer.add(oldest.state, oldest.action, nStepReturn, finalNextState, done);
        }
    }

    private double playEpisode(FastTrainingBoard baseBoard, boolean visualize, int episode, NeuralNet currentBrain, NeuralNet localBestBrain) {
        FastTrainingBoard board = new FastTrainingBoard(baseBoard);
        TrainingPlayer evoPlayer = TrainingPlayer.Player1;

        // Curriculum: select active enemies based on episode
        TrainingPlayer[] enemies = getActiveEnemies(episode);

        for (int i = 0; i < board.isPlayerInGame.length; i++)
            board.isPlayerInGame[i] = false;
        board.isPlayerInGame[TrainingPlayer.Player1.ordinal()] = true;
        for (TrainingPlayer p : enemies)
            board.isPlayerInGame[p.ordinal()] = true;

        TrainingPlayer[] activePlayers = new TrainingPlayer[enemies.length + 1];
        activePlayers[0] = TrainingPlayer.Player1;
        System.arraycopy(enemies, 0, activePlayers, 1, enemies.length);
        TrainingPlayer currentPlayer = activePlayers[(int) (Math.random() * activePlayers.length)];

        int moves = 0;
        double totalEvoReward = 0;

        // N-step transition buffer
        java.util.Deque<NStepEntry> nStepBuffer = new java.util.ArrayDeque<>();
        double[] latestEvoState = null;

        while (true) {
            if (moves > 2000) { // Timeout
                flushNStepBuffer(nStepBuffer, null, true);
                recordGameOutcome(false);
                break;
            }

            int[] validMoves = board.getValidMoveIndices(currentPlayer);
            if (validMoves.length == 0) {
                board.isPlayerInGame[currentPlayer.ordinal()] = false;

                if (currentPlayer == evoPlayer) {
                    if (!nStepBuffer.isEmpty()) {
                        nStepBuffer.peekLast().reward += -1.0;  // Terminal loss penalty (normalized)
                    }
                    flushNStepBuffer(nStepBuffer, null, true);
                    recordGameOutcome(false);
                    return totalEvoReward - 1.0;
                } else {
                    boolean enemiesAlive = false;
                    for (TrainingPlayer enemy : enemies) {
                        if (board.isPlayerInGame[enemy.ordinal()])
                            enemiesAlive = true;
                    }
                    if (!enemiesAlive) {
                        if (!nStepBuffer.isEmpty()) {
                            nStepBuffer.peekLast().reward += 1.0;  // Terminal win bonus (normalized)
                        }
                        flushNStepBuffer(nStepBuffer, null, true);
                        recordGameOutcome(true);
                        return totalEvoReward + 1.0;
                    }
                }
                currentPlayer = board.getNextPlayer(currentPlayer);
                continue;
            }

            int chosenMove = -1;
            int chosenActionIndex = -1;
            double[] currentState = null;

            // Snapshot board state BEFORE move for strategic reward computation
            int evoCellsBefore = 0;
            int enemyCriticalBefore = 0;
            int evoCriticalBefore = 0;
            boolean evoUnderThreat = false;

            if (currentPlayer == evoPlayer) {
                currentState = constructInputVector(board, currentPlayer);
                latestEvoState = currentState;

                // Snapshot pre-move metrics
                evoCellsBefore = board.cellCounts[evoPlayer.ordinal()];
                for (int i = 0; i < board.activeCellCount; i++) {
                    if (board.owners[i] == evoPlayer && board.atoms[i] >= board.maxAtomsArr[i] - 1) {
                        evoCriticalBefore++;
                    }
                    if (board.owners[i] != null && board.owners[i] != evoPlayer
                            && board.owners[i] != TrainingPlayer.Dead) {
                        if (board.atoms[i] >= board.maxAtomsArr[i] - 1) {
                            enemyCriticalBefore++;
                            for (int adj : board.explosionTargetsArr[i]) {
                                if (board.owners[adj] == evoPlayer) {
                                    evoUnderThreat = true;
                                    break;
                                }
                            }
                        }
                    }
                }

                // Forward pass for Q-values
                double[] qValues = currentBrain.forward(currentState);

                // === BOLTZMANN SOFTMAX EXPLORATION ===
                double currentTemp = temperature;
                
                // Find max Q among valid moves for numerical stability
                double maxQ = -Double.MAX_VALUE;
                for (int m : validMoves) {
                    MainSystem.Object.Cell c = board.indexToCell[m];
                    int rx = Math.max(0, Math.min(16, c.rx));
                    int ry = Math.max(0, Math.min(16, c.ry));
                    int idx = ry * 17 + rx;
                    if (qValues[idx] > maxQ) maxQ = qValues[idx];
                }

                // Compute softmax probabilities
                double[] probs = new double[validMoves.length];
                double sumExp = 0;
                for (int i = 0; i < validMoves.length; i++) {
                    MainSystem.Object.Cell c = board.indexToCell[validMoves[i]];
                    int rx = Math.max(0, Math.min(16, c.rx));
                    int ry = Math.max(0, Math.min(16, c.ry));
                    int idx = ry * 17 + rx;
                    probs[i] = Math.exp((qValues[idx] - maxQ) / currentTemp);
                    sumExp += probs[i];
                }

                // Sample from distribution
                double rand = Math.random() * sumExp;
                double cumulative = 0;
                chosenMove = validMoves[validMoves.length - 1]; // fallback
                chosenActionIndex = 0;
                for (int i = 0; i < validMoves.length; i++) {
                    cumulative += probs[i];
                    if (cumulative >= rand) {
                        chosenMove = validMoves[i];
                        MainSystem.Object.Cell c = board.indexToCell[chosenMove];
                        int rx = Math.max(0, Math.min(16, c.rx));
                        int ry = Math.max(0, Math.min(16, c.ry));
                        chosenActionIndex = ry * 17 + rx;
                        break;
                    }
                }

                if (visualize && visualizer != null) {
                    final int act = chosenActionIndex;
                    final FastTrainingBoard boardCopy = new FastTrainingBoard(board);
                    javax.swing.SwingUtilities
                            .invokeLater(() -> visualizer.update(currentBrain, act, false, boardCopy));
                }

            } else {
                // Enemy move logic depends on current training phase
                if (selfPlayMode) {
                    // === SELF-PLAY MODE ===
                    // Enemies use bestBrain (a frozen snapshot of the AI's best version).
                    // 5% epsilon for enemies to ensure game diversity.
                    if (Math.random() < 0.05) {
                        chosenMove = validMoves[(int) (Math.random() * validMoves.length)];
                    } else if (localBestBrain != null) {
                        double[] enemyState = constructInputVector(board, currentPlayer);
                        double[] qVals = localBestBrain.forward(enemyState);
                        double bestQ = -Double.MAX_VALUE;
                        for (int m : validMoves) {
                            MainSystem.Object.Cell c = board.indexToCell[m];
                            int rx = Math.max(0, Math.min(16, c.rx));
                            int ry = Math.max(0, Math.min(16, c.ry));
                            int idx = ry * 17 + rx;
                            if (qVals[idx] > bestQ) {
                                bestQ = qVals[idx];
                                chosenMove = m;
                            }
                        }
                        if (chosenMove == -1)
                            chosenMove = validMoves[0];
                    } else {
                        chosenMove = validMoves[(int) (Math.random() * validMoves.length)];
                    }
                } else if (currentPlayer.botType == DataSystem.Data.BotType.GEMINI3
                        || currentPlayer.botType == DataSystem.Data.BotType.CLAUDE) {
                    // === GEMINI3 MODE ===
                    chosenMove = BotLogicGemini3Training.calculateBestMoveFastMode(currentPlayer, board, 10);
                    if (chosenMove == -1)
                        chosenMove = validMoves[(int) (Math.random() * validMoves.length)];
                } else {
                    // For any EVO-type enemies during Gemini3 phase, use Gemini3 logic
                    // This prevents the degenerate loop of training against broken copies of itself
                    chosenMove = BotLogicGemini3Training.calculateBestMoveFastMode(currentPlayer, board, 8);
                    if (chosenMove == -1)
                        chosenMove = validMoves[(int) (Math.random() * validMoves.length)];
                }
            }

            double delta = board.applyMoveIdx(chosenMove, currentPlayer);

            if (visualize && visualizer != null) {
                final FastTrainingBoard boardCopy = new FastTrainingBoard(board);
                javax.swing.SwingUtilities.invokeLater(() -> 
                    visualizer.update(currentBrain, -1, false, boardCopy)
                );
                try {
                    Thread.sleep(150); // Slow down the visualized thread so the user can watch it
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            }

            if (delta >= 1_000_000_000) { // Current player won
                if (currentPlayer == evoPlayer) {
                    if (!nStepBuffer.isEmpty()) {
                        nStepBuffer.peekLast().reward += 1.0;  // Win (normalized)
                    }
                    flushNStepBuffer(nStepBuffer, null, true);
                    recordGameOutcome(true);
                    return totalEvoReward + 1.0;
                } else {
                    if (!nStepBuffer.isEmpty()) {
                        nStepBuffer.peekLast().reward += -1.0;  // Loss (normalized)
                    }
                    flushNStepBuffer(nStepBuffer, null, true);
                    recordGameOutcome(false);
                    return totalEvoReward - 1.0;
                }
            } else if (delta <= -1_000_000_000) { // Current player suicided
                if (currentPlayer == evoPlayer) {
                    if (!nStepBuffer.isEmpty()) {
                        nStepBuffer.peekLast().reward += -1.0;  // Suicide loss (normalized)
                    }
                    flushNStepBuffer(nStepBuffer, null, true);
                    recordGameOutcome(false);
                    return totalEvoReward - 1.0;
                }
            }

            if (currentPlayer == evoPlayer) {
                // === NORMALIZED REWARD SHAPING ===
                // All rewards in [-1, +1] range. Only strategic signals, no raw delta.
                double reward = -0.001;  // Small per-move cost to encourage faster wins

                int evoCellsAfter = board.cellCounts[evoPlayer.ordinal()];
                int enemyCriticalAfter = 0;
                int evoCriticalAfter = 0;

                for (int i = 0; i < board.activeCellCount; i++) {
                    if (board.owners[i] == evoPlayer && board.atoms[i] >= board.maxAtomsArr[i] - 1) {
                        evoCriticalAfter++;
                    }
                    if (board.owners[i] != null && board.owners[i] != evoPlayer
                            && board.owners[i] != TrainingPlayer.Dead) {
                        if (board.atoms[i] >= board.maxAtomsArr[i] - 1) {
                            enemyCriticalAfter++;
                        }
                    }
                }

                // Territory expansion/loss
                int territoryDelta = evoCellsAfter - evoCellsBefore;
                if (territoryDelta > 0)
                    reward += territoryDelta * 0.01;   // Small reward for territory gain
                else if (territoryDelta < 0)
                    reward += territoryDelta * 0.02;   // Stronger punishment for territory loss

                // Critical mass buildup
                int criticalDelta = evoCriticalAfter - evoCriticalBefore;
                if (criticalDelta > 0)
                    reward += criticalDelta * 0.005;   // Building pressure is good

                // Defensive play: placed on critical cell while under threat
                if (evoUnderThreat && board.atoms[chosenMove] >= board.maxAtomsArr[chosenMove] - 1) {
                    reward += 0.03;                    // Defensive awareness
                }

                // Punish ignoring growing enemy threats
                int enemyCriticalGrowth = enemyCriticalAfter - enemyCriticalBefore;
                if (enemyCriticalGrowth > 0)
                    reward -= enemyCriticalGrowth * 0.01;

                // Clamp intermediate reward to prevent any accumulation issues
                reward = Math.max(-0.2, Math.min(0.2, reward));

                totalEvoReward += reward;

                // Add to n-step buffer
                nStepBuffer.addLast(new NStepEntry(currentState, chosenActionIndex, reward));

                // When n-step buffer is full, flush the oldest entry
                if (nStepBuffer.size() >= nSteps) {
                    NStepEntry oldest = nStepBuffer.pollFirst();
                    double nStepReturn = oldest.reward;
                    double discount = gamma;
                    for (NStepEntry entry : nStepBuffer) {
                        nStepReturn += discount * entry.reward;
                        discount *= gamma;
                    }
                    double[] nextStateForReplay = constructInputVector(board, evoPlayer);
                    replayBuffer.add(oldest.state, oldest.action, nStepReturn, nextStateForReplay, false);
                }
            }

            currentPlayer = board.getNextPlayer(currentPlayer);
            moves++;
        }

        return totalEvoReward;
    }

    /**
     * Construct a 10-channel input vector encoding attack, defense, and strategy
     * signals.
     * 
     * Layout: 17x17 grid × 10 channels = 2890 floats
     * 
     * Ch 0: My atom fill level (atoms/maxAtoms if mine, else 0)
     * Ch 1: Enemy atom fill level (atoms/maxAtoms if enemy, else 0)
     * Ch 2: Pressure (1.0 if cell is 1 atom from exploding, else 0)
     * Ch 3: Vacancy (1 - atoms/maxAtoms, how much room is left)
     * Ch 4: My threat (count of adjacent enemy critical cells / 8)
     * Ch 5: My opportunity (count of adjacent enemy cells / 8)
     * Ch 6: Chain potential (count of adjacent friendly critical cells / 8)
     * Ch 7: Territory (+1 mine, -1 enemy, 0 empty)
     * Ch 8: Cell capacity (maxAtoms / 8)
     * Ch 9: Is valid move (1 if I can place here, else 0)
     */
    public double[] constructInputVector(FastTrainingBoard board, TrainingPlayer perspective) {
        double[] input = new double[2890]; // 17 * 17 * 10

        // Pre-compute valid moves for channel 9
        int[] validMoves = board.getValidMoveIndices(perspective);
        boolean[] isValid = new boolean[board.activeCellCount];
        for (int v : validMoves)
            isValid[v] = true;

        int idx = 0;
        for (int y = 0; y < 17; y++) {
            for (int x = 0; x < 17; x++) {
                int cellIdx = board.gridToIndex[x][y];
                if (cellIdx != -1) {
                    int atoms = board.atoms[cellIdx];
                    int maxA = board.maxAtomsArr[cellIdx];
                    TrainingPlayer owner = board.owners[cellIdx];
                    boolean isMine = owner == perspective;
                    boolean isEnemy = owner != null && owner != perspective && owner != TrainingPlayer.Dead;
                    double fillLevel = maxA > 0 ? (double) atoms / maxA : 0;

                    // Ch 0: My atom fill level
                    input[idx++] = isMine ? fillLevel : 0;

                    // Ch 1: Enemy atom fill level
                    input[idx++] = isEnemy ? fillLevel : 0;

                    // Ch 2: Pressure (about to explode?)
                    input[idx++] = (atoms >= maxA - 1 && atoms > 0) ? 1.0 : 0.0;

                    // Ch 3: Vacancy (room left)
                    input[idx++] = maxA > 0 ? 1.0 - fillLevel : 0;

                    // Ch 4: My threat (how many adjacent enemy critical cells?)
                    int threatCount = 0;
                    int opportunityCount = 0;
                    int chainCount = 0;

                    for (int adj : board.explosionTargetsArr[cellIdx]) {
                        TrainingPlayer adjOwner = board.owners[adj];
                        if (adjOwner != null && adjOwner != perspective && adjOwner != TrainingPlayer.Dead) {
                            opportunityCount++;
                            if (board.atoms[adj] >= board.maxAtomsArr[adj] - 1) {
                                threatCount++;
                            }
                        }
                        if (adjOwner == perspective && board.atoms[adj] >= board.maxAtomsArr[adj] - 1) {
                            chainCount++;
                        }
                    }

                    input[idx++] = threatCount / 8.0; // Ch 4: My threat
                    input[idx++] = opportunityCount / 8.0; // Ch 5: My opportunity
                    input[idx++] = chainCount / 8.0; // Ch 6: Chain potential

                    // Ch 7: Territory (-1 to +1)
                    input[idx++] = isMine ? 1.0 : (isEnemy ? -1.0 : 0.0);

                    // Ch 8: Cell capacity
                    input[idx++] = Math.min(maxA, 8) / 8.0;

                    // Ch 9: Is valid move
                    input[idx++] = isValid[cellIdx] ? 1.0 : 0.0;

                } else {
                    // Empty space: 10 zeros
                    for (int c = 0; c < 10; c++)
                        input[idx++] = 0;
                }
            }
        }
        return input;
    }

    public static void saveBrain(NeuralNet brain, String filename) {
        File tempFile = new File(filename + ".tmp");
        File targetFile = new File(filename);
        try (ObjectOutputStream out = new ObjectOutputStream(new FileOutputStream(tempFile))) {
            out.writeObject(brain);
            out.flush();
        } catch (IOException e) {
            e.printStackTrace();
            return;
        }

        // Atomically replace the old save with the new one
        if (targetFile.exists()) {
            targetFile.delete();
        }
        tempFile.renameTo(targetFile);
    }

    public static NeuralNet loadBrain(String filename) {
        try (ObjectInputStream in = new ObjectInputStream(new FileInputStream(filename))) {
            return (NeuralNet) in.readObject();
        } catch (IOException | ClassNotFoundException e) {
            e.printStackTrace();
            return null;
        }
    }

    public static class TrainerState {
        public int episodes = 0;
        public double bestReward = -Double.MAX_VALUE;
        public double epsilon = 1.0;
        public double temperature = 2.0;
        public double currentLR = 0.0005;
        public boolean selfPlayMode = false;
        public double bestWinRate = 0.0;
        public double currentWinRateEma = 0.5;
        public String winHistoryStr = "";          // Compact "WWLWLLL..." encoding
        public String winRateEmaHistoryStr = "";   // Comma-separated doubles
    }

    /**
     * Save the full training state to a human-readable key=value text file.
     * Forward-compatible: unknown keys are ignored on load, missing keys use defaults.
     */
    public void saveFullTrainerState(String filename) {
        try (java.io.PrintWriter out = new java.io.PrintWriter(filename + ".meta")) {
            out.println("episodes=" + totalEpisodesPlayed.get());
            out.println("bestReward=" + currentBestReward);
            out.println("epsilon=" + epsilon);
            out.println("temperature=" + temperature);
            out.println("currentLR=" + currentLR);
            out.println("selfPlayMode=" + selfPlayMode);
            out.println("bestWinRate=" + bestWinRate);
            out.println("currentWinRateEma=" + currentWinRateEma);

            // Encode win history as compact W/L string
            StringBuilder wh = new StringBuilder();
            synchronized (winHistory) {
                for (Boolean w : winHistory) {
                    wh.append(w ? 'W' : 'L');
                }
            }
            out.println("winHistory=" + wh.toString());

            // Encode win rate EMA history as comma-separated doubles
            StringBuilder ema = new StringBuilder();
            synchronized (winHistory) {
                for (int i = 0; i < winRateEmaHistory.size(); i++) {
                    if (i > 0) ema.append(',');
                    ema.append(String.format("%.6f", winRateEmaHistory.get(i)));
                }
            }
            out.println("winRateEmaHistory=" + ema.toString());
        } catch (Exception e) {
            e.printStackTrace();
        }
    }

    /**
     * Restore the full training state from the meta file.
     * Supports both the old 2-line format (episodes + bestReward) and the new key=value format.
     */
    public static TrainerState loadTrainerState(String filename) {
        TrainerState state = new TrainerState();
        File file = new File(filename + ".meta");
        if (!file.exists()) return state;

        try (java.io.BufferedReader reader = new java.io.BufferedReader(new java.io.FileReader(file))) {
            String firstLine = reader.readLine();
            if (firstLine == null) return state;

            // Detect format: old format starts with a plain number, new format starts with "key="
            if (firstLine.contains("=")) {
                // New key=value format
                parseKeyValue(state, firstLine);
                String line;
                while ((line = reader.readLine()) != null) {
                    parseKeyValue(state, line);
                }
            } else {
                // Legacy 2-line format: episodes on line 1, bestReward on line 2
                try { state.episodes = Integer.parseInt(firstLine.trim()); } catch (Exception e) {}
                String secondLine = reader.readLine();
                if (secondLine != null) {
                    try { state.bestReward = Double.parseDouble(secondLine.trim()); } catch (Exception e) {}
                }
            }
        } catch (Exception e) {
            e.printStackTrace();
        }
        return state;
    }

    private static void parseKeyValue(TrainerState state, String line) {
        int eq = line.indexOf('=');
        if (eq < 0) return;
        String key = line.substring(0, eq).trim();
        String val = line.substring(eq + 1).trim();
        try {
            switch (key) {
                case "episodes":          state.episodes = Integer.parseInt(val); break;
                case "bestReward":        state.bestReward = Double.parseDouble(val); break;
                case "epsilon":           state.epsilon = Double.parseDouble(val); break;
                case "temperature":       state.temperature = Double.parseDouble(val); break;
                case "currentLR":         state.currentLR = Double.parseDouble(val); break;
                case "selfPlayMode":      state.selfPlayMode = Boolean.parseBoolean(val); break;
                case "bestWinRate":        state.bestWinRate = Double.parseDouble(val); break;
                case "currentWinRateEma": state.currentWinRateEma = Double.parseDouble(val); break;
                case "winHistory":        state.winHistoryStr = val; break;
                case "winRateEmaHistory": state.winRateEmaHistoryStr = val; break;
            }
        } catch (Exception e) {
            // Silently skip malformed values
        }
    }

    /**
     * Apply a loaded TrainerState to restore all volatile fields.
     */
    private void restoreFromState(TrainerState state) {
        totalEpisodesPlayed.set(state.episodes);
        currentBestReward = state.bestReward;
        epsilon = state.epsilon;
        temperature = state.temperature;
        currentLR = state.currentLR;
        selfPlayMode = state.selfPlayMode;
        bestWinRate = state.bestWinRate;
        currentWinRateEma = state.currentWinRateEma;

        // Restore win history from compact string
        if (state.winHistoryStr != null && !state.winHistoryStr.isEmpty()) {
            synchronized (winHistory) {
                winHistory.clear();
                for (char c : state.winHistoryStr.toCharArray()) {
                    winHistory.add(c == 'W');
                }
            }
        }

        // Restore win rate EMA history
        if (state.winRateEmaHistoryStr != null && !state.winRateEmaHistoryStr.isEmpty()) {
            synchronized (winHistory) {
                winRateEmaHistory.clear();
                for (String s : state.winRateEmaHistoryStr.split(",")) {
                    try {
                        winRateEmaHistory.add(Double.parseDouble(s.trim()));
                    } catch (Exception e) {}
                }
            }
        }
    }

    /**
     * Legacy save method kept for the best brain save (minimal data).
     */
    public static void saveTrainerState(int episodes, double bestReward, String filename) {
        try (java.io.PrintWriter out = new java.io.PrintWriter(filename + ".meta")) {
            out.println("episodes=" + episodes);
            out.println("bestReward=" + bestReward);
        } catch (Exception e) {
        }
    }
}