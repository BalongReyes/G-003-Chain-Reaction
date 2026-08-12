package ManagerSystem.Handlers.HandlerBotLogic;

import DataSystem.Data.Player;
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

/**
 * BotLogicGemini4 — Anti-Human Strategy Edition
 * 
 * Humans beat bots by understanding the board at a macro level:
 * 1. Corner/Edge supremacy
 * 2. Building interconnected clusters (walls/dead-zones)
 * 3. Maintaining tension and baiting premature explosions
 * 
 * Gemini4 implements these human strategies into its evaluation function
 * while using the fastest Lazy SMP search engine available.
 */
public class BotLogicGemini4 {

    public enum Difficulty { EASY, MEDIUM, HARD }
    public static Difficulty currentDifficulty = Difficulty.HARD;

    public static Cell lastBotMove = null;
    public static Player lastBotPlayer = null;

    private static final double WIN_SCORE  =  1_000_000_000;
    private static final double LOSE_SCORE = -1_000_000_000;

    private static final byte TT_EXACT = 0;
    private static final byte TT_LOWER = 1;
    private static final byte TT_UPPER = 2;

    private static final int TT_SIZE = 1 << 22; // 4,194,304 entries
    private static final int TT_MASK = TT_SIZE - 1;

    private static final class TTEntry {
        final long   hash;
        final double score;
        final int    depth;
        final byte   flag;
        final int    bestMoveIdx;

        TTEntry(long hash, double score, int depth, byte flag, int bestMoveIdx) {
            this.hash = hash;
            this.score = score;
            this.depth = depth;
            this.flag = flag;
            this.bestMoveIdx = bestMoveIdx;
        }
    }

    private static final class SharedState {
        final TTEntry[]    ttable     = new TTEntry[TT_SIZE];
        final AtomicBoolean stopSearch = new AtomicBoolean(false);
        volatile int       globalBestMove  = -1;
        volatile double    globalBestScore = -Double.MAX_VALUE;
        volatile int       maxDepthReached = 0;
    }

    public static Cell calculateBestMove(Player botPlayer, Main main) {
        long timeBudget;
        switch (currentDifficulty) {
            case EASY:   timeBudget = 100;  break;
            case MEDIUM: timeBudget = 600;  break;
            case HARD:
            default:     timeBudget = 1500; break; 
        }

        VirtualBoard rootBoard = new VirtualBoard(main);

        int[] validMoves = rootBoard.getValidMoveIndices(botPlayer);
        if (validMoves.length == 0) return null;
        if (validMoves.length == 1) return rootBoard.indexToCell[validMoves[0]];

        for (int moveIdx : validMoves) {
            VirtualBoard testBoard = new VirtualBoard(rootBoard);
            double delta = testBoard.applyMoveIdx(moveIdx, botPlayer);
            if (delta >= WIN_SCORE) return rootBoard.indexToCell[moveIdx];
        }

        if (currentDifficulty == Difficulty.EASY) {
            return rootBoard.indexToCell[validMoves[(int)(Math.random() * validMoves.length)]];
        }

        return runLazySMP(botPlayer, rootBoard, timeBudget);
    }

