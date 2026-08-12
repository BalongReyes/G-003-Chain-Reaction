package MachineLearningSystem;

import DataSystem.Data.TrainingPlayer;
import DataSystem.ID.IDDirection;
import MainSystem.Main.Main;
import MainSystem.Object.Cell;
import MainSystem.Object.CellType.CellCannon;
import MainSystem.Object.CellType.CellTeleport;
import MainSystem.Object.CellType.CellBlackHole;
import MainSystem.Object.CellType.CellShield;
import Settings.SettingsCell;

import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;

public class BotLogicGemini3Training {

    public enum Difficulty { EASY, MEDIUM, HARD }
    public static Difficulty currentDifficulty = Difficulty.HARD;
    public static Cell lastBotMove = null;
    public static TrainingPlayer lastBotPlayer = null;

    private static final double WIN_SCORE = 1_000_000_000;
    private static final double LOSE_SCORE = -1_000_000_000;

    private static final byte TT_EXACT = 0;
    private static final byte TT_LOWER = 1;
    private static final byte TT_UPPER = 2;

    private static final int TT_SIZE = 1 << 21; // 2,097,152 entries
    private static final int TT_MASK = TT_SIZE - 1;

    // Transposition entry class (immutable for thread-safe lockless TT updates)
    private static class TTEntry {
        final long hash;
        final double score;
        final int depth;
        final byte flag;
        final int bestMoveIdx;

        TTEntry(long hash, double score, int depth, byte flag, int bestMoveIdx) {
            this.hash = hash;
            this.score = score;
            this.depth = depth;
            this.flag = flag;
            this.bestMoveIdx = bestMoveIdx;
        }
    }

    private static class SharedState {
        final TTEntry[] ttable = new TTEntry[TT_SIZE];
        final AtomicBoolean stopSearch = new AtomicBoolean(false);
        volatile int globalBestMove = -1;
        volatile double globalBestScore = -Double.MAX_VALUE;
        volatile int maxDepthReached = 0;
    }



    public static int calculateBestMoveFastMode(TrainingPlayer botPlayer, MachineLearningSystem.FastTrainingBoard fsb, long timeBudget) {
        VirtualBoard rootBoard = new VirtualBoard(fsb);
        
        // Quick 1-ply win check
        int[] validMoves = rootBoard.getValidMoveIndices(botPlayer);
        if (validMoves.length == 0) return -1;
        if (validMoves.length == 1) return validMoves[0];
        
        for (int moveIdx : validMoves) {
            VirtualBoard testBoard = new VirtualBoard(rootBoard);
            double delta = testBoard.applyMoveIdx(moveIdx, botPlayer);
            if (delta >= WIN_SCORE) return moveIdx;
        }

        SharedState shared = new SharedState();
        long startTime = System.currentTimeMillis();
        SearchWorker worker = new SearchWorker(shared, rootBoard, botPlayer, startTime, timeBudget, 0);
        worker.search();
        
        if (shared.globalBestMove != -1) {
            return shared.globalBestMove;
        }
        return validMoves[0];
    }


    
    private static class TimeOutException extends Exception {}

    private static class SearchWorker {
        final SharedState shared;
        final VirtualBoard rootBoard;
        final TrainingPlayer botPlayer;
        final TrainingPlayer enemyPlayer;
        final long startTime;
        final long timeLimit;
        final int threadId;

        // Thread-local heuristic tables
        final int[] killerMoves = new int[64];
        final int[][] historyTable = new int[TrainingPlayer.values().length][1024];

        SearchWorker(SharedState shared, VirtualBoard rootBoard, TrainingPlayer botPlayer, long startTime, long timeLimit, int threadId) {
            this.shared = shared;
            this.rootBoard = new VirtualBoard(rootBoard); // Thread-local copy
            this.botPlayer = botPlayer;
            this.enemyPlayer = TrainingPlayer.GetNextPlayer(botPlayer, false);
            this.startTime = startTime;
            this.timeLimit = timeLimit;
            this.threadId = threadId;
            Arrays.fill(killerMoves, -1);
        }

