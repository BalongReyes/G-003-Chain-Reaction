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

/**
 * BotLogicClaude — Ultimate AI Brain (Domination Edition v2)
 *
 * Key improvements over v1 and BotLogicGemini:
 *
 *  1. Array-based Transposition Table (2^20) with full hash verification
 *  2. PV/Hash-Move Ordering at every node
 *  3. Search depth 9 with dynamic time allocation
 *  4. Incremental cellCounts[] for O(1) win/loss detection
 *  5. Hyper-Aggressive Symmetric Evaluator with multi-hop chain detection
 *  6. Search Extensions for explosive moves (Chain Reaction's "check extension")
 *  7. Enhanced move ordering with tactical capture-potential bonus
 *  8. Killer Heuristic — remembers cutoff moves at each depth
 *  9. NO null-move pruning (too dangerous in Chain Reaction)
 * 10. Conservative LMR — only for truly quiet moves deep in the tree
 * 11. Proper aspiration re-search with expanded windows
 * 12. Cell dominance scoring — controls game-winning strategy
 */
public class BotLogicClaude {

    // ─── Difficulty ────────────────────────────────────────────────────────────
    public enum Difficulty {
        EASY, MEDIUM, HARD
    }

    public static Difficulty currentDifficulty = Difficulty.HARD;

    // ─── Last-move indicator (for rendering) ───────────────────────────────────
    public static Cell lastBotMove = null;
    public static Player lastBotPlayer = null;

    // ═══════════════════════════════════════════════════════════════════════════
    // Constants
    // ═══════════════════════════════════════════════════════════════════════════

    private static final double WIN_SCORE = 1_000_000_000;
    private static final double LOSE_SCORE = -1_000_000_000;

    private static final byte TT_EXACT = 0;
    private static final byte TT_LOWER = 1;
    private static final byte TT_UPPER = 2;

    private static final int TT_SIZE = 1 << 20; // 1,048,576 entries
    private static final int TT_MASK = TT_SIZE - 1;

    // Killer move table: killerMoves[depth] = move index that caused cutoff
    private static final int MAX_SEARCH_DEPTH = 20;
    private static final int MAX_EXTENSIONS = 3; // cap extensions per branch

    // ═══════════════════════════════════════════════════════════════════════════
    // Public Entry Point
    // ═══════════════════════════════════════════════════════════════════════════

    public static Cell calculateBestMove(Player botPlayer, Main main) {
        switch (currentDifficulty) {
            case EASY:
                return calculateEasyMove(botPlayer, main);
            case HARD:
                return calculateHardMove(botPlayer, main);
            case MEDIUM:
            default:
                return calculateMediumMove(botPlayer, main);
        }
    }

    // ─── Easy: biased-random — prefers cells 1 step from exploding ─────────────
    private static Cell calculateEasyMove(Player botPlayer, Main main) {
        VirtualBoard board = new VirtualBoard(main);
        List<Cell> moves = board.getValidMoves(botPlayer);
        if (!moves.isEmpty()) {
            List<Cell> hotMoves = new ArrayList<>();
            for (int i = 0; i < board.activeCellCount; i++) {
                if (board.indexToCell[i] != null) {
                    Player owner = board.owners[i];
                    if ((owner == null || owner == botPlayer || owner == Player.Dead)
                            && board.atoms[i] == board.maxAtomsArr[i] - 1) {
                        hotMoves.add(board.indexToCell[i]);
                    }
                }
            }
            if (!hotMoves.isEmpty()) {
                return hotMoves.get((int) (Math.random() * hotMoves.size()));
            }
            return moves.get((int) (Math.random() * moves.size()));
        }
        return null;
    }

    // ─── Medium: iterative deepening up to depth 4, 400 ms budget ──────────────
    private static Cell calculateMediumMove(Player botPlayer, Main main) {
        return runIterativeDeepening(botPlayer, main, 4, 400L, false);
    }

    // ─── Hard: iterative deepening up to depth 9, 1000 ms + aspiration ─────────
    private static Cell calculateHardMove(Player botPlayer, Main main) {
        return runIterativeDeepening(botPlayer, main, 9, 1000L, true);
    }

    // ═══════════════════════════════════════════════════════════════════════════
    // Search Infrastructure
    // ═══════════════════════════════════════════════════════════════════════════

    /** Thrown to abort the search when the time budget runs out. */
    private static final class TimeOutException extends Exception {
    }

