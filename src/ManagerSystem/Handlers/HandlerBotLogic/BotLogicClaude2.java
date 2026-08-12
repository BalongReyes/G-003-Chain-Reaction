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
 * BotLogicClaude2 — Ultimate AI (Gemini3-Killer Edition)
 *
 * Combines:
 *   • Lazy SMP multi-threaded search (from Gemini3 architecture)
 *   • PVS/NegaScout with aspiration windows
 *   • 4M-entry shared Transposition Table (2× Gemini3)
 *   • Countermove heuristic + history heuristic + killer moves
 *   • Futility pruning at frontier nodes
 *   • Late Move Reductions (LMR) for quiet moves
 *   • Superior evaluation: 3rd-order chains, vulnerability, pressure,
 *     stability, empty influence, dominance ratio, atom multiplier
 *   • Opening gambit with corner/edge preference
 */
public class BotLogicClaude2 {

    // ─── Difficulty ─────────────────────────────────────────────────────────
    public enum Difficulty { EASY, MEDIUM, HARD }
    public static Difficulty currentDifficulty = Difficulty.HARD;

    // ─── Last-move indicator (for rendering) ────────────────────────────────
    public static Cell lastBotMove = null;
    public static Player lastBotPlayer = null;

    // ─── Constants ──────────────────────────────────────────────────────────
    private static final double WIN_SCORE  =  1_000_000_000;
    private static final double LOSE_SCORE = -1_000_000_000;

    private static final byte TT_EXACT = 0;
    private static final byte TT_LOWER = 1;
    private static final byte TT_UPPER = 2;

    private static final int TT_SIZE = 1 << 22;  // 4,194,304 entries — 2× Gemini3
    private static final int TT_MASK = TT_SIZE - 1;

    // ═════════════════════════════════════════════════════════════════════════
    // Transposition Entry (immutable for lock-free sharing)
    // ═════════════════════════════════════════════════════════════════════════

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

    // ═════════════════════════════════════════════════════════════════════════
    // Shared state across SMP threads
    // ═════════════════════════════════════════════════════════════════════════

    private static final class SharedState {
        final TTEntry[]    ttable     = new TTEntry[TT_SIZE];
        final AtomicBoolean stopSearch = new AtomicBoolean(false);
        volatile int       globalBestMove  = -1;
        volatile double    globalBestScore = -Double.MAX_VALUE;
        volatile int       maxDepthReached = 0;
    }

    // ═════════════════════════════════════════════════════════════════════════
    // Public Entry Point
    // ═════════════════════════════════════════════════════════════════════════

    public static Cell calculateBestMove(Player botPlayer, Main main) {
        long timeBudget;
        switch (currentDifficulty) {
            case EASY:   timeBudget = 100;  break;
            case MEDIUM: timeBudget = 500;  break;
            case HARD:
            default:     timeBudget = 1500; break;  // 25% more than Gemini3
        }

        VirtualBoard rootBoard = new VirtualBoard(main);

        // ── Quick checks ────────────────────────────────────────────────────
        int[] validMoves = rootBoard.getValidMoveIndices(botPlayer);
        if (validMoves.length == 0) return null;
        if (validMoves.length == 1) return rootBoard.indexToCell[validMoves[0]];

        // ── 1-ply instant win check ─────────────────────────────────────────
        for (int moveIdx : validMoves) {
            VirtualBoard testBoard = new VirtualBoard(rootBoard);
            double delta = testBoard.applyMoveIdx(moveIdx, botPlayer);
            if (delta >= WIN_SCORE) {
                return rootBoard.indexToCell[moveIdx];
            }
        }

        if (currentDifficulty == Difficulty.EASY) {
            return rootBoard.indexToCell[validMoves[(int)(Math.random() * validMoves.length)]];
        }

        // ── Opening gambit ──────────────────────────────────────────────────
        if (isOpeningPhase(rootBoard, botPlayer)) {
            Cell opening = openingGambit(rootBoard, botPlayer);
            if (opening != null) return opening;
        }

        return runLazySMP(botPlayer, rootBoard, timeBudget);
    }