        void search() {
            try {
                for (int depth = 1; depth <= 64; depth++) {
                    if (shared.stopSearch.get()) break;
                    
                    // Diversity injection for Lazy SMP: add slight offset to depth for different threads
                    int searchDepth = depth + (threadId % 2); 

                    double score = pvs(rootBoard, botPlayer, enemyPlayer, searchDepth, 0, -Double.MAX_VALUE, Double.MAX_VALUE, 3);
                    
                    if (!shared.stopSearch.get()) { 
                        long hash = rootBoard.computeHash(botPlayer);
                        TTEntry entry = shared.ttable[(int)(hash & TT_MASK)];
                        if (entry != null && entry.hash == hash && entry.bestMoveIdx != -1) {
                            synchronized (shared) {
                                if (depth > shared.maxDepthReached) {
                                    shared.globalBestMove = entry.bestMoveIdx;
                                    shared.globalBestScore = score;
                                    shared.maxDepthReached = depth;
                                }
                            }
                        }
                    }
                }
            } catch (TimeOutException e) {
                // Time is up
            }
        }

        private double pvs(VirtualBoard board, TrainingPlayer current, TrainingPlayer opponent, int depth, int ply, double alpha, double beta, int extensionsLeft) throws TimeOutException {
            if (System.currentTimeMillis() - startTime >= timeLimit) {
                shared.stopSearch.set(true);
                throw new TimeOutException();
            }
            if (shared.stopSearch.get()) throw new TimeOutException();

            long hash = board.computeHash(current);
            int ttIndex = (int)(hash & TT_MASK);
            TTEntry cached = shared.ttable[ttIndex];
            int ttMove = -1;

            if (cached != null && cached.hash == hash) {
                ttMove = cached.bestMoveIdx;
                if (cached.depth >= depth) {
                    if (cached.flag == TT_EXACT) return cached.score;
                    if (cached.flag == TT_LOWER) alpha = Math.max(alpha, cached.score);
                    if (cached.flag == TT_UPPER) beta = Math.min(beta, cached.score);
                    if (alpha >= beta) return cached.score;
                }
            }

            if (depth <= 0) {
                double eval = evaluate(board, current);
                if (cached == null || cached.hash != hash || cached.depth < 0) {
                    shared.ttable[ttIndex] = new TTEntry(hash, eval, 0, TT_EXACT, -1);
                }
                return eval;
            }

            int[] validMoves = board.getValidMoveIndices(current);
            if (validMoves.length == 0) {
                return LOSE_SCORE + ply; // Prefer later losses
            }

            orderMoves(validMoves, ttMove, ply, current);

            double bestScore = -Double.MAX_VALUE;
            int bestMove = -1;
            double originalAlpha = alpha;

            for (int i = 0; i < validMoves.length; i++) {
                int move = validMoves[i];
                VirtualBoard next = new VirtualBoard(board);
                double delta = next.applyMoveIdx(move, current);

                if (delta >= WIN_SCORE) {
                    bestScore = WIN_SCORE - ply; // Prefer faster wins
                    bestMove = move;
                    break;
                }

                double score;
                if (delta <= LOSE_SCORE) {
                    score = LOSE_SCORE + ply;
                } else {
                    int nextDepth = depth - 1;
                    int nextExt = extensionsLeft;
                    
                    // Extension for volatile tactical chains
                    if (delta >= 100 && extensionsLeft > 0) {
                        nextDepth = depth;
                        nextExt = extensionsLeft - 1;
                    }

                    if (i == 0) {
                        // Full window for principal variation
                        score = delta - pvs(next, opponent, current, nextDepth, ply + 1, -beta, -alpha, nextExt);
                    } else {
                        // Null window search
                        score = delta - pvs(next, opponent, current, nextDepth, ply + 1, -alpha - 1, -alpha, nextExt);
                        if (score > alpha && score < beta) {
                            // Re-search full window
                            score = delta - pvs(next, opponent, current, nextDepth, ply + 1, -beta, -score, nextExt);
                        }
                    }
                }

                if (score > bestScore) {
                    bestScore = score;
                    bestMove = move;
                }

                if (score > alpha) {
                    alpha = score;
                }

                if (alpha >= beta) {
                    if (ply < 64) killerMoves[ply] = move;
                    historyTable[current.ordinal()][move] += depth * depth;
                    break;
                }
            }

            byte flag = TT_EXACT;
            if (bestScore <= originalAlpha) flag = TT_UPPER;
            else if (bestScore >= beta) flag = TT_LOWER;

            shared.ttable[ttIndex] = new TTEntry(hash, bestScore, depth, flag, bestMove);
            return bestScore;
        }