    /**
     * Iterative-deepening NegaMax with Alpha-Beta pruning, array-based
     * transposition table, PV move ordering, killer heuristic,
     * search extensions, and aspiration windows.
     */
    private static Cell runIterativeDeepening(Player botPlayer, Main main,
            int maxDepth, long timeLimitMs,
            boolean useAspiration) {
        VirtualBoard rootBoard = new VirtualBoard(main);
        Player enemyPlayer = Player.GetNextPlayer(botPlayer, false);

        // Array-based transposition table
        TranspositionEntry[] ttable = new TranspositionEntry[TT_SIZE];

        // Killer moves table — cleared each turn
        int[] killerMoves = new int[MAX_SEARCH_DEPTH];
        Arrays.fill(killerMoves, -1);

        long startTime = System.currentTimeMillis();
        List<Cell> bestMoves = new ArrayList<>();

        // Opening Gambit: steer toward high-value positions early on
        if (isOpeningPhase(rootBoard, botPlayer)) {
            Cell openingMove = aggressiveOpeningGambit(rootBoard, botPlayer);
            if (openingMove != null)
                return openingMove;
        }

        double prevBestScore = 0;
        long rootHash = rootBoard.computeHash(botPlayer);

        for (int depth = 1; depth <= maxDepth; depth++) {
            List<Cell> currentBestMoves = new ArrayList<>();
            double bestScore;
            double alpha, beta;

            if (useAspiration && depth > 2) {
                double window = 300;
                alpha = prevBestScore - window;
                beta = prevBestScore + window;
            } else {
                alpha = -Double.MAX_VALUE;
                beta = Double.MAX_VALUE;
            }

            int attempts = 0;
            boolean searchSuccess = false;

            while (attempts < 3) {
                currentBestMoves.clear();
                bestScore = -Double.MAX_VALUE;
                int bestRootMoveIdx = -1;

                try {
                    int[] moves = rootBoard.getValidMoveIndices(botPlayer);

                    // ── PV/Hash Move Ordering at root ──
                    int rootIndex = (int) (rootHash & TT_MASK);
                    TranspositionEntry rootCached = ttable[rootIndex];
                    int rootBestMoveFromTT = (rootCached != null && rootCached.hash == rootHash)
                            ? rootCached.bestMoveIdx : -1;
                    if (rootBestMoveFromTT != -1) {
                        for (int i = 0; i < moves.length; i++) {
                            if (moves[i] == rootBestMoveFromTT) {
                                for (int j = i; j > 0; j--) {
                                    moves[j] = moves[j - 1];
                                }
                                moves[0] = rootBestMoveFromTT;
                                break;
                            }
                        }
                    }

                    for (int mi = 0; mi < moves.length; mi++) {
                        int moveIdx = moves[mi];
                        Cell c = rootBoard.indexToCell[moveIdx];
                        VirtualBoard next = new VirtualBoard(rootBoard);
                        double delta = next.applyMoveIdx(moveIdx, botPlayer);

                        // Instant win — no need to search any further
                        if (delta >= WIN_SCORE)
                            return c;

                        double score;
                        if (delta <= LOSE_SCORE) {
                            score = LOSE_SCORE;
                        } else {
                            // Search extension at root: if the move triggers an
                            // explosion, extend by 1 ply to see consequences.
                            // Safe here: one-time extension, depth still decreases
                            // inside negaMax.
                            int searchDepth = depth - 1;
                            if (delta >= 100 && searchDepth < maxDepth) {
                                searchDepth = Math.min(searchDepth + 1, depth);
                            }

                            score = delta - negaMax(next, enemyPlayer, botPlayer,
                                    searchDepth, -beta, -alpha,
                                    startTime, timeLimitMs, ttable, killerMoves,
                                    1, MAX_EXTENSIONS);
                        }

                        if (score > bestScore) {
                            bestScore = score;
                            currentBestMoves.clear();
                            currentBestMoves.add(c);
                            bestRootMoveIdx = moveIdx;
                        } else if (score == bestScore) {
                            currentBestMoves.add(c);
                            if (bestRootMoveIdx == -1) {
                                bestRootMoveIdx = moveIdx;
                            }
                        }

                        if (score > alpha)
                            alpha = score;
                        if (useAspiration && alpha >= beta)
                            break;
                    }

                    // Aspiration re-search on failure
                    if (useAspiration && depth > 2 && attempts < 2) {
                        if (bestScore <= alpha && alpha > -Double.MAX_VALUE / 2) {
                            // Failed low: widen alpha
                            alpha = -Double.MAX_VALUE;
                            beta = Double.MAX_VALUE;
                            attempts++;
                            continue;
                        } else if (bestScore >= beta && beta < Double.MAX_VALUE / 2) {
                            // Failed high: widen beta
                            alpha = -Double.MAX_VALUE;
                            beta = Double.MAX_VALUE;
                            attempts++;
                            continue;
                        }
                    }

                    searchSuccess = true;

                    if (!currentBestMoves.isEmpty() && bestRootMoveIdx != -1) {
                        bestMoves.clear();
                        bestMoves.addAll(currentBestMoves);
                        prevBestScore = bestScore;

                        // Store root result in TT
                        int rootIndexStore = (int) (rootHash & TT_MASK);
                        TranspositionEntry cached = ttable[rootIndexStore];
                        if (cached == null || depth >= cached.depth) {
                            ttable[rootIndexStore] = new TranspositionEntry(
                                    rootHash, bestScore, depth, TT_EXACT, bestRootMoveIdx);
                        }
                    }
                    break;

                } catch (TimeOutException e) {
                    break; // keep last fully-completed depth's results
                }
            }

            if (!searchSuccess) {
                break;
            }
            if (bestMoves.isEmpty()) {
                break;
            }
            if (prevBestScore >= WIN_SCORE / 2) {
                break; // decisive win found
            }
        }

        if (!bestMoves.isEmpty()) {
            return bestMoves.get((int) (Math.random() * bestMoves.size()));
        }

        // Absolute fallback
        int[] fallbackMoves = rootBoard.getValidMoveIndices(botPlayer);
        if (fallbackMoves.length > 0) {
            return rootBoard.indexToCell[fallbackMoves[0]];
        }
        return null;
    }