    private static Cell runLazySMP(Player botPlayer, VirtualBoard rootBoard, long timeLimitMs) {
        int cores = Math.max(1, Runtime.getRuntime().availableProcessors() - 1);
        if (currentDifficulty == Difficulty.MEDIUM) cores = 1;

        ExecutorService executor = Executors.newFixedThreadPool(cores);
        SharedState shared = new SharedState();
        long startTime = System.currentTimeMillis();

        List<Callable<Void>> tasks = new ArrayList<>();
        for (int i = 0; i < cores; i++) {
            final int threadId = i;
            tasks.add(() -> {
                SearchWorker worker = new SearchWorker(shared, rootBoard, botPlayer, startTime, timeLimitMs, threadId);
                worker.search();
                return null;
            });
        }

        try {
            executor.invokeAll(tasks, timeLimitMs + 100, TimeUnit.MILLISECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } finally {
            shared.stopSearch.set(true);
            executor.shutdownNow();
        }

        if (shared.globalBestMove != -1) {
            return rootBoard.indexToCell[shared.globalBestMove];
        }

        int[] validMoves = rootBoard.getValidMoveIndices(botPlayer);
        if (validMoves.length > 0) return rootBoard.indexToCell[validMoves[0]];
        return null;
    }

    private static final class TimeOutException extends Exception {}

    private static final class SearchWorker {
        final SharedState   shared;
        final VirtualBoard  rootBoard;
        final Player        botPlayer;
        final Player        enemyPlayer;
        final long          startTime;
        final long          timeLimit;
        final int           threadId;

        final int[]   killerMoves1   = new int[64];
        final int[]   killerMoves2   = new int[64];
        final int[][] historyTable   = new int[Player.values().length][1024];
        final int[][] countermoveTable = new int[1024][Player.values().length];
        
        int lastMove = -1;

        SearchWorker(SharedState shared, VirtualBoard rootBoard, Player botPlayer,
                     long startTime, long timeLimit, int threadId) {
            this.shared     = shared;
            this.rootBoard  = new VirtualBoard(rootBoard);
            this.botPlayer  = botPlayer;
            this.enemyPlayer = Player.GetNextPlayer(botPlayer, false);
            this.startTime  = startTime;
            this.timeLimit  = timeLimit;
            this.threadId   = threadId;
            Arrays.fill(killerMoves1, -1);
            Arrays.fill(killerMoves2, -1);
        }

        void search() {
            double prevScore = 0;
            try {
                for (int depth = 1; depth <= 64; depth++) {
                    if (shared.stopSearch.get()) break;

                    int searchDepth = depth + (threadId % 2);

                    double alpha, beta;
                    if (depth > 2 && threadId == 0) {
                        double window = 300;
                        alpha = prevScore - window;
                        beta  = prevScore + window;
                    } else {
                        alpha = -Double.MAX_VALUE;
                        beta  = Double.MAX_VALUE;
                    }

                    double score;
                    int aspirationAttempts = 0;
                    while (true) {
                        score = pvs(rootBoard, botPlayer, enemyPlayer, searchDepth, 0,
                                    alpha, beta, 4);

                        if (shared.stopSearch.get()) break;

                        if (threadId == 0 && depth > 2 && aspirationAttempts < 2) {
                            if (score <= alpha) {
                                alpha = -Double.MAX_VALUE;
                                beta  = Double.MAX_VALUE;
                                aspirationAttempts++;
                                continue;
                            } else if (score >= beta) {
                                alpha = -Double.MAX_VALUE;
                                beta  = Double.MAX_VALUE;
                                aspirationAttempts++;
                                continue;
                            }
                        }
                        break;
                    }

                    prevScore = score;

                    if (!shared.stopSearch.get()) {
                        long hash = rootBoard.computeHash(botPlayer);
                        TTEntry entry = shared.ttable[(int)(hash & TT_MASK)];
                        if (entry != null && entry.hash == hash && entry.bestMoveIdx != -1) {
                            synchronized (shared) {
                                if (depth > shared.maxDepthReached) {
                                    shared.globalBestMove  = entry.bestMoveIdx;
                                    shared.globalBestScore = score;
                                    shared.maxDepthReached = depth;
                                }
                            }
                        }
                    }
                }
            } catch (TimeOutException e) {}
        }

        private double pvs(VirtualBoard board, Player current, Player opponent,
                           int depth, int ply, double alpha, double beta,
                           int extensionsLeft) throws TimeOutException {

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
                    if (cached.flag == TT_UPPER) beta  = Math.min(beta, cached.score);
                    if (alpha >= beta) return cached.score;
                }
            }

            if (depth <= 0) {
                double eval = evaluateMacroStrategy(board, current);
                if (cached == null || cached.hash != hash || cached.depth < 0) {
                    shared.ttable[ttIndex] = new TTEntry(hash, eval, 0, TT_EXACT, -1);
                }
                return eval;
            }

            int[] validMoves = board.getValidMoveIndices(current);
            if (validMoves.length == 0) return LOSE_SCORE + ply;

            orderMoves(validMoves, ttMove, ply, current, board);

            double bestScore = -Double.MAX_VALUE;
            int    bestMove  = -1;
            double originalAlpha = alpha;

            for (int i = 0; i < validMoves.length; i++) {
                int move = validMoves[i];
                VirtualBoard next = new VirtualBoard(board);
                double delta = next.applyMoveIdx(move, current);

                if (delta >= WIN_SCORE) {
                    bestScore = WIN_SCORE - ply;
                    bestMove  = move;
                    break;
                }

                double score;
                if (delta <= LOSE_SCORE) {
                    score = LOSE_SCORE + ply;
                } else {
                    int nextDepth = depth - 1;
                    int nextExt   = extensionsLeft;

                    if (delta >= 100 && extensionsLeft > 0) {
                        nextDepth = depth;
                        nextExt   = extensionsLeft - 1;
                    }

                    boolean doLMR = (i >= 4 && nextDepth >= 3 && delta <= 20
                                    && move != ttMove
                                    && (ply >= 64 || (move != killerMoves1[ply] && move != killerMoves2[ply])));

                    if (i == 0) {
                        score = delta - pvs(next, opponent, current, nextDepth, ply + 1, -beta, -alpha, nextExt);
                    } else if (doLMR) {
                        int reduction = 1 + (i >= 8 ? 1 : 0);
                        score = delta - pvs(next, opponent, current, nextDepth - reduction, ply + 1, -alpha - 1, -alpha, nextExt);
                        if (score > alpha) {
                            next = new VirtualBoard(board);
                            delta = next.applyMoveIdx(move, current);
                            score = delta - pvs(next, opponent, current, nextDepth, ply + 1, -beta, -alpha, nextExt);
                        }
                    } else {
                        score = delta - pvs(next, opponent, current, nextDepth, ply + 1, -alpha - 1, -alpha, nextExt);
                        if (score > alpha && score < beta) {
                            next = new VirtualBoard(board);
                            delta = next.applyMoveIdx(move, current);
                            score = delta - pvs(next, opponent, current, nextDepth, ply + 1, -beta, -score, nextExt);
                        }
                    }
                }

                if (score > bestScore) {
                    bestScore = score;
                    bestMove  = move;
                }
                if (score > alpha) alpha = score;
                if (alpha >= beta) {
                    if (ply < 64) {
                        if (killerMoves1[ply] != move) {
                            killerMoves2[ply] = killerMoves1[ply];
                            killerMoves1[ply] = move;
                        }
                    }
                    historyTable[current.ordinal()][move] += depth * depth;
                    if (lastMove >= 0 && lastMove < 1024) countermoveTable[lastMove][current.ordinal()] = move;
                    break;
                }
            }

            lastMove = bestMove;
            byte flag = TT_EXACT;
            if (bestScore <= originalAlpha) flag = TT_UPPER;
            else if (bestScore >= beta)     flag = TT_LOWER;

            shared.ttable[ttIndex] = new TTEntry(hash, bestScore, depth, flag, bestMove);
            return bestScore;
        }