        private void orderMoves(int[] moves, int ttMove, int ply, TrainingPlayer current) {
            double[] scores = new double[moves.length];
            int killer = (ply < 64) ? killerMoves[ply] : -1;
            
            for (int i = 0; i < moves.length; i++) {
                int move = moves[i];
                if (move == ttMove) scores[i] = 1_000_000_000;
                else if (move == killer) scores[i] = 900_000_000;
                else {
                    scores[i] = historyTable[current.ordinal()][move];
                    // Add minor tactical bonus based on maxAtoms limit
                    scores[i] += (5 - rootBoard.maxAtomsArr[move]) * 10;
                }
                
                // Introduce slight randomness for Lazy SMP diversity if not ttMove
                if (threadId > 0 && move != ttMove && move != killer) {
                    scores[i] += Math.random() * 50; 
                }
            }

            // Simple insertion sort
            for (int i = 1; i < moves.length; i++) {
                int m = moves[i];
                double s = scores[i];
                int j = i - 1;
                while (j >= 0 && scores[j] < s) {
                    moves[j + 1] = moves[j];
                    scores[j + 1] = scores[j];
                    j--;
                }
                moves[j + 1] = m;
                scores[j + 1] = s;
            }
        }
    }

    private static double evaluate(VirtualBoard board, TrainingPlayer myPlayer) {
        double myScore = 0, enemyScore = 0;
        int myCells = 0, enemyCells = 0;

        for (int i = 0; i < board.activeCellCount; i++) {
            TrainingPlayer owner = board.owners[i];
            double posVal = board.positionWeights[i];

            if (owner == null || owner == TrainingPlayer.Dead) continue;

            int ats = board.atoms[i];
            int maxA = board.maxAtomsArr[i];
            int distToExplode = maxA - ats;

            if (owner == myPlayer) {
                myCells++;
                myScore += ats * 12.0 + posVal * 8.0;
                if (distToExplode <= 1) {
                    myScore += posVal * 50.0; // Threat premium
                    for (int adj : board.explosionTargetsArr[i]) {
                        TrainingPlayer adjOwner = board.owners[adj];
                        if (adjOwner == myPlayer && board.atoms[adj] >= board.maxAtomsArr[adj] - 1) {
                            myScore += 220.0; // Chain synergy
                        } else if (adjOwner != null && adjOwner != myPlayer && adjOwner != TrainingPlayer.Dead) {
                            myScore += 160.0 + (board.atoms[adj] * 50.0); // Offensive target
                        }
                    }
                } else if (distToExplode == 2) {
                    myScore += posVal * 15.0; // Near-critical
                }
            } else {
                enemyCells++;
                enemyScore += ats * 12.0 + posVal * 8.0;
                if (distToExplode <= 1) {
                    enemyScore += posVal * 50.0;
                    for (int adj : board.explosionTargetsArr[i]) {
                        TrainingPlayer adjOwner = board.owners[adj];
                        if (adjOwner == owner && board.atoms[adj] >= board.maxAtomsArr[adj] - 1) {
                            enemyScore += 220.0;
                        } else if (adjOwner != null && adjOwner != owner && adjOwner != TrainingPlayer.Dead) {
                            enemyScore += 160.0 + (board.atoms[adj] * 50.0);
                        }
                    }
                } else if (distToExplode == 2) {
                    enemyScore += posVal * 15.0;
                }
            }
        }

        // Dominance multiplier
        if (myCells > enemyCells) myScore *= 1.1;
        else if (enemyCells > myCells) enemyScore *= 1.1;

        return myScore - enemyScore;
    }