    // ═══════════════════════════════════════════════════════════════════════════
    // NegaMax with TT, Killer Heuristic, Search Extensions, and Conservative LMR
    // ═══════════════════════════════════════════════════════════════════════════

    private static double negaMax(VirtualBoard board, Player currentPlayer,
            Player opponentPlayer, int depth,
            double alpha, double beta,
            long startTime, long timeLimit,
            TranspositionEntry[] ttable,
            int[] killerMoves, int ply,
            int extensionsLeft)
            throws TimeOutException {

        if (System.currentTimeMillis() - startTime > timeLimit)
            throw new TimeOutException();

        // ── Transposition table lookup with hash verification ──
        long hash = board.computeHash(currentPlayer);
        int index = (int) (hash & TT_MASK);
        TranspositionEntry cached = ttable[index];
        int hashMoveIdx = -1;

        if (cached != null && cached.hash == hash) {
            hashMoveIdx = cached.bestMoveIdx;
            if (cached.depth >= depth) {
                if (cached.flag == TT_EXACT)
                    return cached.score;
                if (cached.flag == TT_LOWER)
                    alpha = Math.max(alpha, cached.score);
                if (cached.flag == TT_UPPER)
                    beta = Math.min(beta, cached.score);
                if (alpha >= beta)
                    return cached.score;
            }
        }

        if (depth <= 0) {
            double eval = evaluateAggressive(board, currentPlayer);
            TranspositionEntry cachedLeaf = ttable[index];
            if (cachedLeaf == null || cachedLeaf.hash != hash || 0 >= cachedLeaf.depth) {
                ttable[index] = new TranspositionEntry(hash, eval, 0, TT_EXACT, -1);
            }
            return eval;
        }

        int[] validMoves = board.getValidMoveIndices(currentPlayer);

        if (validMoves.length == 0) {
            TranspositionEntry cachedTerm = ttable[index];
            if (cachedTerm == null || cachedTerm.hash != hash || depth >= cachedTerm.depth) {
                ttable[index] = new TranspositionEntry(hash, LOSE_SCORE, depth, TT_EXACT, -1);
            }
            return LOSE_SCORE;
        }

        // ── PV/Hash Move Ordering ──
        // First try the hash move, then the killer move, then the rest
        if (hashMoveIdx != -1) {
            for (int i = 0; i < validMoves.length; i++) {
                if (validMoves[i] == hashMoveIdx) {
                    for (int j = i; j > 0; j--) {
                        validMoves[j] = validMoves[j - 1];
                    }
                    validMoves[0] = hashMoveIdx;
                    break;
                }
            }
        }

        // Killer move ordering — try the move that caused a cutoff at this depth
        int killerIdx = (ply < MAX_SEARCH_DEPTH) ? killerMoves[ply] : -1;
        if (killerIdx != -1 && killerIdx != hashMoveIdx) {
            int insertPos = (hashMoveIdx != -1) ? 1 : 0;
            for (int i = insertPos; i < validMoves.length; i++) {
                if (validMoves[i] == killerIdx) {
                    for (int j = i; j > insertPos; j--) {
                        validMoves[j] = validMoves[j - 1];
                    }
                    validMoves[insertPos] = killerIdx;
                    break;
                }
            }
        }

        double maxScore = -Double.MAX_VALUE;
        double originalAlpha = alpha;
        int bestMoveIdx = -1;

        for (int mi = 0; mi < validMoves.length; mi++) {
            int moveIdx = validMoves[mi];
            VirtualBoard next = new VirtualBoard(board);
            double delta = next.applyMoveIdx(moveIdx, currentPlayer);

            if (delta >= WIN_SCORE) {
                maxScore = WIN_SCORE;
                bestMoveIdx = moveIdx;
                break;
            }

            double score;
            if (delta <= LOSE_SCORE) {
                score = LOSE_SCORE;
            } else {
                // ── Search Extension for explosive moves (ply-limited) ──
                // When a move triggers an explosion, extend by 1 ply to see
                // chain consequences. SAFETY: capped by extensionsLeft to
                // prevent infinite recursion during long chain reactions.
                int searchDepth = depth - 1;
                int nextExtensions = extensionsLeft;
                if (delta >= 100 && extensionsLeft > 0 && depth >= 2) {
                    searchDepth = depth; // extend: keep same depth
                    nextExtensions = extensionsLeft - 1; // consume 1 extension
                }

                // ── Conservative Late Move Reduction ──
                // Only apply to truly quiet moves (no explosions, not near-critical)
                // deep in the tree, and only for moves well past the first few.
                boolean doLMR = (mi >= 4 && searchDepth >= 3 && delta <= 10);

                if (doLMR) {
                    // Reduced depth search
                    score = delta - negaMax(next, opponentPlayer, currentPlayer,
                            searchDepth - 1, -beta, -alpha,
                            startTime, timeLimit, ttable, killerMoves,
                            ply + 1, nextExtensions);

                    // Re-search at full depth if promising
                    if (score > alpha) {
                        next = new VirtualBoard(board);
                        delta = next.applyMoveIdx(moveIdx, currentPlayer);
                        score = delta - negaMax(next, opponentPlayer, currentPlayer,
                                searchDepth, -beta, -alpha,
                                startTime, timeLimit, ttable, killerMoves,
                                ply + 1, nextExtensions);
                    }
                } else {
                    // Full depth search
                    score = delta - negaMax(next, opponentPlayer, currentPlayer,
                            searchDepth, -beta, -alpha,
                            startTime, timeLimit, ttable, killerMoves,
                            ply + 1, nextExtensions);
                }
            }

            if (score > maxScore) {
                maxScore = score;
                bestMoveIdx = moveIdx;
            }
            if (score > alpha) {
                alpha = score;
            }
            if (alpha >= beta) {
                // ── Killer Heuristic: remember this cutoff move ──
                if (ply < MAX_SEARCH_DEPTH) {
                    killerMoves[ply] = moveIdx;
                }
                break;
            }
        }

        // ── Store in Transposition Table ──
        byte ttFlag;
        if (maxScore <= originalAlpha) {
            ttFlag = TT_UPPER;
        } else if (maxScore >= beta) {
            ttFlag = TT_LOWER;
        } else {
            ttFlag = TT_EXACT;
        }

        if (maxScore == -Double.MAX_VALUE)
            maxScore = 0;

        TranspositionEntry cachedStore = ttable[index];
        if (cachedStore == null || cachedStore.hash != hash || depth >= cachedStore.depth) {
            ttable[index] = new TranspositionEntry(hash, maxScore, depth, ttFlag, bestMoveIdx);
        }
        return maxScore;
    }