    // ═════════════════════════════════════════════════════════════════════════
    // Lazy SMP Orchestrator
    // ═════════════════════════════════════════════════════════════════════════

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

        // Fallback
        int[] validMoves = rootBoard.getValidMoveIndices(botPlayer);
        if (validMoves.length > 0) return rootBoard.indexToCell[validMoves[0]];
        return null;
    }

    // ═════════════════════════════════════════════════════════════════════════
    // Search Worker (one per SMP thread)
    // ═════════════════════════════════════════════════════════════════════════

    private static final class TimeOutException extends Exception {}

    private static final class SearchWorker {
        final SharedState   shared;
        final VirtualBoard  rootBoard;
        final Player        botPlayer;
        final Player        enemyPlayer;
        final long          startTime;
        final long          timeLimit;
        final int           threadId;

        // Thread-local heuristic tables
        final int[]   killerMoves1   = new int[64];  // primary killer
        final int[]   killerMoves2   = new int[64];  // secondary killer
        final int[][] historyTable   = new int[Player.values().length][1024];
        final int[][] countermoveTable = new int[1024][Player.values().length]; // countermove heuristic

        int lastMove = -1; // track for countermove

        SearchWorker(SharedState shared, VirtualBoard rootBoard, Player botPlayer,
                     long startTime, long timeLimit, int threadId) {
            this.shared     = shared;
            this.rootBoard  = new VirtualBoard(rootBoard); // thread-local copy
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

                    // Lazy SMP diversity: odd threads search depth+1
                    int searchDepth = depth + (threadId % 2);

                    // ── Aspiration windows (from depth 3+) ──────────────
                    double alpha, beta;
                    if (depth > 2 && threadId == 0) {
                        double window = 250;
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

                        // Aspiration re-search on fail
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
            } catch (TimeOutException e) {
                // Time's up — results already stored in shared state
            }
        }

        // ─── PVS/NegaScout with futility pruning & LMR ─────────────────────

        private double pvs(VirtualBoard board, Player current, Player opponent,
                           int depth, int ply, double alpha, double beta,
                           int extensionsLeft) throws TimeOutException {

            if (System.currentTimeMillis() - startTime >= timeLimit) {
                shared.stopSearch.set(true);
                throw new TimeOutException();
            }
            if (shared.stopSearch.get()) throw new TimeOutException();

            // ── TT probe ────────────────────────────────────────────────────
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

            // ── Leaf evaluation ─────────────────────────────────────────────
            if (depth <= 0) {
                double eval = evaluate(board, current);
                if (cached == null || cached.hash != hash || cached.depth < 0) {
                    shared.ttable[ttIndex] = new TTEntry(hash, eval, 0, TT_EXACT, -1);
                }
                return eval;
            }

            int[] validMoves = board.getValidMoveIndices(current);
            if (validMoves.length == 0) {
                return LOSE_SCORE + ply;
            }

            orderMoves(validMoves, ttMove, ply, current);

            double bestScore = -Double.MAX_VALUE;
            int    bestMove  = -1;
            double originalAlpha = alpha;

            // ── Static eval for futility pruning ────────────────────────────
            double staticEval = Double.MAX_VALUE;
            boolean canFutility = (depth <= 2 && !isInCheck(board, current) && Math.abs(alpha) < WIN_SCORE / 2);
            if (canFutility) {
                staticEval = evaluate(board, current);
            }

            for (int i = 0; i < validMoves.length; i++) {
                int move = validMoves[i];

                // ── Futility pruning ────────────────────────────────────────
                // Skip quiet moves that can't possibly raise alpha
                if (canFutility && i > 0 && depth <= 2) {
                    double futilityMargin = depth == 1 ? 300.0 : 600.0;
                    double optimisticDelta = board.positionWeights[move] * 60.0 + 100.0;
                    if (staticEval + futilityMargin + optimisticDelta < alpha) {
                        continue; // prune
                    }
                }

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

                    // ── Search extension for explosive moves ────────────────
                    if (delta >= 100 && extensionsLeft > 0) {
                        nextDepth = depth;
                        nextExt   = extensionsLeft - 1;
                    }

                    // ── Late Move Reduction ─────────────────────────────────
                    boolean doLMR = (i >= 4 && nextDepth >= 3 && delta <= 10
                                    && move != ttMove
                                    && (ply >= 64 || (move != killerMoves1[ply] && move != killerMoves2[ply])));

                    if (i == 0) {
                        // Full window for PV node
                        score = delta - pvs(next, opponent, current, nextDepth, ply + 1,
                                           -beta, -alpha, nextExt);
                    } else if (doLMR) {
                        // Reduced depth search first
                        int reduction = 1 + (i >= 8 ? 1 : 0);
                        score = delta - pvs(next, opponent, current, nextDepth - reduction, ply + 1,
                                           -alpha - 1, -alpha, nextExt);
                        // Re-search at full depth if promising
                        if (score > alpha) {
                            next = new VirtualBoard(board);
                            delta = next.applyMoveIdx(move, current);
                            score = delta - pvs(next, opponent, current, nextDepth, ply + 1,
                                               -beta, -alpha, nextExt);
                        }
                    } else {
                        // Null window search
                        score = delta - pvs(next, opponent, current, nextDepth, ply + 1,
                                           -alpha - 1, -alpha, nextExt);
                        if (score > alpha && score < beta) {
                            next = new VirtualBoard(board);
                            delta = next.applyMoveIdx(move, current);
                            score = delta - pvs(next, opponent, current, nextDepth, ply + 1,
                                               -beta, -score, nextExt);
                        }
                    }
                }

                if (score > bestScore) {
                    bestScore = score;
                    bestMove  = move;
                }

                if (score > alpha) {
                    alpha = score;
                }

                if (alpha >= beta) {
                    // ── Killer move update (two-slot) ───────────────────────
                    if (ply < 64) {
                        if (killerMoves1[ply] != move) {
                            killerMoves2[ply] = killerMoves1[ply];
                            killerMoves1[ply] = move;
                        }
                    }
                    // ── History heuristic ────────────────────────────────────
                    historyTable[current.ordinal()][move] += depth * depth;
                    // ── Countermove heuristic ────────────────────────────────
                    if (lastMove >= 0 && lastMove < 1024) {
                        countermoveTable[lastMove][current.ordinal()] = move;
                    }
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

        // ─── Move ordering with TT, killers, countermove, history ───────────

        private void orderMoves(int[] moves, int ttMove, int ply, Player current) {
            double[] scores = new double[moves.length];
            int killer1 = (ply < 64) ? killerMoves1[ply] : -1;
            int killer2 = (ply < 64) ? killerMoves2[ply] : -1;
            int counterMove = (lastMove >= 0 && lastMove < 1024)
                            ? countermoveTable[lastMove][current.ordinal()] : -1;

            for (int i = 0; i < moves.length; i++) {
                int move = moves[i];
                if (move == ttMove)             scores[i] = 2_000_000_000;
                else if (move == killer1)       scores[i] = 1_500_000_000;
                else if (move == killer2)       scores[i] = 1_400_000_000;
                else if (move == counterMove)   scores[i] = 1_300_000_000;
                else {
                    scores[i] = historyTable[current.ordinal()][move];
                    // Tactical bonus: cells closer to explosion are more interesting
                    int maxA = rootBoard.maxAtomsArr[move];
                    int atomsHere = rootBoard.atoms[move];
                    scores[i] += (5 - maxA) * 10;
                    // If we own this cell and it's near-critical, big bonus
                    if (rootBoard.owners[move] == current && atomsHere >= maxA - 1) {
                        scores[i] += 500;
                    }
                }

                // Lazy SMP diversity injection
                if (threadId > 0 && move != ttMove && move != killer1) {
                    scores[i] += Math.random() * 40;
                }
            }

            // Insertion sort (fast for typical move counts)
            for (int i = 1; i < moves.length; i++) {
                int    m = moves[i];
                double s = scores[i];
                int j = i - 1;
                while (j >= 0 && scores[j] < s) {
                    moves[j + 1]  = moves[j];
                    scores[j + 1] = scores[j];
                    j--;
                }
                moves[j + 1]  = m;
                scores[j + 1] = s;
            }
        }

        /**
         * Check if the current player is "in check" — has any cell threatened
         * by an adjacent enemy critical cell. Used for futility pruning safety.
         */
        private boolean isInCheck(VirtualBoard board, Player current) {
            for (int i = 0; i < board.activeCellCount; i++) {
                if (board.owners[i] != current) continue;
                for (int adj : board.explosionTargetsArr[i]) {
                    Player adjOwner = board.owners[adj];
                    if (adjOwner != null && adjOwner != current && adjOwner != Player.Dead) {
                        if (board.atoms[adj] >= board.maxAtomsArr[adj] - 1) {
                            return true;
                        }
                    }
                }
            }
            return false;
        }
    }

    // ═════════════════════════════════════════════════════════════════════════
    // Evaluation Function — The Gemini3 Killer
    // ═════════════════════════════════════════════════════════════════════════

    private static double evaluate(VirtualBoard board, Player myPlayer) {
        double myScore    = 0;
        double enemyScore = 0;
        int myCellCount    = 0;
        int enemyCellCount = 0;
        int myTotalAtoms    = 0;
        int enemyTotalAtoms = 0;

        for (int i = 0; i < board.activeCellCount; i++) {
            Player owner  = board.owners[i];
            double posVal = board.positionWeights[i];

            // ── Empty cell influence ────────────────────────────────────────
            if (owner == null || owner == Player.Dead) {
                for (int adj : board.explosionTargetsArr[i]) {
                    Player adjOwner = board.owners[adj];
                    if (adjOwner == myPlayer) {
                        myScore += posVal * 2.5;
                    } else if (adjOwner != null && adjOwner != Player.Dead) {
                        enemyScore += posVal * 2.5;
                    }
                }
                continue;
            }

            int ats           = board.atoms[i];
            int maxA          = board.maxAtomsArr[i];
            int distToExplode = maxA - ats;

            if (owner == myPlayer) {
                myCellCount++;
                myTotalAtoms += ats;
                myScore += ats * 10.0;
                myScore += posVal * 8.0;

                if (distToExplode <= 1) {
                    // ── Critical threat premium ─────────────────────────────
                    myScore += posVal * 55.0;

                    // ── 1st-order chain detection ───────────────────────────
                    for (int adj : board.explosionTargetsArr[i]) {
                        Player adjOwner = board.owners[adj];
                        if (adjOwner == myPlayer
                                && board.atoms[adj] >= board.maxAtomsArr[adj] - 1) {
                            myScore += 200.0;

                            // ── 2nd-order chain ─────────────────────────────
                            for (int adj2 : board.explosionTargetsArr[adj]) {
                                if (adj2 == i) continue;
                                Player adj2Owner = board.owners[adj2];
                                if (adj2Owner == myPlayer
                                        && board.atoms[adj2] >= board.maxAtomsArr[adj2] - 1) {
                                    myScore += 130.0;

                                    // ── 3rd-order chain ─────────────────────
                                    for (int adj3 : board.explosionTargetsArr[adj2]) {
                                        if (adj3 == adj || adj3 == i) continue;
                                        Player adj3Owner = board.owners[adj3];
                                        if (adj3Owner == myPlayer
                                                && board.atoms[adj3] >= board.maxAtomsArr[adj3] - 1) {
                                            myScore += 80.0;
                                        } else if (adj3Owner != null && adj3Owner != myPlayer
                                                && adj3Owner != Player.Dead) {
                                            myScore += 50.0;
                                        }
                                    }
                                } else if (adj2Owner != null && adj2Owner != myPlayer
                                        && adj2Owner != Player.Dead) {
                                    myScore += 90.0;
                                }
                            }
                        } else if (adjOwner != null && adjOwner != myPlayer
                                && adjOwner != Player.Dead) {
                            myScore += 180.0 + (board.atoms[adj] * 45.0);
                        }
                    }
                } else if (distToExplode == 2) {
                    myScore += posVal * 12.0;

                    // Near-critical stability: bonus if no enemy critical adjacent
                    boolean safe = true;
                    for (int adj : board.explosionTargetsArr[i]) {
                        Player adjOwner = board.owners[adj];
                        if (adjOwner != null && adjOwner != myPlayer && adjOwner != Player.Dead
                                && board.atoms[adj] >= board.maxAtomsArr[adj] - 1) {
                            safe = false;
                            break;
                        }
                    }
                    if (safe) myScore += posVal * 8.0;
                }

                // ── Vulnerability analysis ──────────────────────────────────
                int pressureCount = 0;
                for (int adj : board.explosionTargetsArr[i]) {
                    Player adjOwner = board.owners[adj];
                    if (adjOwner != null && adjOwner != myPlayer && adjOwner != Player.Dead) {
                        int adjDist = board.maxAtomsArr[adj] - board.atoms[adj];
                        if (adjDist <= 1) {
                            pressureCount++;
                            double vulnPenalty = posVal * 22.0 + ats * 18.0;
                            if (distToExplode > 1) {
                                vulnPenalty += posVal * 30.0;
                            }
                            myScore -= vulnPenalty;
                        }
                    }
                }
                if (pressureCount >= 2) {
                    myScore -= pressureCount * 60.0;
                }

                // ── Stability bonus ─────────────────────────────────────────
                if (pressureCount == 0 && distToExplode > 1) {
                    boolean hasEnemyNeighbor = false;
                    for (int adj : board.explosionTargetsArr[i]) {
                        Player adjOwner = board.owners[adj];
                        if (adjOwner != null && adjOwner != myPlayer && adjOwner != Player.Dead) {
                            hasEnemyNeighbor = true;
                            break;
                        }
                    }
                    if (!hasEnemyNeighbor) {
                        myScore += posVal * 5.0;
                    }
                }

            } else {
                // ═══ ENEMY evaluation (symmetric) ═══════════════════════════
                enemyCellCount++;
                enemyTotalAtoms += ats;
                enemyScore += ats * 10.0;
                enemyScore += posVal * 8.0;

                if (distToExplode <= 1) {
                    enemyScore += posVal * 55.0;

                    for (int adj : board.explosionTargetsArr[i]) {
                        Player adjOwner = board.owners[adj];
                        if (adjOwner == owner
                                && board.atoms[adj] >= board.maxAtomsArr[adj] - 1) {
                            enemyScore += 200.0;

                            for (int adj2 : board.explosionTargetsArr[adj]) {
                                if (adj2 == i) continue;
                                Player adj2Owner = board.owners[adj2];
                                if (adj2Owner == owner
                                        && board.atoms[adj2] >= board.maxAtomsArr[adj2] - 1) {
                                    enemyScore += 130.0;

                                    for (int adj3 : board.explosionTargetsArr[adj2]) {
                                        if (adj3 == adj || adj3 == i) continue;
                                        Player adj3Owner = board.owners[adj3];
                                        if (adj3Owner == owner
                                                && board.atoms[adj3] >= board.maxAtomsArr[adj3] - 1) {
                                            enemyScore += 80.0;
                                        } else if (adj3Owner != null && adj3Owner != owner
                                                && adj3Owner != Player.Dead) {
                                            enemyScore += 50.0;
                                        }
                                    }
                                } else if (adj2Owner != null && adj2Owner != owner
                                        && adj2Owner != Player.Dead) {
                                    enemyScore += 90.0;
                                }
                            }
                        } else if (adjOwner != null && adjOwner != owner
                                && adjOwner != Player.Dead) {
                            enemyScore += 180.0 + (board.atoms[adj] * 45.0);
                        }
                    }
                } else if (distToExplode == 2) {
                    enemyScore += posVal * 12.0;

                    boolean safe = true;
                    for (int adj : board.explosionTargetsArr[i]) {
                        Player adjOwner = board.owners[adj];
                        if (adjOwner != null && adjOwner != owner && adjOwner != Player.Dead
                                && board.atoms[adj] >= board.maxAtomsArr[adj] - 1) {
                            safe = false;
                            break;
                        }
                    }
                    if (safe) enemyScore += posVal * 8.0;
                }

                // Enemy vulnerability (symmetric)
                int pressureCount = 0;
                for (int adj : board.explosionTargetsArr[i]) {
                    Player adjOwner = board.owners[adj];
                    if (adjOwner != null && adjOwner != owner && adjOwner != Player.Dead) {
                        int adjDist = board.maxAtomsArr[adj] - board.atoms[adj];
                        if (adjDist <= 1) {
                            pressureCount++;
                            double vulnPenalty = posVal * 22.0 + ats * 18.0;
                            if (distToExplode > 1) {
                                vulnPenalty += posVal * 30.0;
                            }
                            enemyScore -= vulnPenalty;
                        }
                    }
                }
                if (pressureCount >= 2) {
                    enemyScore -= pressureCount * 60.0;
                }

                if (pressureCount == 0 && distToExplode > 1) {
                    boolean hasEnemyNeighbor = false;
                    for (int adj : board.explosionTargetsArr[i]) {
                        Player adjOwner = board.owners[adj];
                        if (adjOwner != null && adjOwner != owner && adjOwner != Player.Dead) {
                            hasEnemyNeighbor = true;
                            break;
                        }
                    }
                    if (!hasEnemyNeighbor) {
                        enemyScore += posVal * 5.0;
                    }
                }
            }
        }

        // ── Cell Dominance Bonus ────────────────────────────────────────────
        double dominance = 0;
        if (myCellCount + enemyCellCount > 0) {
            double myRatio = (double) myCellCount / (myCellCount + enemyCellCount);
            if (myRatio > 0.6) {
                dominance = (myRatio - 0.5) * 500.0;
            } else if (myRatio < 0.4) {
                dominance = (myRatio - 0.5) * 500.0;
            }
        }

        // ── Atom Advantage Multiplier ───────────────────────────────────────
        double atomDiff = myTotalAtoms - enemyTotalAtoms;
        double atomMultiplier = 0;
        if (atomDiff > 5)       atomMultiplier = atomDiff * 3.0;
        else if (atomDiff < -5) atomMultiplier = atomDiff * 3.0;

        return myScore - enemyScore + dominance + atomMultiplier;
    }

    // ═════════════════════════════════════════════════════════════════════════
    // Opening Gambit
    // ═════════════════════════════════════════════════════════════════════════

    private static boolean isOpeningPhase(VirtualBoard board, Player botPlayer) {
        int myAtoms = 0, totalAtoms = 0;
        for (int i = 0; i < board.activeCellCount; i++) {
            Player owner = board.owners[i];
            if (owner != null && owner != Player.Dead) {
                totalAtoms += board.atoms[i];
                if (owner == botPlayer) myAtoms += board.atoms[i];
            }
        }
        return myAtoms <= 2 && totalAtoms <= 6;
    }

    private static Cell openingGambit(VirtualBoard board, Player botPlayer) {
        int    bestIdx = -1;
        double bestVal = Double.NEGATIVE_INFINITY;

        for (int i = 0; i < board.activeCellCount; i++) {
            Player owner = board.owners[i];
            if (owner != null && owner != botPlayer && owner != Player.Dead) continue;

            double val = board.positionWeights[i];

            for (int adj : board.explosionTargetsArr[i]) {
                Player adjOwner = board.owners[adj];
                if (adjOwner == null) {
                    val += board.positionWeights[adj] * 0.3;
                } else if (adjOwner != botPlayer && adjOwner != Player.Dead) {
                    val -= 5.0;
                    if (board.atoms[adj] >= board.maxAtomsArr[adj] - 1) {
                        val -= 15.0;
                    }
                }
            }

            if (val > bestVal) {
                bestVal = val;
                bestIdx = i;
            }
        }
        return (bestIdx >= 0) ? board.indexToCell[bestIdx] : null;
    }

    // ═════════════════════════════════════════════════════════════════════════
    // VirtualBoard — Lightweight Board Simulation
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
            } else if (atoms[moveIdx] == maxA - 1) score += 40;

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