    private static class VirtualBoard {
        Cell[] indexToCell;
        int[] maxAtomsArr;
        int[][] explosionTargetsArr;
        int activeCellCount;
        boolean[] isShieldArr;
        boolean hasShields;
        boolean hasMoveable;
        int[][] mirrorPartnerIndices;
        int[] rxArr;
        int[] ryArr;
        int[] moveableArr;
        int[][] gridToIndex;
        double[] positionWeights; 
        long[][] zobristAtoms; 
        long[] zobristPlayer;  
        private static final int MAX_PLAYERS = TrainingPlayer.values().length;

        int[] atoms;
        TrainingPlayer[] owners;
        int[] atomMaskArr;
        TrainingPlayer[] shieldOwnerArr;
        int[] shieldDamageArr;
        int[] cellCounts; 
        int[] simulatedAtomsPlayed;
        boolean[] isPlayerInGame;

        public VirtualBoard(MachineLearningSystem.FastTrainingBoard fsb) {
            this.activeCellCount = fsb.activeCellCount;
            this.indexToCell = fsb.indexToCell;
            this.maxAtomsArr = fsb.maxAtomsArr;
            this.explosionTargetsArr = fsb.explosionTargetsArr;
            this.isShieldArr = fsb.isShieldArr;
            this.hasShields = fsb.hasShields;
            this.hasMoveable = fsb.hasMoveable;
            this.mirrorPartnerIndices = fsb.mirrorPartnerIndices;
            
            this.gridToIndex = new int[17][17];
            for(int x=0; x<17; x++) System.arraycopy(fsb.gridToIndex[x], 0, this.gridToIndex[x], 0, 17);
            
            this.rxArr = new int[activeCellCount];
            this.ryArr = new int[activeCellCount];
            this.moveableArr = fsb.moveableArr;
            System.arraycopy(fsb.rxArr, 0, this.rxArr, 0, activeCellCount);
            System.arraycopy(fsb.ryArr, 0, this.ryArr, 0, activeCellCount);
            
            this.positionWeights = new double[activeCellCount];
            for (int i = 0; i < activeCellCount; i++) {
                int numTargets = explosionTargetsArr[i].length;
                if (numTargets == 1) positionWeights[i] = 15.0;
                else if (numTargets == 2) positionWeights[i] = 10.0;
                else if (numTargets == 3) positionWeights[i] = 6.0;
                else if (numTargets == 4) positionWeights[i] = 3.0;
                else positionWeights[i] = 2.0;
            }

            Random rng = new Random(0xCAFEBABE_DEADBEEFL);
            zobristAtoms = new long[activeCellCount][6 * MAX_PLAYERS];
            for (int i = 0; i < activeCellCount; i++) {
                for (int j = 0; j < 6 * MAX_PLAYERS; j++) zobristAtoms[i][j] = rng.nextLong();
            }
            zobristPlayer = new long[MAX_PLAYERS];
            for (int i = 0; i < MAX_PLAYERS; i++) zobristPlayer[i] = rng.nextLong();

            this.atoms = new int[activeCellCount];
            this.owners = new TrainingPlayer[activeCellCount];
            this.atomMaskArr = new int[activeCellCount];
            this.shieldOwnerArr = new TrainingPlayer[activeCellCount];
            this.shieldDamageArr = new int[activeCellCount];
            this.cellCounts = new int[MAX_PLAYERS];
            this.simulatedAtomsPlayed = new int[MAX_PLAYERS];
            this.isPlayerInGame = new boolean[MAX_PLAYERS];

            System.arraycopy(fsb.atoms, 0, this.atoms, 0, activeCellCount);
            System.arraycopy(fsb.owners, 0, this.owners, 0, activeCellCount);
            System.arraycopy(fsb.atomMaskArr, 0, this.atomMaskArr, 0, activeCellCount);
            System.arraycopy(fsb.shieldOwnerArr, 0, this.shieldOwnerArr, 0, activeCellCount);
            System.arraycopy(fsb.shieldDamageArr, 0, this.shieldDamageArr, 0, activeCellCount);
            System.arraycopy(fsb.cellCounts, 0, this.cellCounts, 0, MAX_PLAYERS);
            System.arraycopy(fsb.simulatedAtomsPlayed, 0, this.simulatedAtomsPlayed, 0, MAX_PLAYERS);
            System.arraycopy(fsb.isPlayerInGame, 0, this.isPlayerInGame, 0, MAX_PLAYERS);
        }