    // ═══════════════════════════════════════════════════════════════════════════
    // Hyper-Aggressive Symmetric Evaluator with Multi-Hop Chain Detection
    // ═══════════════════════════════════════════════════════════════════════════
    //
    // Returns a score from myPlayer's perspective (positive = winning).
    //
    // Factors:
    //   • Atom count:        10.0 per atom
    //   • Territory:          8.0 × position weight per cell
    //   • Critical threats:  50.0 × position weight (dist ≤ 1 to explode)
    //   • Chain potential:  200.0 per adjacent friendly critical (cascade ready)
    //                       180.0 + atoms×45.0 per adjacent enemy (capture ready)
    //   • Multi-hop chain: 120.0 per 2nd-order chain link (cascade of cascades)
    //   • Vulnerability:   -22.0 × posVal - 18.0 × atoms if adj to enemy critical
    //                      extra -30.0 × posVal if can't explode back
    //   • Empty influence:   2.5 × posVal for each adjacent owned cell
    //   • Cell dominance:  bonus when owning more cells overall
    // ───────────────────────────────────────────────────────────────────────────

    private static double evaluateAggressive(VirtualBoard board, Player myPlayer) {
        double myScore = 0;
        double enemyScore = 0;
        int myCellCount = 0;
        int enemyCellCount = 0;
        int myTotalAtoms = 0;
        int enemyTotalAtoms = 0;

        for (int i = 0; i < board.activeCellCount; i++) {
            Player owner = board.owners[i];
            double posVal = board.positionWeights[i];

            if (owner == null || owner == Player.Dead) {
                // Influence over empty cells — who controls more territory?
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

            int ats = board.atoms[i];
            int maxA = board.maxAtomsArr[i];
            int distToExplode = maxA - ats;

            if (owner == myPlayer) {
                myCellCount++;
                myTotalAtoms += ats;
                myScore += ats * 10.0;     // Atom advantage
                myScore += posVal * 8.0;   // Territory advantage

                if (distToExplode <= 1) {
                    myScore += posVal * 50.0; // Critical threat premium

                    // Chain reaction potential (1st order)
                    for (int adj : board.explosionTargetsArr[i]) {
                        Player adjOwner = board.owners[adj];
                        if (adjOwner == myPlayer
                                && board.atoms[adj] >= board.maxAtomsArr[adj] - 1) {
                            myScore += 200.0; // Friendly chain amplification

                            // Multi-hop chain (2nd order): does this chain continue?
                            for (int adj2 : board.explosionTargetsArr[adj]) {
                                if (adj2 != i) { // don't double-count the source
                                    Player adj2Owner = board.owners[adj2];
                                    if (adj2Owner == myPlayer
                                            && board.atoms[adj2] >= board.maxAtomsArr[adj2] - 1) {
                                        myScore += 120.0; // Multi-hop chain!
                                    } else if (adj2Owner != null && adj2Owner != myPlayer
                                            && adj2Owner != Player.Dead) {
                                        myScore += 90.0; // Chain reaches enemy!
                                    }
                                }
                            }
                        } else if (adjOwner != null && adjOwner != myPlayer
                                && adjOwner != Player.Dead) {
                            // We're about to explode onto an enemy
                            myScore += 180.0 + (board.atoms[adj] * 45.0);
                        }
                    }
                } else if (distToExplode == 2) {
                    // Near-critical: bonus for cells 2 away from exploding
                    myScore += posVal * 10.0;
                }

                // Vulnerability: penalize cells next to enemy critical cells
                for (int adj : board.explosionTargetsArr[i]) {
                    Player adjOwner = board.owners[adj];
                    if (adjOwner != null && adjOwner != myPlayer && adjOwner != Player.Dead) {
                        int adjDist = board.maxAtomsArr[adj] - board.atoms[adj];
                        if (adjDist <= 1) {
                            double vulnPenalty = posVal * 22.0 + ats * 18.0;
                            if (distToExplode > 1) {
                                // Extra penalty: can't explode back immediately
                                vulnPenalty += posVal * 30.0;
                            }
                            myScore -= vulnPenalty;
                        }
                    }
                }

            } else {
                // ── Symmetric enemy evaluation ──
                enemyCellCount++;
                enemyTotalAtoms += ats;
                enemyScore += ats * 10.0;
                enemyScore += posVal * 8.0;

                if (distToExplode <= 1) {
                    enemyScore += posVal * 50.0;

                    for (int adj : board.explosionTargetsArr[i]) {
                        Player adjOwner = board.owners[adj];
                        if (adjOwner == owner
                                && board.atoms[adj] >= board.maxAtomsArr[adj] - 1) {
                            enemyScore += 200.0;

                            // Multi-hop chain (2nd order)
                            for (int adj2 : board.explosionTargetsArr[adj]) {
                                if (adj2 != i) {
                                    Player adj2Owner = board.owners[adj2];
                                    if (adj2Owner == owner
                                            && board.atoms[adj2] >= board.maxAtomsArr[adj2] - 1) {
                                        enemyScore += 120.0;
                                    } else if (adj2Owner != null && adj2Owner != owner
                                            && adj2Owner != Player.Dead) {
                                        enemyScore += 90.0;
                                    }
                                }
                            }
                        } else if (adjOwner != null && adjOwner != owner
                                && adjOwner != Player.Dead) {
                            enemyScore += 180.0 + (board.atoms[adj] * 45.0);
                        }
                    }
                } else if (distToExplode == 2) {
                    enemyScore += posVal * 10.0;
                }

                // Enemy vulnerability (symmetric)
                for (int adj : board.explosionTargetsArr[i]) {
                    Player adjOwner = board.owners[adj];
                    if (adjOwner != null && adjOwner != owner && adjOwner != Player.Dead) {
                        int adjDist = board.maxAtomsArr[adj] - board.atoms[adj];
                        if (adjDist <= 1) {
                            double vulnPenalty = posVal * 22.0 + ats * 18.0;
                            if (distToExplode > 1) {
                                vulnPenalty += posVal * 30.0;
                            }
                            enemyScore -= vulnPenalty;
                        }
                    }
                }
            }
        }

        // ── Cell Dominance Bonus ──
        // Having more cells on the board is a strategic advantage
        // (more options, more pressure, harder to eliminate)
        double dominance = 0;
        if (myCellCount + enemyCellCount > 0) {
            double myRatio = (double) myCellCount / (myCellCount + enemyCellCount);
            if (myRatio > 0.6) {
                dominance = (myRatio - 0.5) * 500.0; // Strong dominance bonus
            } else if (myRatio < 0.4) {
                dominance = (myRatio - 0.5) * 500.0; // Negative: we're dominated
            }
        }

        // ── Atom Advantage Multiplier ──
        // When we have more atoms overall, every atom counts more
        double atomDiff = myTotalAtoms - enemyTotalAtoms;
        double atomMultiplier = 0;
        if (atomDiff > 5) {
            atomMultiplier = atomDiff * 3.0;
        } else if (atomDiff < -5) {
            atomMultiplier = atomDiff * 3.0;
        }

        return myScore - enemyScore + dominance + atomMultiplier;
    }

    // ═══════════════════════════════════════════════════════════════════════════
    // Opening Gambit
    // ═══════════════════════════════════════════════════════════════════════════

    /** True when the bot has placed ≤ 2 atoms and total board atoms ≤ 6. */
    private static boolean isOpeningPhase(VirtualBoard board, Player botPlayer) {
        int myAtoms = 0;
        int totalAtoms = 0;
        for (int i = 0; i < board.activeCellCount; i++) {
            Player owner = board.owners[i];
            if (owner != null && owner != Player.Dead) {
                totalAtoms += board.atoms[i];
                if (owner == botPlayer) {
                    myAtoms += board.atoms[i];
                }
            }
        }
        return myAtoms <= 2 && totalAtoms <= 6;
    }

    /**
     * Picks the unoccupied (or friendly) cell with the highest position weight,
     * penalizing cells adjacent to enemy presence (especially near-critical).
     * Also gives bonus to cells that are adjacent to empty high-value cells
     * (building toward chain setups).
     */
    private static Cell aggressiveOpeningGambit(VirtualBoard board, Player botPlayer) {
        int bestIdx = -1;
        double bestVal = Double.NEGATIVE_INFINITY;

        for (int i = 0; i < board.activeCellCount; i++) {
            Player owner = board.owners[i];
            if (owner != null && owner != botPlayer && owner != Player.Dead)
                continue;
            double val = board.positionWeights[i];

            // Bonus: adjacent empty corners/edges are good for future chains
            for (int adj : board.explosionTargetsArr[i]) {
                Player adjOwner = board.owners[adj];
                if (adjOwner == null) {
                    // Adjacent empty high-value cell → future chain potential
                    val += board.positionWeights[adj] * 0.3;
                } else if (adjOwner != botPlayer && adjOwner != Player.Dead) {
                    val -= 5.0;
                    if (board.atoms[adj] >= board.maxAtomsArr[adj] - 1) {
                        val -= 15.0; // adjacent near-critical enemy is very dangerous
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

    // ═══════════════════════════════════════════════════════════════════════════
    // Transposition Table Entry
    // ═══════════════════════════════════════════════════════════════════════════

    private static final class TranspositionEntry {
        final long hash;       // Full hash for collision detection
        final double score;
        final int depth;
        final byte flag;
        final int bestMoveIdx; // PV move ordering

        TranspositionEntry(long hash, double score, int depth, byte flag, int bestMoveIdx) {
            this.hash = hash;
            this.score = score;
            this.depth = depth;
            this.flag = flag;
            this.bestMoveIdx = bestMoveIdx;
        }
    }

    // ═══════════════════════════════════════════════════════════════════════════
    // VirtualBoard — Lightweight Directed-Graph Simulation
    // ═══════════════════════════════════════════════════════════════════════════

    private static class VirtualBoard {

        // ─── Static topology (built once per bot turn from real board) ─────────
        Cell[] indexToCell;
        int[] maxAtomsArr;
        int[][] explosionTargetsArr;
        int activeCellCount;
        boolean[] isShieldArr;
        boolean hasShields;
        double[] positionWeights; // by adjacency: 1→15, 2→10, 3→6, 4→3, else→2

        // ─── Zobrist hashing ───────────────────────────────────────────────────
        long[][] zobristAtoms; // [cellIdx][atomsCapped * MAX_PLAYERS + playerOrd]
        long[] zobristPlayer;  // per-player turn contribution

        private static final int MAX_PLAYERS = Player.values().length;

        // ─── Per-state mutable arrays ──────────────────────────────────────────
        int[] atoms;
        Player[] owners;
        int[] atomMaskArr;
        Player[] shieldOwnerArr;
        int[] shieldDamageArr;
        int[] cellCounts; // Incremental ownership tracking

        // ─── Build topology from the live game board ───────────────────────────
        public VirtualBoard(Main main) {
            hasShields = false;
            List<Cell> activeCells = new ArrayList<>();
            for (Cell c : main.handlerCell.getArray()) {
                if (!c.isCellSpace())
                    activeCells.add(c);
            }
            activeCellCount = activeCells.size();

            indexToCell = new Cell[activeCellCount];
            Map<Cell, Integer> cellToIndex = new HashMap<>();
            for (int i = 0; i < activeCellCount; i++) {
                indexToCell[i] = activeCells.get(i);
                cellToIndex.put(indexToCell[i], i);
            }

            maxAtomsArr = new int[activeCellCount];
            explosionTargetsArr = new int[activeCellCount][];
            isShieldArr = new boolean[activeCellCount];
            positionWeights = new double[activeCellCount];

            atoms = new int[activeCellCount];
            owners = new Player[activeCellCount];
            atomMaskArr = new int[activeCellCount];
            shieldOwnerArr = new Player[activeCellCount];
            shieldDamageArr = new int[activeCellCount];

            for (int i = 0; i < activeCellCount; i++) {
                Cell c = indexToCell[i];
                atoms[i] = c.getManagerAtoms().atomsSize();
                owners[i] = c.getManagerAtoms().getPlayer();

                int mask = 0;
                for (Player p : c.getManagerAtoms().getDifferentAtoms()) {
                    mask |= (1 << p.ordinal());
                }
                atomMaskArr[i] = mask;

                if (c instanceof CellBlackHole) {
                    maxAtomsArr[i] = 999_999;
                } else {
                    maxAtomsArr[i] = c.getManagerAtoms().getMaxAtoms();
                }

                if (c instanceof CellShield) {
                    isShieldArr[i] = true;
                    hasShields = true;
                    CellShield cs = (CellShield) c;
                    shieldOwnerArr[i] = cs.getManagerShield().getShield();
                    shieldDamageArr[i] = cs.getManagerShield().getShieldDestroy();
                }

                // Explosion target graph
                List<Cell> targets = new ArrayList<>();
                if (c instanceof CellCannon) {
                    CellCannon cc = (CellCannon) c;
                    if (cc.CannonTarget != null && !cc.CannonTarget.isCellSpace()) {
                        targets.add(cc.CannonTarget);
                    } else {
                        for (IDDirection d : IDDirection.values()) {
                            Cell adj = c.getManagerSideCell().getSide(d);
                            if (adj != null && !adj.isCellSpace())
                                targets.add(adj);
                        }
                    }
                } else {
                    for (IDDirection d : IDDirection.values()) {
                        Cell adj = c.getManagerSideCell().getSide(d);
                        if (adj != null && !adj.isCellSpace())
                            targets.add(adj);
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
                for (int j = 0; j < targets.size(); j++) {
                    explosionTargetsArr[i][j] = cellToIndex.get(targets.get(j));
                }

                // Position weight by adjacency count
                int numTargets = targets.size();
                if (numTargets == 1)
                    positionWeights[i] = 15.0;
                else if (numTargets == 2)
                    positionWeights[i] = 10.0;
                else if (numTargets == 3)
                    positionWeights[i] = 6.0;
                else if (numTargets == 4)
                    positionWeights[i] = 3.0;
                else
                    positionWeights[i] = 2.0;
            }

            // Build Zobrist hashing tables (deterministic seed for reproducibility)
            Random rng = new Random(0xDEADBEEF_CAFEBABEL);
            zobristAtoms = new long[activeCellCount][6 * MAX_PLAYERS];
            for (int i = 0; i < activeCellCount; i++) {
                for (int j = 0; j < 6 * MAX_PLAYERS; j++) {
                    zobristAtoms[i][j] = rng.nextLong();
                }
            }
            zobristPlayer = new long[MAX_PLAYERS];
            for (int i = 0; i < MAX_PLAYERS; i++) {
                zobristPlayer[i] = rng.nextLong();
            }

            // Initialize incremental cell counts
            cellCounts = new int[MAX_PLAYERS];
            for (int i = 0; i < activeCellCount; i++) {
                if (owners[i] != null) {
                    cellCounts[owners[i].ordinal()]++;
                }
            }
        }

        // ─── Fast copy constructor (minimal allocation) ────────────────────────
        public VirtualBoard(VirtualBoard other) {
            this.indexToCell = other.indexToCell;
            this.maxAtomsArr = other.maxAtomsArr;
            this.explosionTargetsArr = other.explosionTargetsArr;
            this.activeCellCount = other.activeCellCount;
            this.isShieldArr = other.isShieldArr;
            this.hasShields = other.hasShields;
            this.positionWeights = other.positionWeights;
            this.zobristAtoms = other.zobristAtoms;
            this.zobristPlayer = other.zobristPlayer;

            this.atoms = new int[activeCellCount];
            this.owners = new Player[activeCellCount];
            this.atomMaskArr = new int[activeCellCount];

            System.arraycopy(other.atoms, 0, this.atoms, 0, activeCellCount);
            System.arraycopy(other.owners, 0, this.owners, 0, activeCellCount);
            System.arraycopy(other.atomMaskArr, 0, this.atomMaskArr, 0, activeCellCount);

            if (hasShields) {
                this.shieldOwnerArr = new Player[activeCellCount];
                this.shieldDamageArr = new int[activeCellCount];
                System.arraycopy(other.shieldOwnerArr, 0, this.shieldOwnerArr, 0, activeCellCount);
                System.arraycopy(other.shieldDamageArr, 0, this.shieldDamageArr, 0, activeCellCount);
            } else {
                this.shieldOwnerArr = other.shieldOwnerArr;
                this.shieldDamageArr = other.shieldDamageArr;
            }

            this.cellCounts = new int[MAX_PLAYERS];
            System.arraycopy(other.cellCounts, 0, this.cellCounts, 0, MAX_PLAYERS);
        }

        // ─── Incremental ownership tracking ────────────────────────────────────
        private void setCellOwner(int idx, Player newOwner) {
            Player oldOwner = owners[idx];
            if (oldOwner != newOwner) {
                if (oldOwner != null) cellCounts[oldOwner.ordinal()]--;
                if (newOwner != null) cellCounts[newOwner.ordinal()]++;
                owners[idx] = newOwner;
            }
        }

        // ─── Zobrist board hash ────────────────────────────────────────────────
        public long computeHash(Player currentPlayer) {
            long h = zobristPlayer[currentPlayer.ordinal()];
            for (int i = 0; i < activeCellCount; i++) {
                if (owners[i] != null) {
                    int ats = Math.min(atoms[i], 5);
                    int pOrd = owners[i].ordinal();
                    h ^= zobristAtoms[i][ats * MAX_PLAYERS + pOrd];
                }
            }
            return h;
        }

        // ─── Move helpers ──────────────────────────────────────────────────────

        public List<Cell> getValidMoves(Player p) {
            List<Cell> moves = new ArrayList<>();
            for (int i = 0; i < activeCellCount; i++) {
                Player owner = owners[i];
                if (owner == null || owner == p || owner == Player.Dead)
                    moves.add(indexToCell[i]);
            }
            return moves;
        }

        /**
         * Valid moves sorted by composite priority for alpha-beta pruning.
         *
         * Priority factors:
         * 1. Distance to explosion (closer = higher priority)
         * 2. Position weight (corners/edges first)
         * 3. Current atoms (fuller cells first)
         * 4. Capture potential: bonus if adjacent to enemy cells (tactical awareness)
         */
        public int[] getValidMoveIndices(Player p) {
            int[] temp = new int[activeCellCount];
            int count = 0;

            for (int i = 0; i < activeCellCount; i++) {
                if (maxAtomsArr[i] <= 0)
                    continue;

                // Skip enemy-owned shields
                if (isShieldArr != null && isShieldArr[i]) {
                    Player sOwner = shieldOwnerArr[i];
                    if (sOwner != null && sOwner != p && sOwner != Player.Dead)
                        continue;
                }

                Player owner = owners[i];
                if (owner == null || owner == p || owner == Player.Dead) {
                    temp[count++] = i;
                }
            }

            int[] moves = new int[count];
            System.arraycopy(temp, 0, moves, 0, count);

            // Compute priorities for sorting
            double[] priorities = new double[count];
            for (int i = 0; i < count; i++) {
                int idx = moves[i];
                int distToExplode = maxAtomsArr[idx] - atoms[idx];
                double pri = (10 - distToExplode) * 100.0 + positionWeights[idx] + atoms[idx];

                // ── Tactical capture bonus ──
                // If this cell is owned by us and near-critical, check if
                // exploding would hit enemy cells (captures are high-priority)
                if (owners[idx] == p && distToExplode <= 1) {
                    for (int adj : explosionTargetsArr[idx]) {
                        Player adjOwner = owners[adj];
                        if (adjOwner != null && adjOwner != p && adjOwner != Player.Dead) {
                            pri += 200.0; // Prioritize captures!
                            if (atoms[adj] >= maxAtomsArr[adj] - 1) {
                                pri += 150.0; // Cascading capture — even higher priority
                            }
                        }
                    }
                }

                priorities[i] = pri;
            }

            // Insertion sort (fast for small N)
            for (int i = 1; i < count; i++) {
                int keyMove = moves[i];
                double keyPri = priorities[i];
                int j = i - 1;
                while (j >= 0 && priorities[j] < keyPri) {
                    moves[j + 1] = moves[j];
                    priorities[j + 1] = priorities[j];
                    j--;
                }
                moves[j + 1] = keyMove;
                priorities[j + 1] = keyPri;
            }

            return moves;
        }

        // ─── Apply a move; return immediate heuristic delta ────────────────────
        public double applyMoveIdx(int moveIdx, Player p) {
            double score = 0;
            int maxA = maxAtomsArr[moveIdx];
            int curA = atoms[moveIdx];

            // ── Positional bonus for choosing low-maxAtoms cells ─────────
            score += (5 - maxA) * 2;

            // ── Shield handling ─────────────────────────────────────────────
            if (isShieldArr != null && isShieldArr[moveIdx]) {
                if (shieldOwnerArr[moveIdx] == null) {
                    shieldOwnerArr[moveIdx] = p;
                    return score - 100; // wasted move
                } else if (shieldOwnerArr[moveIdx] != p && shieldOwnerArr[moveIdx] != Player.Dead) {
                    shieldDamageArr[moveIdx]++;
                    if (shieldDamageArr[moveIdx] >= SettingsCell.maxShieldHeath) {
                        shieldOwnerArr[moveIdx] = null;
                        shieldDamageArr[moveIdx] = 0;
                    }
                    return score - 10;
                }
            }

            // ── Place atom ──────────────────────────────────────────────────
            setCellOwner(moveIdx, p);
            atoms[moveIdx] = curA + 1;
            atomMaskArr[moveIdx] |= (1 << p.ordinal());

            int[] explodeQueue = new int[activeCellCount * 4];
            int head = 0, tail = 0;

            if (atoms[moveIdx] >= maxA) {
                explodeQueue[tail++] = moveIdx;
                score += 100; // explosion trigger
            } else if (atoms[moveIdx] == maxA - 1) {
                score += 40;  // near-critical
            }

            score += (5 - maxA) * 2;

            // ── BFS explosion simulation ────────────────────────────────────
            int explosionCount = 0;
            while (head < tail) {
                if (++explosionCount > 600)
                    break;

                int current = explodeQueue[head++];
                Player popPlayer = owners[current];

                if (atoms[current] < maxAtomsArr[current])
                    continue;

                atoms[current] = 0;
                atomMaskArr[current] = 0;
                setCellOwner(current, null);

                for (int adj : explosionTargetsArr[current]) {
                    // Shield absorption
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
                        if (owners[adj] == null) {
                            setCellOwner(adj, popPlayer);
                        }
                        if (atoms[adj] == maxAtomsArr[adj] - 1) {
                            score += 50; // cascade created a new critical cell
                        }
                    } else if (vAtoms == maxAtomsArr[adj] - 1) {
                        atoms[adj]++;
                        if (hasMine) {
                            // popPlayer claims it all
                            if (adjOwner != null && adjOwner != popPlayer && adjOwner != Player.Dead) {
                                score += 50;           // capture bonus
                                score += vAtoms * 10;  // atom-count bonus
                            }
                            atomMaskArr[adj] = (1 << popPlayer.ordinal());
                            setCellOwner(adj, popPlayer);
                        } else {
                            // Neutralising
                            if (adjOwner != null && adjOwner != popPlayer && adjOwner != Player.Dead) {
                                score += 30; // neutralise bonus
                            }
                            atomMaskArr[adj] = (1 << popPlayer.ordinal());
                            setCellOwner(adj, popPlayer);
                        }
                        if (tail >= explodeQueue.length) {
                            int[] newQ = new int[explodeQueue.length * 2];
                            System.arraycopy(explodeQueue, 0, newQ, 0, explodeQueue.length);
                            explodeQueue = newQ;
                        }
                        explodeQueue[tail++] = adj;
                        score += 40; // chain explosion bonus
                    } else {
                        // Hijack already-queued cell
                        atoms[adj]++;
                        atomMaskArr[adj] = (1 << popPlayer.ordinal());
                        setCellOwner(adj, popPlayer);
                    }
                }
            }

            // ── Post-explosion win/loss detection (O(1) via cellCounts) ─────
            boolean botAlive = cellCounts[p.ordinal()] > 0;
            boolean enemyAlive = false;
            for (int i = 0; i < MAX_PLAYERS; i++) {
                if (i != p.ordinal() && i != Player.Dead.ordinal() && cellCounts[i] > 0) {
                    enemyAlive = true;
                    break;
                }
            }

            if (!botAlive) {
                return LOSE_SCORE; // Self-loss detection
            }
            if (!enemyAlive) {
                return WIN_SCORE;  // Win detection
            }

            return score;
        }
    }
}
