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
 * 
 * Uses 10-channel strategic input encoding matching the Trainer:
 * Ch 0: My atom fill level
 * Ch 1: Enemy atom fill level
 * Ch 2: Pressure (about to explode)
 * Ch 3: Vacancy (room left)
 * Ch 4: Threat (adjacent enemy critical cells)
 * Ch 5: Opportunity (adjacent enemy cells)
 * Ch 6: Chain potential (adjacent friendly critical cells)
 * Ch 7: Territory (+1/-1/0)
 * Ch 8: Cell capacity
 * Ch 9: Is valid move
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
                    cachedBrain = new NeuralNet(new int[]{4624, 1024, 512, 256, 289});
                }
            } else {
                System.err.println("[BotLogicEvo] Warning: No trained brain found! Start Trainer first.");
                cachedBrain = new NeuralNet(new int[]{4624, 1024, 512, 256, 289});
            }
        }
        NeuralNet brain = cachedBrain;

        // 2. Prepare the environment
        FastSimulationBoard board = new FastSimulationBoard(main);
        int[] validMoves = board.getValidMoveIndices(botPlayer);
        
        if (validMoves.length == 0) return null;
        if (validMoves.length == 1) return board.indexToCell[validMoves[0]];

        // 3. Construct 10-channel Input Vector (matching Trainer format)
        boolean[] isValid = new boolean[board.activeCellCount];
        for (int v : validMoves) isValid[v] = true;
        
        double[] inputVector = new double[2890]; // 17*17*10
        int idx = 0;
        int pMask = (1 << botPlayer.ordinal());

        for (int y = 0; y < 17; y++) {
            for (int x = 0; x < 17; x++) {
                int cellIdx = board.gridToIndex[x][y];
                
                if (cellIdx != -1) {
                    int atoms = board.atoms[cellIdx];
                    int maxA = board.maxAtomsArr[cellIdx];
                    Player owner = board.owners[cellIdx];
                    boolean isMine = owner == botPlayer;
                    boolean isEnemy = owner != null && owner != botPlayer && owner != Player.Dead;
                    double fillLevel = maxA > 0 ? (double) atoms / maxA : 0;
                    
                    // Ch 0: My atom fill level
                    inputVector[idx++] = isMine ? fillLevel : 0;
                    
                    // Ch 1: Enemy atom fill level
                    inputVector[idx++] = isEnemy ? fillLevel : 0;
                    
                    // Ch 2: Pressure
                    inputVector[idx++] = (atoms >= maxA - 1 && atoms > 0) ? 1.0 : 0.0;
                    
                    // Ch 3: Vacancy
                    inputVector[idx++] = maxA > 0 ? 1.0 - fillLevel : 0;
                    
                    // Ch 4-6: Threat, Opportunity, Chain potential
                    int threatCount = 0;
                    int opportunityCount = 0;
                    int chainCount = 0;
                    
                    for (int adj : board.explosionTargetsArr[cellIdx]) {
                        Player adjOwner = board.owners[adj];
                        if (adjOwner != null && adjOwner != botPlayer && adjOwner != Player.Dead) {
                            opportunityCount++;
                            if (board.atoms[adj] >= board.maxAtomsArr[adj] - 1) {
                                threatCount++;
                            }
                        }
                        if (adjOwner == botPlayer && board.atoms[adj] >= board.maxAtomsArr[adj] - 1) {
                            chainCount++;
                        }
                    }
                    
                    inputVector[idx++] = threatCount / 8.0;
                    inputVector[idx++] = opportunityCount / 8.0;
                    inputVector[idx++] = chainCount / 8.0;
                    
                    // Ch 7: Territory
                    inputVector[idx++] = isMine ? 1.0 : (isEnemy ? -1.0 : 0.0);
                    
                    // Ch 8: Cell capacity
                    inputVector[idx++] = Math.min(maxA, 8) / 8.0;
                    
                    // Ch 9: Is valid move
                    inputVector[idx++] = isValid[cellIdx] ? 1.0 : 0.0;
                } else {
                    for (int c = 0; c < 10; c++) inputVector[idx++] = 0;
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