        public VirtualBoard(VirtualBoard other) {
            this.indexToCell = other.indexToCell;
            this.maxAtomsArr = other.maxAtomsArr;
            this.explosionTargetsArr = other.explosionTargetsArr;
            this.activeCellCount = other.activeCellCount;
            this.isShieldArr = other.isShieldArr;
            this.hasShields = other.hasShields;
            this.hasMoveable = other.hasMoveable;
            this.mirrorPartnerIndices = other.mirrorPartnerIndices;
            
            this.gridToIndex = new int[17][17];
            for(int x=0; x<17; x++) System.arraycopy(other.gridToIndex[x], 0, this.gridToIndex[x], 0, 17);
            
            this.explosionTargetsArr = new int[activeCellCount][];
            System.arraycopy(other.explosionTargetsArr, 0, this.explosionTargetsArr, 0, activeCellCount);
            
            this.rxArr = new int[activeCellCount];
            this.ryArr = new int[activeCellCount];
            this.moveableArr = other.moveableArr;
            System.arraycopy(other.rxArr, 0, this.rxArr, 0, activeCellCount);
            System.arraycopy(other.ryArr, 0, this.ryArr, 0, activeCellCount);
            this.positionWeights = other.positionWeights;
            this.zobristAtoms = other.zobristAtoms;
            this.zobristPlayer = other.zobristPlayer;

            this.atoms = new int[activeCellCount];
            this.owners = new TrainingPlayer[activeCellCount];
            this.atomMaskArr = new int[activeCellCount];
            System.arraycopy(other.atoms, 0, this.atoms, 0, activeCellCount);
            System.arraycopy(other.owners, 0, this.owners, 0, activeCellCount);
            System.arraycopy(other.atomMaskArr, 0, this.atomMaskArr, 0, activeCellCount);

            if (hasShields) {
                this.shieldOwnerArr = new TrainingPlayer[activeCellCount];
                this.shieldDamageArr = new int[activeCellCount];
                System.arraycopy(other.shieldOwnerArr, 0, this.shieldOwnerArr, 0, activeCellCount);
                System.arraycopy(other.shieldDamageArr, 0, this.shieldDamageArr, 0, activeCellCount);
            } else {
                this.shieldOwnerArr = other.shieldOwnerArr;
                this.shieldDamageArr = other.shieldDamageArr;
            }

            this.cellCounts = new int[MAX_PLAYERS];
            System.arraycopy(other.cellCounts, 0, this.cellCounts, 0, MAX_PLAYERS);
            this.isPlayerInGame = other.isPlayerInGame;
            this.simulatedAtomsPlayed = new int[MAX_PLAYERS];
            System.arraycopy(other.simulatedAtomsPlayed, 0, this.simulatedAtomsPlayed, 0, MAX_PLAYERS);
        }

        private void setCellOwner(int idx, TrainingPlayer newOwner) {
            TrainingPlayer oldOwner = owners[idx];
            if (oldOwner != newOwner) {
                if (oldOwner != null) cellCounts[oldOwner.ordinal()]--;
                if (newOwner != null) cellCounts[newOwner.ordinal()]++;
                owners[idx] = newOwner;
            }
        }

        public long computeHash(TrainingPlayer currentPlayer) {
            long h = zobristPlayer[currentPlayer.ordinal()];
            for (int i = 0; i < activeCellCount; i++) {
                if (owners[i] != null) {
                    int ats = Math.min(atoms[i], 5);
                    h ^= zobristAtoms[i][ats * MAX_PLAYERS + owners[i].ordinal()];
                }
            }
            return h;
        }

