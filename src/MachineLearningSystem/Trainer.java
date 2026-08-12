package MachineLearningSystem;

import DataSystem.Data.TrainingPlayer;
import MainSystem.Main.Main;

import java.io.*;
import java.util.List;

/**
 * Deep Q-Learning Trainer for Evo.
 */
public class Trainer extends Thread {
    public static final String SAVE_FILE = "evo_best_brain.dat";

    public static TrainingPlayer[] TRAINING_ENEMIES = {
            TrainingPlayer.Player2, TrainingPlayer.Player3, TrainingPlayer.Player4,
            TrainingPlayer.Player5, TrainingPlayer.Player6, TrainingPlayer.Player7, TrainingPlayer.Player8
    };

    private final Main main;

    private final int maxEpisodes = 100000;
    private final int[] architecture = { 2312, 768, 512, 289 };

    private NeuralNet brain;
    private NeuralNet targetBrain;
    private NeuralNet bestBrain;
    private ReplayBuffer replayBuffer;
    public final java.util.List<Boolean> winHistory = new java.util.ArrayList<>();

    private double epsilon = 1.0;
    private final double epsilonDecay = 0.9995;
    private final double epsilonMin = 0.05;
    private final double gamma = 0.99;
    private final double learningRate = 0.001;
    private final int batchSize = 64;

    public volatile boolean isRunning = true;
    private BrainVisualizerUI visualizer;

