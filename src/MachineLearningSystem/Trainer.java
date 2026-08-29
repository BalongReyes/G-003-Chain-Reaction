package MachineLearningSystem;

import DataSystem.Data.TrainingPlayer;
import MainSystem.Main.Main;
import java.io.*;
import java.util.List;

/**
 * Deep Q-Learning Trainer for Evo with:
 * - 10-channel strategic input encoding (threat/opportunity/chain/territory)
 * - Double DQN (eliminates Q-value overestimation)
 * - Prioritized Experience Replay (focuses on critical moments)
 * - 3-step returns (faster reward propagation)
 * - Boltzmann softmax exploration (smarter than epsilon-greedy)
 * - Cosine LR annealing (stable late-stage training)
 * - Curriculum training (1v1 → 1v3 → 1v7)
 * - Balanced strategic reward shaping (attack, defense, territory)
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

    private volatile double epsilon = 1.0;
    private final double epsilonDecayPerEpisode = 0.999; // Decay per episode, not per batch
    private final double epsilonMin = 0.03;
    private final double gamma = 0.99;
    private final int batchSize = 64;
    private final int nSteps = 3; // N-step returns for faster reward propagation

    // Cosine annealing learning rate
    private final double lrMax = 0.001;
    private final double lrMin = 0.00005;
    private volatile double currentLR = 0.001;

    // Boltzmann exploration temperature
    private volatile double temperature = 2.0;
    private final double temperatureDecay = 0.999;
    private final double temperatureMin = 0.1;

    public volatile boolean isRunning = true;
    private BrainVisualizerUI visualizer;

    public final java.util.concurrent.atomic.AtomicInteger totalEpisodesPlayed = new java.util.concurrent.atomic.AtomicInteger(
            0);
    private double currentBestReward = -Double.MAX_VALUE;
    private final Object rewardLock = new Object();

    public Trainer(Main main) {
        this.main = main;
        this.visualizer = new BrainVisualizerUI(this);
        this.visualizer.setVisible(true);

        this.replayBuffer = new ReplayBuffer(250000); // 250k experiences for richer signal diversity

        File fLast = new File(LAST_SAVE_FILE);
        File fBest = new File(SAVE_FILE);

        if (fBest.exists()) {
            TrainerState bestState = loadTrainerState(SAVE_FILE);
            currentBestReward = bestState.bestReward;
        }

        if (fLast.exists()) {
            brain = loadBrain(LAST_SAVE_FILE);
            TrainerState lastState = loadTrainerState(LAST_SAVE_FILE);
            totalEpisodesPlayed.set(lastState.episodes);
            if (visualizer != null)
                visualizer.updateStatus("Loaded saved brain (Ep " + lastState.episodes + ")");
        } else if (fBest.exists()) {
            brain = loadBrain(SAVE_FILE);
            TrainerState bestState = loadTrainerState(SAVE_FILE);
            totalEpisodesPlayed.set(bestState.episodes);
            if (visualizer != null)
                visualizer.updateStatus("Loaded best brain fallback (Ep " + bestState.episodes + ")");
        } else {
            brain = new NeuralNet(architecture);
            if (visualizer != null)
                visualizer.updateStatus("Created new brain");
        }
        targetBrain = brain.cloneNet();
        bestBrain = brain.cloneNet();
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
        public final int id;
        public int localEpisodes = 0;
        public double lastReward = 0;

        public WorkerThread(int id, Main main) {
            super("Trainer-Worker-" + id);
            this.id = id;
            this.mainRef = main;
            this.localBrain = new NeuralNet(architecture);
            this.localBrain.copyWeightsFrom(brain);
        }

        @Override
        public void run() {
            FastTrainingBoard baseBoard = new FastTrainingBoard(mainRef);
            while (isRunning && Trainer.this.isRunning) {
                if (localEpisodes % 10 == 0) {
                    localBrain.copyWeightsFrom(brain);
                }
                boolean visualize = (this.getName().endsWith("-0")) && (localEpisodes % 5 == 0);
                double reward = playEpisode(baseBoard, visualize, localEpisodes, localBrain);

                int globalEp = totalEpisodesPlayed.incrementAndGet();

                synchronized (rewardLock) {
                    if (reward > currentBestReward) {
                        currentBestReward = reward;
                        // Found new empirical best: publish local weights to bestBrain
                        synchronized (bestBrain) {
                            bestBrain.copyWeightsFrom(localBrain);
                            saveBrain(bestBrain, SAVE_FILE);
                            saveTrainerState(globalEp, reward, SAVE_FILE);
                        }
                        if (visualizer != null) {
                            javax.swing.SwingUtilities.invokeLater(() -> {
                                visualizer.showBestSavedNotification(String.format("%,d", globalEp));
                            });
                        }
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

                // Decay exploration per episode (all workers share these volatile fields)
                if (epsilon > epsilonMin) {
                    epsilon = Math.max(epsilonMin, epsilon * epsilonDecayPerEpisode);
                }
                if (temperature > temperatureMin) {
                    temperature = Math.max(temperatureMin, temperature * temperatureDecay);
                }
                // Cosine annealing LR based on global episode count
                double progress = Math.min(1.0, (double) globalEp / maxEpisodes);
                currentLR = lrMin + 0.5 * (lrMax - lrMin) * (1.0 + Math.cos(Math.PI * progress));
            }
        }
    }

    @Override
    public void run() {
        if (visualizer != null)
            visualizer.updateStatus("Starting Async Deep Q-Learning v2...");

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

            if (now - lastSaveTime > 15000) { // Every 15 seconds
                targetBrain.copyWeightsFrom(brain);

                if (visualizer != null) {
                    final int savedEp = totalEpisodesPlayed.get();
                    javax.swing.SwingUtilities.invokeLater(() -> {
                        visualizer.updateStatus("Saving Last Brain...");
                        visualizer.showNotification(String.format("%,d", savedEp));
                    });
                }
                saveBrain(targetBrain, LAST_SAVE_FILE);
                saveTrainerState(totalEpisodesPlayed.get(), currentBestReward, LAST_SAVE_FILE);
                lastSaveTime = now;
            }

            // Periodic target-network update by batches as well (stable schedule)
            final int TARGET_UPDATE_BATCHES = 100;
            if (totalBatches > 0 && totalBatches % TARGET_UPDATE_BATCHES == 0) {
                targetBrain.copyWeightsFrom(brain);
            }

            if (now - lastUITime > 500) { // Twice a second
                if (visualizer != null) {
                    final int bat = totalBatches;
                    final int mem = replayBuffer.size();
                    final double eps = epsilon;
                    final double temp = temperature;
                    final double lr = currentLR;
                    final int nw = numWorkers;
                    final int globalEp = totalEpisodesPlayed.get();

                    final double bestR;
                    synchronized (rewardLock) {
                        bestR = currentBestReward;
                    }

                    final List<WorkerStats> statsList = new java.util.ArrayList<>();
                    for (WorkerThread w : workers) {
                        statsList.add(new WorkerStats(w.id, w.localEpisodes, w.lastReward));
                    }

                    javax.swing.SwingUtilities.invokeLater(() -> {
                        visualizer.updateGeneration(globalEp);
                        visualizer.updatePopulationProgress(globalEp, maxEpisodes);
                        visualizer.updateWorkerStats(statsList);
                        if (bestR > -1000000)
                            visualizer.updateHighestRewardText(bestR);
                        visualizer.updateStatus(String.format("Workers: %d | Temp: %.3f | LR: %.6f | Mem: %,d | Batches: %,d",
                                nw, temp, lr, mem, bat));
                    });
                }
                lastUITime = now;
            }
        }

        for (WorkerThread w : workers)
            w.isRunning = false;

        saveBrain(targetBrain, LAST_SAVE_FILE);
        saveTrainerState(totalEpisodesPlayed.get(), currentBestReward, LAST_SAVE_FILE);
        if (visualizer != null) {
            javax.swing.SwingUtilities.invokeLater(() -> visualizer.updateStatus("Training Complete!"));
        }
    }

    /**
     * Curriculum training: gradually increase opponent count.
     */
    private String getCurriculumPhase(int episode) {
        if (episode <= 5000)
            return "1v1";
        if (episode <= 15000)
            return "1v3";
        return "1v7";
    }

    private TrainingPlayer[] getActiveEnemies(int episode) {
        if (episode <= 5000) {
            return new TrainingPlayer[] { TrainingPlayer.Player8 }; // Evo vs Gemini3
        } else if (episode <= 15000) {
            return new TrainingPlayer[] { TrainingPlayer.Player2, TrainingPlayer.Player8 }; // Evo vs Evo vs Gemini3
        } else {
            return TRAINING_ENEMIES;
        }
    }

    /**
     * Double DQN training with Prioritized Experience Replay.
     * 
     * Standard DQN: targetQ = reward + γ * max(targetNet.Q)
     * Double DQN: targetQ = reward + γ * targetNet.Q[argmax(brain.Q)]
     * 
     * The brain selects the best action, but the target network evaluates it.
     * This eliminates Q-value overestimation and produces more stable training.
     */
    private void trainBatch() {
        List<ReplayBuffer.PrioritizedSample> batch = replayBuffer.samplePrioritized(batchSize);
        // To reduce lock contention we perform forward computations outside the brain
        // lock
        // and only hold the lock when applying the backward update.
        for (ReplayBuffer.PrioritizedSample sample : batch) {
            ReplayBuffer.Experience exp = sample.experience;

            double targetQ = exp.reward;

            // Forward passes (may read slightly stale weights if another thread updates
            // concurrently)
            double[] currentQs = brain.forward(exp.state);
            double[] brainNextQs = null;
            double[] targetNextQs = null;
            if (!exp.done && exp.nextState != null) {
                brainNextQs = brain.forward(exp.nextState);
                targetNextQs = targetBrain.forward(exp.nextState);

                int bestAction = 0;
                double bestQ = brainNextQs[0];
                for (int i = 1; i < brainNextQs.length; i++) {
                    if (brainNextQs[i] > bestQ) {
                        bestQ = brainNextQs[i];
                        bestAction = i;
                    }
                }
                // Use gamma^nSteps because the stored reward already includes n-step discounted returns
                double nStepGamma = Math.pow(gamma, nSteps);
                targetQ += nStepGamma * targetNextQs[bestAction];
            }

            // Compute TD-error and update priority (ReplayBuffer methods are synchronized)
            double tdError = Math.abs(targetQ - currentQs[exp.actionIndex]);
            replayBuffer.updatePriority(sample.bufferIndex, tdError);

            double[] targetOutputs = currentQs.clone();
            targetOutputs[exp.actionIndex] = targetQ;

            double adjustedLR = currentLR * sample.isWeight;

            // Apply backward update while holding the brain lock to keep weight updates
            // atomic
            synchronized (brain) {
                // It's safe to call forward() here again if needed to ensure lastActivations
                // match,
                // but to avoid redundant computation we rely on previously computed
                // activations.
                brain.backward(targetOutputs, adjustedLR);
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
            // The "next state" for this n-step entry is the state n steps ahead
            replayBuffer.add(oldest.state, oldest.action, nStepReturn, finalNextState, done);
        }
    }

    private double playEpisode(FastTrainingBoard baseBoard, boolean visualize, int episode, NeuralNet currentBrain) {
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
        double totalFarmedPoints = 0;

        // N-step transition buffer
        java.util.Deque<NStepEntry> nStepBuffer = new java.util.ArrayDeque<>();
        double[] latestEvoState = null; // Track the most recent Evo state for next-state reference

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
                    // Add terminal penalty to the last entry in n-step buffer
                    if (!nStepBuffer.isEmpty()) {
                        nStepBuffer.peekLast().reward += -5000;
                    }
                    flushNStepBuffer(nStepBuffer, null, true);
                    recordGameOutcome(false); // Evo died -> Evo LOSS
                    return totalEvoReward - 5000;
                } else {
                    boolean enemiesAlive = false;
                    for (TrainingPlayer enemy : enemies) {
                        if (board.isPlayerInGame[enemy.ordinal()])
                            enemiesAlive = true;
                    }
                    if (!enemiesAlive) {
                        if (!nStepBuffer.isEmpty()) {
                            nStepBuffer.peekLast().reward += 5000;
                        }
                        flushNStepBuffer(nStepBuffer, null, true);
                        recordGameOutcome(true); // Enemies died -> Evo WIN
                        return totalEvoReward + 5000;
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
                            // Check if this critical enemy is adjacent to our cells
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
                // Pick moves proportional to exp(Q/temperature), so the AI explores
                // near-optimal moves much more than terrible ones.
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
                if (currentPlayer.botType == DataSystem.Data.BotType.GEMINI3) {
                    chosenMove = BotLogicGemini3Training.calculateBestMoveFastMode(currentPlayer, board, 10);
                    if (chosenMove == -1)
                        chosenMove = validMoves[(int) (Math.random() * validMoves.length)];
                } else {
                    if (bestBrain != null) {
                        if (Math.random() < 0.05) { // 5% Epsilon for enemies to ensure varied games
                            chosenMove = validMoves[(int) (Math.random() * validMoves.length)];
                        } else {
                            double[] enemyState = constructInputVector(board, currentPlayer);
                            double[] qVals = bestBrain.forward(enemyState);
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
                        }
                    } else {
                        chosenMove = validMoves[(int) (Math.random() * validMoves.length)];
                    }
                }
            }

            double delta = board.applyMoveIdx(chosenMove, currentPlayer);

            if (delta >= 1_000_000_000) { // Current player won
                if (currentPlayer == evoPlayer) {
                    if (!nStepBuffer.isEmpty()) {
                        nStepBuffer.peekLast().reward += 5000;
                    }
                    flushNStepBuffer(nStepBuffer, null, true);
                    recordGameOutcome(true); // Evo wins -> Evo WIN
                    return totalEvoReward + 5000;
                } else {
                    if (!nStepBuffer.isEmpty()) {
                        nStepBuffer.peekLast().reward += -5000;
                    }
                    flushNStepBuffer(nStepBuffer, null, true);
                    recordGameOutcome(false); // Enemy wins -> Evo LOSS
                    return totalEvoReward - 5000;
                }
            } else if (delta <= -1_000_000_000) { // Current player suicided
                if (currentPlayer == evoPlayer) {
                    if (!nStepBuffer.isEmpty()) {
                        nStepBuffer.peekLast().reward += -5000;
                    }
                    flushNStepBuffer(nStepBuffer, null, true);
                    recordGameOutcome(false); // Evo suicided -> Evo LOSS
                    return totalEvoReward - 5000;
                }
            }

            if (currentPlayer == evoPlayer) {
                double reward = (delta - 1) * 0.5; // Scaled down intermediate + speed penalty

                // === STRATEGIC REWARD SHAPING (all scaled 0.5x) ===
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
                double farmableReward = 0;

                if (territoryDelta > 0)
                    farmableReward += territoryDelta * 20; // Territory expansion (scaled)
                else if (territoryDelta < 0)
                    reward += territoryDelta * 30; // Punish territory loss (Always apply!)

                // Critical mass buildup (building pressure is good)
                int criticalDelta = evoCriticalAfter - evoCriticalBefore;
                if (criticalDelta > 0)
                    farmableReward += criticalDelta * 12;

                // Defensive save: we were under threat and placed to defuse
                if (evoUnderThreat && board.atoms[chosenMove] >= board.maxAtomsArr[chosenMove] - 1) {
                    farmableReward += 80; // Defensive play (scaled)
                }

                // Apply diminishing returns to farmable points
                // Cap the maximum farmable points per episode to ~2500 (scaled from 5000).
                double multiplier = 1.0 - (totalFarmedPoints / 2500.0);
                if (multiplier < 0)
                    multiplier = 0;

                double gainedPoints = farmableReward * multiplier;
                reward += gainedPoints;
                totalFarmedPoints += gainedPoints;

                // Punish ignoring growing enemy threats (Always apply!)
                int enemyCriticalGrowth = enemyCriticalAfter - enemyCriticalBefore;
                if (enemyCriticalGrowth > 0)
                    reward -= enemyCriticalGrowth * 10;

                totalEvoReward += reward;

                // Add to n-step buffer
                nStepBuffer.addLast(new NStepEntry(currentState, chosenActionIndex, reward));

                // When n-step buffer is full, flush the oldest entry with computed n-step return
                if (nStepBuffer.size() >= nSteps) {
                    NStepEntry oldest = nStepBuffer.pollFirst();
                    double nStepReturn = oldest.reward;
                    double discount = gamma;
                    for (NStepEntry entry : nStepBuffer) {
                        nStepReturn += discount * entry.reward;
                        discount *= gamma;
                    }
                    // Next state is the current state (n steps after the oldest entry)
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
    }

    public static void saveTrainerState(int episodes, double bestReward, String filename) {
        try (java.io.PrintWriter out = new java.io.PrintWriter(filename + ".meta")) {
            out.println(episodes);
            out.println(bestReward);
        } catch (Exception e) {
        }
    }

    public static TrainerState loadTrainerState(String filename) {
        TrainerState state = new TrainerState();
        try (java.util.Scanner in = new java.util.Scanner(new File(filename + ".meta"))) {
            if (in.hasNextInt())
                state.episodes = in.nextInt();
            if (in.hasNextDouble())
                state.bestReward = in.nextDouble();
        } catch (Exception e) {
        }
        return state;
    }
}