        public int[] getValidMoveIndices(TrainingPlayer p) {
            int[] temp = new int[activeCellCount];
            int count = 0;
            for (int i = 0; i < activeCellCount; i++) {
                int maxA = maxAtomsArr[i];
                if (maxA <= 0) continue;
                
                if (isShieldArr != null && isShieldArr[i]) {
                    TrainingPlayer sOwner = shieldOwnerArr[i];
                    if (sOwner != null && sOwner != p && sOwner != TrainingPlayer.Dead) continue;
                }
                
                int curA = atoms[i];
                if (curA == 0 || owners[i] == TrainingPlayer.Dead) {
                    temp[count++] = i;
                    continue;
                }
                if (curA >= maxA) {
                    if ((atomMaskArr[i] & (1 << p.ordinal())) != 0) temp[count++] = i;
                    continue;
                }
                
                boolean valid = false;
                switch (maxA) {
                    case 1:
                    case 2:
                        valid = true;
                        break;
                    case 3:
                        if (curA == 1) valid = true;
                        else if (curA == 2 && (atomMaskArr[i] & (1 << p.ordinal())) != 0) valid = true;
                        break;
                    case 4:
                        if (curA <= 2) valid = true;
                        else if (curA == 3 && (atomMaskArr[i] & (1 << p.ordinal())) != 0) valid = true;
                        break;
                    default:
                        valid = true;
                        break;
                }
                if (valid) temp[count++] = i;
            }
            int[] moves = new int[count];
            System.arraycopy(temp, 0, moves, 0, count);
            return moves;
        }