    public Trainer(Main main) {
        this.main = main;
        this.visualizer = new BrainVisualizerUI(this);
        this.visualizer.setVisible(true);

        this.replayBuffer = new ReplayBuffer(50000); // 50k experiences

        File brainFile = new File(SAVE_FILE);
        if (brainFile.exists()) {
            brain = loadBrain(SAVE_FILE);
            if (brain == null || !java.util.Arrays.equals(brain.layerSizes, architecture)) {
                System.out.println("Architecture changed. Creating new Neural Net.");
                brain = new NeuralNet(architecture);
            }
        } else {
            brain = new NeuralNet(architecture);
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

    @Override
    public void run() {
        if (visualizer != null) visualizer.updateStatus("Starting Deep Q-Learning...");
        FastTrainingBoard baseBoard = new FastTrainingBoard(main);
        
        for (int ep = 1; ep <= maxEpisodes && isRunning; ep++) {
            if (visualizer != null) {
                visualizer.updateGeneration(ep); 
                visualizer.updatePopulationProgress(ep, maxEpisodes);
                visualizer.updateStatus(String.format("Episode %d (Epsilon: %.3f, Mem: %d)", ep, epsilon, replayBuffer.size()));
            }
            
            // Visualize every single episode for a fluid real-time look into the brain.
            // Note: This slows down raw training speed since the UI has to render thousands of nodes per move.
            boolean visualize = true; 
            double episodeReward = playEpisode(baseBoard, visualize);
            
            if (visualizer != null) visualizer.updateBestFitness(episodeReward); 
            
            if (replayBuffer.size() >= batchSize) {
                trainBatch();
            }

            if (epsilon > epsilonMin) {
                epsilon *= epsilonDecay;
            }

            if (ep % 100 == 0) {
                targetBrain = brain.cloneNet();
            }
            if (ep % 1000 == 0) {
                bestBrain = targetBrain.cloneNet();
            }

            if (ep % 50 == 0 || ep == 1) {
                if (visualizer != null) visualizer.updateStatus("Saving Best Brain...");
                if (bestBrain != null) {
                    saveBrain(bestBrain, SAVE_FILE);
                } else {
                    saveBrain(brain, SAVE_FILE);
                }
                if (visualizer != null) {
                    visualizer.showNotification(String.valueOf(ep));
                }
            }
        }
        
        if (bestBrain != null) saveBrain(bestBrain, SAVE_FILE); else saveBrain(brain, SAVE_FILE);
        if (visualizer != null) {
            visualizer.updateStatus("Training Complete!");
        }
    }

    private void trainBatch() {
        List<ReplayBuffer.Experience> batch = replayBuffer.sample(batchSize);
        
        for (ReplayBuffer.Experience exp : batch) {
            double[] currentQs = brain.forward(exp.state);
            
            double targetQ = exp.reward;
            if (!exp.done && exp.nextState != null) {
                double[] nextQs = targetBrain.forward(exp.nextState);
                double maxNextQ = -Double.MAX_VALUE;
                for (double q : nextQs) {
                    if (q > maxNextQ) maxNextQ = q;
                }
                targetQ += gamma * maxNextQ;
            }
            
            double[] targetOutputs = currentQs.clone();
            targetOutputs[exp.actionIndex] = targetQ;
            
            brain.forward(exp.state); // Set activations again
            brain.backward(targetOutputs, learningRate);
        }
    }

    private double playEpisode(FastTrainingBoard baseBoard, boolean visualize) {
        FastTrainingBoard board = new FastTrainingBoard(baseBoard);
        TrainingPlayer evoPlayer = TrainingPlayer.Player1;

        for (int i = 0; i < board.isPlayerInGame.length; i++) board.isPlayerInGame[i] = false;
        board.isPlayerInGame[TrainingPlayer.Player1.ordinal()] = true;
        for (TrainingPlayer p : TRAINING_ENEMIES) board.isPlayerInGame[p.ordinal()] = true;

        TrainingPlayer[] activePlayers = new TrainingPlayer[TRAINING_ENEMIES.length + 1];
        activePlayers[0] = TrainingPlayer.Player1;
        System.arraycopy(TRAINING_ENEMIES, 0, activePlayers, 1, TRAINING_ENEMIES.length);
        TrainingPlayer currentPlayer = activePlayers[(int) (Math.random() * activePlayers.length)];
        
        int moves = 0;
        double totalEvoReward = 0;
        
        double[] lastEvoState = null;
        int lastEvoAction = -1;
        double lastEvoReward = 0.0;

        while (true) {
            if (moves > 2000) { // Timeout
                if (lastEvoState != null) replayBuffer.add(lastEvoState, lastEvoAction, lastEvoReward - 100, null, true);
                synchronized (winHistory) { winHistory.add(false); if (winHistory.size() > 200) winHistory.remove(0); }
                break;
            }

            int[] validMoves = board.getValidMoveIndices(currentPlayer);
            if (validMoves.length == 0) {
                board.isPlayerInGame[currentPlayer.ordinal()] = false;
                
                if (currentPlayer == evoPlayer) {
                    if (lastEvoState != null) replayBuffer.add(lastEvoState, lastEvoAction, -2000, null, true);
                    synchronized (winHistory) { winHistory.add(true); if (winHistory.size() > 200) winHistory.remove(0); } // Evo died -> BestBrain WIN
                    return totalEvoReward - 2000;
                } else {
                    boolean enemiesAlive = false;
                    for (TrainingPlayer enemy : TRAINING_ENEMIES) {
                        if (board.isPlayerInGame[enemy.ordinal()]) enemiesAlive = true;
                    }
                    if (!enemiesAlive) {
                        if (lastEvoState != null) replayBuffer.add(lastEvoState, lastEvoAction, 10000, null, true);
                        synchronized (winHistory) { winHistory.add(false); if (winHistory.size() > 200) winHistory.remove(0); } // Enemies died -> BestBrain LOSS
                        return totalEvoReward + 10000;
                    }
                }
                currentPlayer = board.getNextPlayer(currentPlayer);
                continue;
            }

            int chosenMove = -1;
            int chosenActionIndex = -1;
            double[] currentState = null;

            if (currentPlayer == evoPlayer) {
                currentState = constructInputVector(board, currentPlayer);
                
                // ALWAYS run a forward pass so the visualizer gets the real-time thought process
                // for the current board state, even if we decide to take a random action (epsilon).
                double[] qValues = brain.forward(currentState);
                
                if (Math.random() < epsilon) {
                    chosenMove = validMoves[(int) (Math.random() * validMoves.length)];
                    MainSystem.Object.Cell c = board.indexToCell[chosenMove];
                    int rx = Math.max(0, Math.min(16, c.rx));
                    int ry = Math.max(0, Math.min(16, c.ry));
                    chosenActionIndex = ry * 17 + rx;
                } else {
                    double bestQ = -Double.MAX_VALUE;
                    for (int m : validMoves) {
                        MainSystem.Object.Cell c = board.indexToCell[m];
                        int rx = Math.max(0, Math.min(16, c.rx));
                        int ry = Math.max(0, Math.min(16, c.ry));
                        int idx = ry * 17 + rx;
                        
                        if (qValues[idx] > bestQ) {
                            bestQ = qValues[idx];
                            chosenMove = m;
                            chosenActionIndex = idx;
                        }
                    }
                    if (chosenMove == -1) {
                        chosenMove = validMoves[0];
                        MainSystem.Object.Cell c = board.indexToCell[chosenMove];
                        int rx = Math.max(0, Math.min(16, c.rx));
                        int ry = Math.max(0, Math.min(16, c.ry));
                        chosenActionIndex = ry * 17 + rx;
                    }
                }
                
                if (visualize && visualizer != null) {
                    visualizer.update(brain, chosenActionIndex, false, board);
                }
                
            } else {
                if (currentPlayer.botType == DataSystem.Data.BotType.GEMINI3) {
                    chosenMove = BotLogicGemini3Training.calculateBestMoveFastMode(currentPlayer, board, 10);
                    if (chosenMove == -1) chosenMove = validMoves[(int) (Math.random() * validMoves.length)];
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
                            if (chosenMove == -1) chosenMove = validMoves[0];
                        }
                    } else {
                        chosenMove = validMoves[(int) (Math.random() * validMoves.length)];
                    }
                }
            }

            double delta = board.applyMoveIdx(chosenMove, currentPlayer);
            
            if (delta >= 1_000_000_000) { // Current player won
                if (currentPlayer == evoPlayer) {
                    if (lastEvoState != null) replayBuffer.add(lastEvoState, lastEvoAction, 10000, null, true);
                    synchronized (winHistory) { winHistory.add(false); if (winHistory.size() > 200) winHistory.remove(0); } // Evo wins -> BestBrain LOSS
                    return totalEvoReward + 10000;
                } else {
                    if (lastEvoState != null) replayBuffer.add(lastEvoState, lastEvoAction, -2000, null, true);
                    synchronized (winHistory) { winHistory.add(true); if (winHistory.size() > 200) winHistory.remove(0); } // Enemy wins -> BestBrain WIN
                    return totalEvoReward - 2000;
                }
            } else if (delta <= -1_000_000_000) { // Current player suicided
                if (currentPlayer == evoPlayer) {
                    if (lastEvoState != null) replayBuffer.add(lastEvoState, lastEvoAction, -2000, null, true);
                    synchronized (winHistory) { winHistory.add(true); if (winHistory.size() > 200) winHistory.remove(0); } // Evo suicided -> BestBrain WIN
                    return totalEvoReward - 2000;
                }
            }

            if (currentPlayer == evoPlayer) {
                double reward = delta - 1; // Small speed penalty
                totalEvoReward += reward;
                
                if (lastEvoState != null) {
                    replayBuffer.add(lastEvoState, lastEvoAction, lastEvoReward, currentState, false);
                }
                
                lastEvoState = currentState;
                lastEvoAction = chosenActionIndex;
                lastEvoReward = reward;
            }

            currentPlayer = board.getNextPlayer(currentPlayer);
            moves++;
        }
        
        return totalEvoReward;
    }

    public double[] constructInputVector(FastTrainingBoard board, TrainingPlayer perspective) {
        double[] input = new double[1156];
        int idx = 0;
        
        for (int y = 0; y < 17; y++) {
            for (int x = 0; x < 17; x++) {
                int cellIdx = board.gridToIndex[x][y];
                if (cellIdx != -1) {
                    int mask = board.atomMaskArr[cellIdx];
                    boolean myAtom = (mask & (1 << perspective.ordinal())) != 0;
                    boolean enemyAtom = (mask & ~(1 << perspective.ordinal())) != 0;
                    
                    input[idx++] = myAtom ? 1.0 : 0.0;
                    input[idx++] = enemyAtom ? 1.0 : 0.0;
                    input[idx++] = (double) board.atoms[cellIdx] / 4.0;
                    input[idx++] = (double) Math.min(board.maxAtomsArr[cellIdx], 5) / 4.0;
                } else {
                    input[idx++] = 0; input[idx++] = 0; input[idx++] = 0; input[idx++] = 0;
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
}
