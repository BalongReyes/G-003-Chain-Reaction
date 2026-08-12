package ManagerSystem.Handlers.HandlerBotLogic;

import DataSystem.Data.Player;
import MainSystem.Main.Main;
import MainSystem.Object.Cell;
import MachineLearningSystem.NeuralNet;
import MachineLearningSystem.Trainer;
import MachineLearningSystem.FastSimulationBoard;

import java.io.File;

/**
 * BotLogicEvo — The resulting bot from Neural Evolution Training.
 * It does no deep search; it relies purely on the intuitive pattern recognition
 * of its trained Neural Network to instantly evaluate the board and pick a move.
 */
public class BotLogicEvo {

    private static java.util.Map<Player, MachineLearningSystem.BrainVisualizerUI> visualizers = new java.util.HashMap<>();
    private static NeuralNet cachedBrain = null;

    public static Cell calculateBestMove(Player botPlayer, Main main) {
        
        // 1. Load the Brain (if it exists)
        if (cachedBrain == null) {
            File brainFile = new File(Trainer.SAVE_FILE);
            if (brainFile.exists()) {
                cachedBrain = Trainer.loadBrain(Trainer.SAVE_FILE);
                if (cachedBrain == null) {
                    System.err.println("[BotLogicEvo] Warning: Brain file corrupted! Using random brain.");
                    cachedBrain = new NeuralNet(new int[]{1156, 768, 512, 289}); // Untrained random brain
                }
            } else {
                // If no trained brain exists yet, fallback to a random brain or basic bot logic
                System.err.println("[BotLogicEvo] Warning: No trained brain found! Start Trainer first.");
                cachedBrain = new NeuralNet(new int[]{1156, 768, 512, 289}); // Untrained random brain
            }
        }
        NeuralNet brain = cachedBrain;

        // 2. Prepare the environment
        FastSimulationBoard board = new FastSimulationBoard(main);
        int[] validMoves = board.getValidMoveIndices(botPlayer);
        
        if (validMoves.length == 0) return null;
        if (validMoves.length == 1) return board.indexToCell[validMoves[0]];

        // 3. Construct Input Vector
        double[] inputVector = new double[1156];
        int idx = 0;
        int pMask = (1 << botPlayer.ordinal());

        for (int y = 0; y < 17; y++) {
            for (int x = 0; x < 17; x++) {
                int cellIdx = board.gridToIndex[x][y];
                
                if (cellIdx != -1) {
                    int mask = board.atomMaskArr[cellIdx];
                    boolean myAtom = (mask & (1 << botPlayer.ordinal())) != 0;
                    boolean enemyAtom = (mask & ~(1 << botPlayer.ordinal())) != 0;
                    
                    // Feature 1: 1.0 if strictly owned by me
                    inputVector[idx++] = myAtom ? 1.0 : 0.0;
                    
                    // Feature 2: 1.0 if strictly owned by an enemy
                    inputVector[idx++] = enemyAtom ? 1.0 : 0.0;
                    
                    // Feature 3: Number of atoms currently in the cell
                    inputVector[idx++] = (double) board.atoms[cellIdx] / 4.0;
                    
                    // Feature 4: Max atoms (critical mass threshold). Clamped to 5 to prevent exploding gradients from BlackHole cells.
                    inputVector[idx++] = (double) Math.min(board.maxAtomsArr[cellIdx], 5) / 4.0;
                } else {
                    inputVector[idx++] = 0;
                    inputVector[idx++] = 0;
                    inputVector[idx++] = 0;
                    inputVector[idx++] = 0;
                }
            }
        }

        // 4. Ask the Neural Network for its opinion
        double[] outputScores = brain.forward(inputVector);
        
        // 5. Pick the legal move with the highest network score
        double bestScore = -Double.MAX_VALUE;
        int chosenMoveIdx = validMoves[0];
        int visualizerChosenMoveIdx = 0;

        for (int moveIdx : validMoves) {
            MainSystem.Object.Cell c = board.indexToCell[moveIdx];
            int rx = Math.max(0, Math.min(16, c.rx));
            int ry = Math.max(0, Math.min(16, c.ry));
            
            int outputIdx = ry * 17 + rx;
            
            if (outputScores[outputIdx] > bestScore) {
                bestScore = outputScores[outputIdx];
                chosenMoveIdx = moveIdx;
                visualizerChosenMoveIdx = outputIdx;
            }
        }

        // Update the visualizer
        if (botPlayer.drawVisualizer) {
            MachineLearningSystem.BrainVisualizerUI visualizer = visualizers.get(botPlayer);
            if (visualizer == null) {
                visualizer = new MachineLearningSystem.BrainVisualizerUI();
                visualizer.setTitle("Evo Brain Visualizer - " + botPlayer.name);
                visualizers.put(botPlayer, visualizer);
            }
            MachineLearningSystem.FastTrainingBoard visualizerBoard = new MachineLearningSystem.FastTrainingBoard(main);
            visualizer.update(brain, visualizerChosenMoveIdx, false, visualizerBoard);
        }

        return board.indexToCell[chosenMoveIdx];
    }
}