        public double applyMoveIdx(int moveIdx, TrainingPlayer p) {
            double score = 0;
            int maxA = maxAtomsArr[moveIdx];
            int curA = atoms[moveIdx];

            if (isShieldArr != null && isShieldArr[moveIdx]) {
                if (shieldOwnerArr[moveIdx] == null) {
                    shieldOwnerArr[moveIdx] = p;
                    return score - 100; 
                } else if (shieldOwnerArr[moveIdx] != p && shieldOwnerArr[moveIdx] != TrainingPlayer.Dead) {
                    shieldDamageArr[moveIdx]++;
                    if (shieldDamageArr[moveIdx] >= SettingsCell.maxShieldHeath) {
                        shieldOwnerArr[moveIdx] = null;
                        shieldDamageArr[moveIdx] = 0;
                    }
                    return score - 10;
                }
            }

            setCellOwner(moveIdx, p);
            atoms[moveIdx] = curA + 1;
            atomMaskArr[moveIdx] |= (1 << p.ordinal());

            // Mirror sync: propagate atom addition to all mirror partners
            if (mirrorPartnerIndices[moveIdx].length > 0) {
                for (int mi : mirrorPartnerIndices[moveIdx]) {
                    atoms[mi] = atoms[moveIdx];
                    atomMaskArr[mi] = atomMaskArr[moveIdx];
                    setCellOwner(mi, owners[moveIdx]);
                }
            }
            
            if (simulatedAtomsPlayed[p.ordinal()] == -1) simulatedAtomsPlayed[p.ordinal()] = 1;
            else simulatedAtomsPlayed[p.ordinal()]++;

            int[] explodeQueue = new int[activeCellCount * 4];
            int head = 0, tail = 0;

            if (atoms[moveIdx] >= maxA) {
                explodeQueue[tail++] = moveIdx;
                // Also enqueue mirror partners for explosion
                for (int mi : mirrorPartnerIndices[moveIdx]) {
                    if (atoms[mi] >= maxAtomsArr[mi]) {
                        explodeQueue[tail++] = mi;
                    }
                }
                score += 100;
            } else if (atoms[moveIdx] == maxA - 1) score += 40;

            int explosionCount = 0;
            while (head < tail) {
                if (++explosionCount > 600) break;
                int current = explodeQueue[head++];
                TrainingPlayer popPlayer = owners[current];
                if (atoms[current] < maxAtomsArr[current]) continue;

                atoms[current] = 0;
                atomMaskArr[current] = 0;
                setCellOwner(current, null);

                for (int adj : explosionTargetsArr[current]) {
                    if (isShieldArr != null && isShieldArr[adj]) {
                        if (shieldOwnerArr[adj] == null) {
                            shieldOwnerArr[adj] = popPlayer;
                            continue;
                        } else if (shieldOwnerArr[adj] != popPlayer && shieldOwnerArr[adj] != TrainingPlayer.Dead) {
                            shieldDamageArr[adj]++;
                            if (shieldDamageArr[adj] >= SettingsCell.maxShieldHeath) {
                                shieldOwnerArr[adj] = null;
                                shieldDamageArr[adj] = 0;
                            }
                            continue;
                        }
                    }

                    int vAtoms = atoms[adj];
                    TrainingPlayer adjOwner = owners[adj];
                    boolean hasMine = (atomMaskArr[adj] & (1 << popPlayer.ordinal())) != 0;

                    if (vAtoms < maxAtomsArr[adj] - 1) {
                        atoms[adj]++;
                        atomMaskArr[adj] |= (1 << popPlayer.ordinal());
                        if (owners[adj] == null) setCellOwner(adj, popPlayer);
                        if (atoms[adj] == maxAtomsArr[adj] - 1) score += 50; 
                    } else if (vAtoms == maxAtomsArr[adj] - 1) {
                        atoms[adj]++;
                        if (hasMine) {
                            if (adjOwner != null && adjOwner != popPlayer && adjOwner != TrainingPlayer.Dead) score += 50 + vAtoms * 10;  
                            atomMaskArr[adj] = (1 << popPlayer.ordinal());
                            setCellOwner(adj, popPlayer);
                        } else {
                            if (adjOwner != null && adjOwner != popPlayer && adjOwner != TrainingPlayer.Dead) score += 30; 
                            atomMaskArr[adj] = (1 << popPlayer.ordinal());
                            setCellOwner(adj, popPlayer);
                        }
                        if (tail >= explodeQueue.length) {
                            int[] newQ = new int[explodeQueue.length * 2];
                            System.arraycopy(explodeQueue, 0, newQ, 0, explodeQueue.length);
                            explodeQueue = newQ;
                        }
                        explodeQueue[tail++] = adj;
                        score += 40; 
                    } else {
                        atoms[adj]++;
                        atomMaskArr[adj] = (1 << popPlayer.ordinal());
                        setCellOwner(adj, popPlayer);
                    }
                }

                if (hasMoveable && moveableArr[current] > 0) {
                    processMoveable(current);
                }
            }

            boolean botAlive = cellCounts[p.ordinal()] > 0;
            boolean enemyAlive = false;
            for (int i = 0; i < MAX_PLAYERS; i++) {
                if (i != p.ordinal() && i != TrainingPlayer.Dead.ordinal() && isPlayerInGame[i]) {
                    if (simulatedAtomsPlayed[i] == -1 || cellCounts[i] > 0) {
                        enemyAlive = true;
                        break;
                    }
                }
            }

            if (!botAlive) return LOSE_SCORE; 
            if (!enemyAlive) return WIN_SCORE;  

            return score;
        }