        private void orderMoves(int[] moves, int ttMove, int ply, Player current, VirtualBoard board) {
            double[] scores = new double[moves.length];
            int killer1 = (ply < 64) ? killerMoves1[ply] : -1;
            int killer2 = (ply < 64) ? killerMoves2[ply] : -1;
            int counterMove = (lastMove >= 0 && lastMove < 1024) ? countermoveTable[lastMove][current.ordinal()] : -1;

            for (int i = 0; i < moves.length; i++) {
                int move = moves[i];
                if (move == ttMove)             scores[i] = 2_000_000_000;
                else if (move == killer1)       scores[i] = 1_500_000_000;
                else if (move == killer2)       scores[i] = 1_400_000_000;
                else if (move == counterMove)   scores[i] = 1_300_000_000;
                else {
                    scores[i] = historyTable[current.ordinal()][move];
                    
                    int maxA = board.maxAtomsArr[move];
                    if (maxA <= 2) scores[i] += 400; // Prefer corners inherently
                    else if (maxA == 3) scores[i] += 200; // Prefer edges
                    
                    if (board.owners[move] == current && board.atoms[move] >= maxA - 1) scores[i] += 500;
                }

                if (threadId > 0 && move != ttMove && move != killer1) scores[i] += Math.random() * 50;
            }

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

    // ═════════════════════════════════════════════════════════════════════════
    // Macro-Strategy Evaluation
    // ═════════════════════════════════════════════════════════════════════════

    private static double evaluateMacroStrategy(VirtualBoard board, Player myPlayer) {
        double myScore = 0;
        double enemyScore = 0;
        
        int myCellCount = 0;
        int enemyCellCount = 0;

        // Tension metrics
        int myCriticals = 0;
        int enemyCriticals = 0;

        boolean[] visited = new boolean[board.activeCellCount];
        
        for (int i = 0; i < board.activeCellCount; i++) {
            Player owner = board.owners[i];
            if (owner == null || owner == Player.Dead) continue;

            int ats = board.atoms[i];
            int maxA = board.maxAtomsArr[i];
            boolean isCritical = (ats >= maxA - 1);
            
            if (owner == myPlayer) {
                myCellCount++;
                if (isCritical) myCriticals++;
                
                // Human bias: Corners (maxAtoms <= 2) are extremely valuable
                if (maxA <= 2) myScore += 400.0;
                else if (maxA == 3) myScore += 150.0;
                
                myScore += ats * 15.0; // Basic atom value
                
                // Tension penalty: Don't just explode willy-nilly.
                // If a cell exploded, it leaves vulnerable 1-atom cells.
                // We reward stable non-critical cells that are corners/edges.
                if (!isCritical && maxA <= 3) myScore += 50.0;

            } else {
                enemyCellCount++;
                if (isCritical) enemyCriticals++;
                
                if (maxA <= 2) enemyScore += 400.0;
                else if (maxA == 3) enemyScore += 150.0;
                
                enemyScore += ats * 15.0;
                
                if (!isCritical && maxA <= 3) enemyScore += 50.0;
            }

            // Cluster Analysis (Find contiguous blocks of critical cells)
            if (!visited[i] && isCritical) {
                int clusterSize = exploreCluster(board, i, owner, visited);
                if (clusterSize > 1) {
                    // Exponential cluster reward: A cluster of 4 is worth WAY more than 4 singles
                    double clusterBonus = Math.pow(clusterSize, 1.8) * 80.0; 
                    if (owner == myPlayer) myScore += clusterBonus;
                    else enemyScore += clusterBonus;
                } else {
                    if (owner == myPlayer) myScore += 60.0;
                    else enemyScore += 60.0;
                }
            }
        }
        
        // Penetration / Vulnerability Analysis
        for (int i = 0; i < board.activeCellCount; i++) {
            Player owner = board.owners[i];
            if (owner == null || owner == Player.Dead) continue;
            
            int pressure = 0;
            for (int adj : board.explosionTargetsArr[i]) {
                Player adjOwner = board.owners[adj];
                if (adjOwner != null && adjOwner != owner && adjOwner != Player.Dead) {
                    if (board.atoms[adj] >= board.maxAtomsArr[adj] - 1) {
                        pressure++;
                    }
                }
            }
            
            if (pressure > 0) {
                double penalty = pressure * 150.0;
                // Extra penalty if this cell isn't critical (can't fight back)
                if (board.atoms[i] < board.maxAtomsArr[i] - 1) penalty += 100.0;
                
                if (owner == myPlayer) myScore -= penalty;
                else enemyScore -= penalty;
            }
        }

        // Dominance: If we control significantly more cells, we dictate the game
        if (myCellCount + enemyCellCount > 0) {
            double myRatio = (double) myCellCount / (myCellCount + enemyCellCount);
            if (myRatio > 0.55) myScore += (myRatio - 0.5) * 800.0;
            else if (myRatio < 0.45) enemyScore += (0.5 - myRatio) * 800.0;
        }

        return myScore - enemyScore;
    }

    /**
     * BFS to find the size of a contiguous cluster of critical cells owned by the same player.
     * This simulates the "Dead-Zone" wall building strategy humans use.
     */
    private static int exploreCluster(VirtualBoard board, int startIdx, Player owner, boolean[] visited) {
        int[] queue = new int[board.activeCellCount];
        int head = 0, tail = 0;
        queue[tail++] = startIdx;
        visited[startIdx] = true;
        
        int size = 0;
        while (head < tail) {
            int cur = queue[head++];
            size++;
            for (int adj : board.explosionTargetsArr[cur]) {
                if (!visited[adj] && board.owners[adj] == owner && board.atoms[adj] >= board.maxAtomsArr[adj] - 1) {
                    visited[adj] = true;
                    queue[tail++] = adj;
                }
            }
        }
        return size;
    }

    // ═════════════════════════════════════════════════════════════════════════
    // VirtualBoard — Lightweight Board Simulation (Zero-Allocation Arrays)
    // ═════════════════════════════════════════════════════════════════════════

    private static class VirtualBoard {
        Cell[]   indexToCell;
        int[]    maxAtomsArr;
        int[][]  explosionTargetsArr;
        int      activeCellCount;
        boolean[] isShieldArr;
        boolean  hasShields;
        double[] positionWeights;
        long[][] zobristAtoms;
        long[]   zobristPlayer;
        private static final int MAX_PLAYERS = Player.values().length;

        int[]    atoms;
        Player[] owners;
        int[]    atomMaskArr;
        Player[] shieldOwnerArr;
        int[]    shieldDamageArr;
        int[]    cellCounts;
        int[]    simulatedAtomsPlayed;
        boolean[] isPlayerInGame;

        public VirtualBoard(Main main) {
            hasShields = false;
            List<Cell> activeCells = new ArrayList<>();
            for (Cell c : main.handlerCell.getArray()) {
                if (!c.isCellSpace()) activeCells.add(c);
            }
            activeCellCount = activeCells.size();
            indexToCell = new Cell[activeCellCount];
            Map<Cell, Integer> cellToIndex = new HashMap<>();
            for (int i = 0; i < activeCellCount; i++) {
                indexToCell[i] = activeCells.get(i);
                cellToIndex.put(indexToCell[i], i);
            }

            maxAtomsArr         = new int[activeCellCount];
            explosionTargetsArr = new int[activeCellCount][];
            isShieldArr         = new boolean[activeCellCount];
            positionWeights     = new double[activeCellCount];
            atoms               = new int[activeCellCount];
            owners              = new Player[activeCellCount];
            atomMaskArr         = new int[activeCellCount];
            shieldOwnerArr      = new Player[activeCellCount];
            shieldDamageArr     = new int[activeCellCount];

            for (int i = 0; i < activeCellCount; i++) {
                Cell c = indexToCell[i];
                atoms[i]  = c.getManagerAtoms().atomsSize();
                owners[i] = c.getManagerAtoms().getPlayer();

                int mask = 0;
                for (Player p : c.getManagerAtoms().getDifferentAtoms()) mask |= (1 << p.ordinal());
                atomMaskArr[i] = mask;

                if (c instanceof CellBlackHole) maxAtomsArr[i] = 999_999;
                else maxAtomsArr[i] = c.getManagerAtoms().getMaxAtoms();

                if (c instanceof CellShield) {
                    isShieldArr[i] = true;
                    hasShields = true;
                    CellShield cs = (CellShield) c;
                    shieldOwnerArr[i]  = cs.getManagerShield().getShield();
                    shieldDamageArr[i] = cs.getManagerShield().getShieldDestroy();
                }

                List<Cell> targets = new ArrayList<>();
                if (c instanceof CellCannon) {
                    CellCannon cc = (CellCannon) c;
                    if (cc.CannonTarget != null && !cc.CannonTarget.isCellSpace()) targets.add(cc.CannonTarget);
                    else {
                        for (IDDirection d : IDDirection.values()) {
                            Cell adj = c.getManagerSideCell().getSide(d);
                            if (adj != null && !adj.isCellSpace()) targets.add(adj);
                        }
                    }
                } else {
                    for (IDDirection d : IDDirection.values()) {
                        Cell adj = c.getManagerSideCell().getSide(d);
                        if (adj != null && !adj.isCellSpace()) targets.add(adj);
                    }
                    if (c instanceof CellTeleport) {
                        CellTeleport ct = (CellTeleport) c;
                        if (ct.getManagerTeleport().getTeleportCell() != null
                                && !ct.getManagerTeleport().getTeleportCell().isCellSpace()) {
                            targets.add(ct.getManagerTeleport().getTeleportCell());
                        }
                    }
                }
                explosionTargetsArr[i] = new int[targets.size()];
                for (int j = 0; j < targets.size(); j++) explosionTargetsArr[i][j] = cellToIndex.get(targets.get(j));

                int numTargets = targets.size();
                if      (numTargets == 1) positionWeights[i] = 15.0;
                else if (numTargets == 2) positionWeights[i] = 10.0;
                else if (numTargets == 3) positionWeights[i] = 6.0;
                else if (numTargets == 4) positionWeights[i] = 3.0;
                else                      positionWeights[i] = 2.0;
            }

            Random rng = new Random(0xDEADCAFE_BABE1337L);
            zobristAtoms = new long[activeCellCount][6 * MAX_PLAYERS];
            for (int i = 0; i < activeCellCount; i++) {
                for (int j = 0; j < 6 * MAX_PLAYERS; j++) zobristAtoms[i][j] = rng.nextLong();
            }
            zobristPlayer = new long[MAX_PLAYERS];
            for (int i = 0; i < MAX_PLAYERS; i++) zobristPlayer[i] = rng.nextLong();

            cellCounts = new int[MAX_PLAYERS];
            for (int i = 0; i < activeCellCount; i++) {
                if (owners[i] != null) cellCounts[owners[i].ordinal()]++;
            }

            isPlayerInGame = new boolean[MAX_PLAYERS];
            simulatedAtomsPlayed = new int[MAX_PLAYERS];
            for (Player p : Player.values()) {
                if (p != Player.Dead && (p.atoms == -1 || p.atoms > 0)) isPlayerInGame[p.ordinal()] = true;
                simulatedAtomsPlayed[p.ordinal()] = p.atoms;
            }
        }

        public VirtualBoard(VirtualBoard other) {
            this.indexToCell         = other.indexToCell;
            this.maxAtomsArr         = other.maxAtomsArr;
            this.explosionTargetsArr = other.explosionTargetsArr;
            this.activeCellCount     = other.activeCellCount;
            this.isShieldArr         = other.isShieldArr;
            this.hasShields          = other.hasShields;
            this.positionWeights     = other.positionWeights;
            this.zobristAtoms        = other.zobristAtoms;
            this.zobristPlayer       = other.zobristPlayer;

            this.atoms       = new int[activeCellCount];
            this.owners      = new Player[activeCellCount];
            this.atomMaskArr = new int[activeCellCount];
            System.arraycopy(other.atoms,       0, this.atoms,       0, activeCellCount);
            System.arraycopy(other.owners,      0, this.owners,      0, activeCellCount);
            System.arraycopy(other.atomMaskArr,  0, this.atomMaskArr, 0, activeCellCount);

            if (hasShields) {
                this.shieldOwnerArr  = new Player[activeCellCount];
                this.shieldDamageArr = new int[activeCellCount];
                System.arraycopy(other.shieldOwnerArr,  0, this.shieldOwnerArr,  0, activeCellCount);
                System.arraycopy(other.shieldDamageArr, 0, this.shieldDamageArr, 0, activeCellCount);
            } else {
                this.shieldOwnerArr  = other.shieldOwnerArr;
                this.shieldDamageArr = other.shieldDamageArr;
            }

            this.cellCounts = new int[MAX_PLAYERS];
            System.arraycopy(other.cellCounts, 0, this.cellCounts, 0, MAX_PLAYERS);
            this.isPlayerInGame = other.isPlayerInGame;
            this.simulatedAtomsPlayed = new int[MAX_PLAYERS];
            System.arraycopy(other.simulatedAtomsPlayed, 0, this.simulatedAtomsPlayed, 0, MAX_PLAYERS);
        }

        private void setCellOwner(int idx, Player newOwner) {
            Player oldOwner = owners[idx];
            if (oldOwner != newOwner) {
                if (oldOwner != null) cellCounts[oldOwner.ordinal()]--;
                if (newOwner != null) cellCounts[newOwner.ordinal()]++;
                owners[idx] = newOwner;
            }
        }

        public long computeHash(Player currentPlayer) {
            long h = zobristPlayer[currentPlayer.ordinal()];
            for (int i = 0; i < activeCellCount; i++) {
                if (owners[i] != null) {
                    int ats = Math.min(atoms[i], 5);
                    h ^= zobristAtoms[i][ats * MAX_PLAYERS + owners[i].ordinal()];
                }
            }
            return h;
        }

        public int[] getValidMoveIndices(Player p) {
            int[] temp = new int[activeCellCount];
            int count = 0;
            for (int i = 0; i < activeCellCount; i++) {
                if (maxAtomsArr[i] <= 0) continue;
                if (isShieldArr != null && isShieldArr[i]) {
                    Player sOwner = shieldOwnerArr[i];
                    if (sOwner != null && sOwner != p && sOwner != Player.Dead) continue;
                }
                Player owner = owners[i];
                if (owner == null || owner == p || owner == Player.Dead) temp[count++] = i;
            }
            int[] moves = new int[count];
            System.arraycopy(temp, 0, moves, 0, count);
            return moves;
        }

        public double applyMoveIdx(int moveIdx, Player p) {
            double score = 0;
            int maxA = maxAtomsArr[moveIdx];
            int curA = atoms[moveIdx];

            if (isShieldArr != null && isShieldArr[moveIdx]) {
                if (shieldOwnerArr[moveIdx] == null) {
                    shieldOwnerArr[moveIdx] = p;
                    return score - 100;
                } else if (shieldOwnerArr[moveIdx] != p && shieldOwnerArr[moveIdx] != Player.Dead) {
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

            if (simulatedAtomsPlayed[p.ordinal()] == -1) simulatedAtomsPlayed[p.ordinal()] = 1;
            else simulatedAtomsPlayed[p.ordinal()]++;

            int[] explodeQueue = new int[activeCellCount * 4];
            int head = 0, tail = 0;

            if (atoms[moveIdx] >= maxA) {
                explodeQueue[tail++] = moveIdx;
                score += 100;
            } else if (atoms[moveIdx] == maxA - 1) {
                score += 40;
            }

            int explosionCount = 0;
            while (head < tail) {
                if (++explosionCount > 600) break;
                int current = explodeQueue[head++];
                Player popPlayer = owners[current];
                if (atoms[current] < maxAtomsArr[current]) continue;

                atoms[current] = 0;
                atomMaskArr[current] = 0;
                setCellOwner(current, null);

                for (int adj : explosionTargetsArr[current]) {
                    if (isShieldArr != null && isShieldArr[adj]) {
                        if (shieldOwnerArr[adj] == null) {
                            shieldOwnerArr[adj] = popPlayer;
                            continue;
                        } else if (shieldOwnerArr[adj] != popPlayer && shieldOwnerArr[adj] != Player.Dead) {
                            shieldDamageArr[adj]++;
                            if (shieldDamageArr[adj] >= SettingsCell.maxShieldHeath) {
                                shieldOwnerArr[adj] = null;
                                shieldDamageArr[adj] = 0;
                            }
                            continue;
                        }
                    }

                    int vAtoms = atoms[adj];
                    Player adjOwner = owners[adj];
                    boolean hasMine = (atomMaskArr[adj] & (1 << popPlayer.ordinal())) != 0;

                    if (vAtoms < maxAtomsArr[adj] - 1) {
                        atoms[adj]++;
                        atomMaskArr[adj] |= (1 << popPlayer.ordinal());
                        if (owners[adj] == null) setCellOwner(adj, popPlayer);
                        if (atoms[adj] == maxAtomsArr[adj] - 1) score += 50;
                    } else if (vAtoms == maxAtomsArr[adj] - 1) {
                        atoms[adj]++;
                        if (hasMine) {
                            if (adjOwner != null && adjOwner != popPlayer && adjOwner != Player.Dead)
                                score += 50 + vAtoms * 10;
                            atomMaskArr[adj] = (1 << popPlayer.ordinal());
                            setCellOwner(adj, popPlayer);
                        } else {
                            if (adjOwner != null && adjOwner != popPlayer && adjOwner != Player.Dead)
                                score += 30;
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
            }

            boolean botAlive = cellCounts[p.ordinal()] > 0;
            boolean enemyAlive = false;
            for (int i = 0; i < MAX_PLAYERS; i++) {
                if (i != p.ordinal() && i != Player.Dead.ordinal() && isPlayerInGame[i]) {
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
    }
}