        private void processMoveable(int cellIdx) {
            int m = moveableArr[cellIdx];
            int cx = rxArr[cellIdx];
            int cy = ryArr[cellIdx];
            int dx = 0, dy = 0;

            if (m == 1) { // Vertical
                if (cy < 16 && gridToIndex[cx][cy + 1] == -1) {
                    dx = 0; dy = 1;
                } else if (cy > 0 && gridToIndex[cx][cy - 1] == -1) {
                    dx = 0; dy = -1;
                }
            } else if (m == 2) { // Horizontal
                if (cx > 0 && gridToIndex[cx - 1][cy] == -1) {
                    dx = -1; dy = 0;
                } else if (cx < 16 && gridToIndex[cx + 1][cy] == -1) {
                    dx = 1; dy = 0;
                }
            }

            if (dx == 0 && dy == 0) return;

            int nx = cx;
            int ny = cy;
            int distance = 0;
            int maxDistance = 17;
            
            while (distance < maxDistance) {
                int tx = nx + dx;
                int ty = ny + dy;
                if (tx < 0 || tx >= 17 || ty < 0 || ty >= 17) break;
                if (gridToIndex[tx][ty] != -1) break;
                nx = tx;
                ny = ty;
                distance++;
            }

            if (distance == 0) return;

            gridToIndex[cx][cy] = -1;
            gridToIndex[nx][ny] = cellIdx;
            rxArr[cellIdx] = nx;
            ryArr[cellIdx] = ny;

            for (int i = 0; i < 8; i++) {
                int ddx = getDirX(i);
                int ddy = getDirY(i);
                int tx = cx;
                int ty = cy;
                while (true) {
                    tx += ddx; ty += ddy;
                    if (tx < 0 || tx >= 17 || ty < 0 || ty >= 17) break;
                    int nIdx = gridToIndex[tx][ty];
                    if (nIdx != -1) {
                        removeTarget(nIdx, cellIdx);
                        break;
                    }
                }
            }

            List<Integer> newTargetsList = new ArrayList<>();
            Cell c = indexToCell[cellIdx];
            
            for (int i = 0; i < 8; i++) {
                IDDirection dir = DataSystem.ID.IDDirection.values()[i];
                if (!c.supportDiagonal() && dir.isDiagonal()) continue;
                
                int ddx = getDirX(i);
                int ddy = getDirY(i);
                int tx = nx;
                int ty = ny;
                
                while (true) {
                    tx += ddx; ty += ddy;
                    if (tx < 0 || tx >= 17 || ty < 0 || ty >= 17) break;
                    int nIdx = gridToIndex[tx][ty];
                    if (nIdx != -1) {
                        Cell tC = indexToCell[nIdx];
                        IDDirection inverted = dir.getInverted();
                        if (tC.supportDiagonal() || !inverted.isDiagonal()) {
                            boolean blocked = false;
                            if (tC.getCellPart() == DataSystem.Type.TypeCellPart.noEntry) {
                                if (((MainSystem.Object.CellType.CellNoEntry)tC).getNoEntry() == inverted) blocked = true;
                            }
                            if (!blocked) {
                                addTarget(nIdx, cellIdx);
                            }
                        }
                        newTargetsList.add(nIdx);
                        break;
                    }
                }
            }
            
            int[] nt = new int[newTargetsList.size()];
            for (int j = 0; j < nt.length; j++) nt[j] = newTargetsList.get(j);
            explosionTargetsArr[cellIdx] = nt;
        }

        private void removeTarget(int fromIdx, int targetToRemove) {
            int[] targets = explosionTargetsArr[fromIdx];
            int count = 0;
            for (int t : targets) if (t == targetToRemove) count++;
            if (count == 0) return;
            
            int[] nt = new int[targets.length - count];
            int j = 0;
            for (int t : targets) {
                if (t != targetToRemove) nt[j++] = t;
            }
            explosionTargetsArr[fromIdx] = nt;
        }

        private void addTarget(int toIdx, int targetToAdd) {
            int[] targets = explosionTargetsArr[toIdx];
            for (int t : targets) if (t == targetToAdd) return;
            
            int[] nt = new int[targets.length + 1];
            System.arraycopy(targets, 0, nt, 0, targets.length);
            nt[targets.length] = targetToAdd;
            explosionTargetsArr[toIdx] = nt;
        }

        private int getDirX(int dirIndex) {
            switch(dirIndex) {
                case 0: return 0;
                case 1: return 0;
                case 2: return -1;
                case 3: return 1;
                case 4: return -1;
                case 5: return 1;
                case 6: return -1;
                case 7: return 1;
            }
            return 0;
        }
        
        private int getDirY(int dirIndex) {
            switch(dirIndex) {
                case 0: return -1;
                case 1: return 1;
                case 2: return 0;
                case 3: return 0;
                case 4: return -1;
                case 5: return -1;
                case 6: return 1;
                case 7: return 1;
            }
            return 0;
        }
    }
}


