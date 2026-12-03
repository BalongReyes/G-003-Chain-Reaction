package MachineLearningSystem;

import DataSystem.Data.TrainingPlayer;
import MainSystem.Object.Cell;
import Settings.SettingsCell;

import java.util.Arrays;
import java.util.Random;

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

    private static final int MAX_PLAYERS = TrainingPlayer.values().length;

    // Static precomputed Zobrist hashing tables (100% allocation-free)
    private static final long[][] ZOBRIST_ATOMS = new long[1024][6 * MAX_PLAYERS];
    private static final long[] ZOBRIST_PLAYER = new long[MAX_PLAYERS];
    static {
        Random rng = new Random(0xCAFEBABE_DEADBEEFL);
        for (int i = 0; i < 1024; i++) {
            for (int j = 0; j < 6 * MAX_PLAYERS; j++) {
                ZOBRIST_ATOMS[i][j] = rng.nextLong();
            }
        }
        for (int i = 0; i < MAX_PLAYERS; i++) {
            ZOBRIST_PLAYER[i] = rng.nextLong();
        }
    }

    private static final ThreadLocal<int[]> SHARED_EXPLODE_QUEUE = ThreadLocal.withInitial(() -> new int[4096]);

    public static class VirtualBoard {
        int activeCellCount;
        Cell[] indexToCell;
        int[] maxAtomsArr;
        int[][] explosionTargetsArr;
        boolean[] isShieldArr;
        boolean hasShields;
        int[][] mirrorPartnerIndices;
        double[] positionWeights;

        int[] atoms;
        TrainingPlayer[] owners;
        int[] atomMaskArr;
        TrainingPlayer[] shieldOwnerArr;
        int[] shieldDamageArr;
        int[] cellCounts;
        int[] simulatedAtomsPlayed;
        boolean[] isPlayerInGame;

        public VirtualBoard() {}

        public void setupFromFsb(FastTrainingBoard fsb) {
            this.activeCellCount = fsb.activeCellCount;
            this.indexToCell = fsb.indexToCell;
            this.maxAtomsArr = fsb.maxAtomsArr;
            this.explosionTargetsArr = fsb.explosionTargetsArr;
            this.isShieldArr = fsb.isShieldArr;
            this.hasShields = fsb.hasShields;
            this.mirrorPartnerIndices = fsb.mirrorPartnerIndices;

            if (atoms == null || atoms.length < activeCellCount) {
                atoms = new int[activeCellCount];
                owners = new TrainingPlayer[activeCellCount];
                atomMaskArr = new int[activeCellCount];
                shieldOwnerArr = new TrainingPlayer[activeCellCount];
                shieldDamageArr = new int[activeCellCount];
                cellCounts = new int[MAX_PLAYERS];
                simulatedAtomsPlayed = new int[MAX_PLAYERS];
                isPlayerInGame = new boolean[MAX_PLAYERS];
                positionWeights = new double[activeCellCount];
            }

            for (int i = 0; i < activeCellCount; i++) {
                int numTargets = explosionTargetsArr[i].length;
                if (numTargets == 1) positionWeights[i] = 15.0;
                else if (numTargets == 2) positionWeights[i] = 10.0;
                else if (numTargets == 3) positionWeights[i] = 6.0;
                else if (numTargets == 4) positionWeights[i] = 3.0;
                else positionWeights[i] = 2.0;
            }

            copyDynamicFromFsb(fsb);
        }

        public void copyDynamicFromFsb(FastTrainingBoard fsb) {
            System.arraycopy(fsb.atoms, 0, this.atoms, 0, activeCellCount);
            System.arraycopy(fsb.owners, 0, this.owners, 0, activeCellCount);
            System.arraycopy(fsb.atomMaskArr, 0, this.atomMaskArr, 0, activeCellCount);
            if (hasShields) {
                System.arraycopy(fsb.shieldOwnerArr, 0, this.shieldOwnerArr, 0, activeCellCount);
                System.arraycopy(fsb.shieldDamageArr, 0, this.shieldDamageArr, 0, activeCellCount);
            }
            System.arraycopy(fsb.cellCounts, 0, this.cellCounts, 0, MAX_PLAYERS);
            System.arraycopy(fsb.simulatedAtomsPlayed, 0, this.simulatedAtomsPlayed, 0, MAX_PLAYERS);
            System.arraycopy(fsb.isPlayerInGame, 0, this.isPlayerInGame, 0, MAX_PLAYERS);
        }

        public void copyFrom(VirtualBoard other) {
            this.activeCellCount = other.activeCellCount;
            this.indexToCell = other.indexToCell;
            this.maxAtomsArr = other.maxAtomsArr;
            this.explosionTargetsArr = other.explosionTargetsArr;
            this.isShieldArr = other.isShieldArr;
            this.hasShields = other.hasShields;
            this.mirrorPartnerIndices = other.mirrorPartnerIndices;
            this.positionWeights = other.positionWeights;

            if (this.atoms == null || this.atoms.length < activeCellCount) {
                this.atoms = new int[activeCellCount];
                this.owners = new TrainingPlayer[activeCellCount];
                this.atomMaskArr = new int[activeCellCount];
                this.shieldOwnerArr = new TrainingPlayer[activeCellCount];
                this.shieldDamageArr = new int[activeCellCount];
                this.cellCounts = new int[MAX_PLAYERS];
                this.simulatedAtomsPlayed = new int[MAX_PLAYERS];
                this.isPlayerInGame = new boolean[MAX_PLAYERS];
            }

            System.arraycopy(other.atoms, 0, this.atoms, 0, activeCellCount);
            System.arraycopy(other.owners, 0, this.owners, 0, activeCellCount);
            System.arraycopy(other.atomMaskArr, 0, this.atomMaskArr, 0, activeCellCount);
            if (hasShields) {
                System.arraycopy(other.shieldOwnerArr, 0, this.shieldOwnerArr, 0, activeCellCount);
                System.arraycopy(other.shieldDamageArr, 0, this.shieldDamageArr, 0, activeCellCount);
            }
            System.arraycopy(other.cellCounts, 0, this.cellCounts, 0, MAX_PLAYERS);
            System.arraycopy(other.simulatedAtomsPlayed, 0, this.simulatedAtomsPlayed, 0, MAX_PLAYERS);
            System.arraycopy(other.isPlayerInGame, 0, this.isPlayerInGame, 0, MAX_PLAYERS);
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
            long h = ZOBRIST_PLAYER[currentPlayer.ordinal()];
            for (int i = 0; i < activeCellCount; i++) {
                if (owners[i] != null) {
                    int ats = Math.min(atoms[i], 5);
                    h ^= ZOBRIST_ATOMS[i][ats * MAX_PLAYERS + owners[i].ordinal()];
                }
            }
            return h;
        }

        public int getValidMoveIndices(TrainingPlayer p, int[] outMoves) {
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
                    outMoves[count++] = i;
                } else if ((atomMaskArr[i] & (1 << p.ordinal())) != 0 || owners[i] == p) {
                    outMoves[count++] = i;
                }
            }
            return count;
        }

        public double applyMoveIdx(int moveIdx, TrainingPlayer p) {
            if (moveIdx < 0 || moveIdx >= activeCellCount) return LOSE_SCORE;

            int maxA = maxAtomsArr[moveIdx];
            if (maxA <= 0) return LOSE_SCORE;

            if (isShieldArr != null && isShieldArr[moveIdx]) {
                TrainingPlayer sOwner = shieldOwnerArr[moveIdx];
                if (sOwner != null && sOwner != p && sOwner != TrainingPlayer.Dead) return LOSE_SCORE;
            }

            if (simulatedAtomsPlayed[p.ordinal()] == -1) {
                simulatedAtomsPlayed[p.ordinal()] = 0;
            }
            simulatedAtomsPlayed[p.ordinal()]++;

            atoms[moveIdx]++;
            atomMaskArr[moveIdx] |= (1 << p.ordinal());
            setCellOwner(moveIdx, p);

            double score = 0;
            int[] explodeQueue = SHARED_EXPLODE_QUEUE.get();
            int head = 0, tail = 0;

            if (atoms[moveIdx] >= maxA) {
                explodeQueue[tail++] = moveIdx;
                for (int mi : mirrorPartnerIndices[moveIdx]) {
                    if (atoms[mi] >= maxAtomsArr[mi]) {
                        explodeQueue[tail++] = mi;
                    }
                }
                score += 100;
            } else if (atoms[moveIdx] == maxA - 1) {
                score += 40;
            }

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
                            if (adjOwner != null && adjOwner != popPlayer && adjOwner != TrainingPlayer.Dead) {
                                score += 50 + vAtoms * 10;
                            }
                            atomMaskArr[adj] = (1 << popPlayer.ordinal());
                            setCellOwner(adj, popPlayer);
                        } else {
                            if (adjOwner != null && adjOwner != popPlayer && adjOwner != TrainingPlayer.Dead) {
                                score += 30;
                            }
                            atomMaskArr[adj] = (1 << popPlayer.ordinal());
                            setCellOwner(adj, popPlayer);
                        }
                        if (tail < explodeQueue.length) {
                            explodeQueue[tail++] = adj;
                        }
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
    }

    private static class FastSearchContext {
        final VirtualBoard rootBoard = new VirtualBoard();
        final VirtualBoard testBoard = new VirtualBoard();
        final VirtualBoard[] plyBoards = new VirtualBoard[128];

        static final int TT_SIZE = 1 << 15; // 32768 entries
        static final int TT_MASK = TT_SIZE - 1;
        final long[] ttHash = new long[TT_SIZE];
        final double[] ttScore = new double[TT_SIZE];
        final int[] ttDepth = new int[TT_SIZE];
        final byte[] ttFlag = new byte[TT_SIZE];
        final int[] ttBestMove = new int[TT_SIZE];

        final int[] killerMoves = new int[128];
        final int[][] historyTable = new int[MAX_PLAYERS][1024];

        final int[][] plyMoves = new int[128][512];
        final double[][] plyScores = new double[128][512];
        final int[] rootMoves = new int[512];

        int globalBestMove = -1;
        double globalBestScore = -Double.MAX_VALUE;
        int maxDepthReached = 0;
        long startTime;
        long timeLimit;
        boolean stopSearch;

        FastSearchContext() {
            for (int i = 0; i < 128; i++) {
                plyBoards[i] = new VirtualBoard();
            }
        }

        void ensureCapacity(FastTrainingBoard fsb) {
            rootBoard.setupFromFsb(fsb);
            testBoard.setupFromFsb(fsb);
            for (int i = 0; i < 128; i++) {
                plyBoards[i].setupFromFsb(fsb);
            }
        }
    }

    private static final ThreadLocal<FastSearchContext> SEARCH_CONTEXT =
        ThreadLocal.withInitial(FastSearchContext::new);

    public static int calculateBestMoveFastMode(TrainingPlayer botPlayer, MachineLearningSystem.FastTrainingBoard fsb, long timeBudget) {
        FastSearchContext ctx = SEARCH_CONTEXT.get();
        ctx.ensureCapacity(fsb);

        VirtualBoard rootBoard = ctx.rootBoard;
        rootBoard.copyDynamicFromFsb(fsb);

        int moveCount = rootBoard.getValidMoveIndices(botPlayer, ctx.rootMoves);
        if (moveCount == 0) return -1;
        if (moveCount == 1) return ctx.rootMoves[0];

        // Quick 1-ply win check
        for (int i = 0; i < moveCount; i++) {
            int m = ctx.rootMoves[i];
            ctx.testBoard.copyFrom(rootBoard);
            double delta = ctx.testBoard.applyMoveIdx(m, botPlayer);
            if (delta >= WIN_SCORE) return m;
        }

        ctx.startTime = System.currentTimeMillis();
        ctx.timeLimit = timeBudget;
        ctx.stopSearch = false;
        ctx.globalBestMove = -1;
        ctx.globalBestScore = -Double.MAX_VALUE;
        ctx.maxDepthReached = 0;
        Arrays.fill(ctx.killerMoves, -1);

        TrainingPlayer enemyPlayer = TrainingPlayer.GetNextPlayer(botPlayer, false);

        for (int depth = 1; depth <= 64; depth++) {
            if (ctx.stopSearch) break;

            double score = pvs(ctx, rootBoard, botPlayer, enemyPlayer, depth, 0, -Double.MAX_VALUE, Double.MAX_VALUE, 3);
            if (ctx.stopSearch) break;

            long hash = rootBoard.computeHash(botPlayer);
            int ttIndex = (int)(hash & FastSearchContext.TT_MASK);
            if (ctx.ttHash[ttIndex] == hash && ctx.ttBestMove[ttIndex] != -1) {
                ctx.globalBestMove = ctx.ttBestMove[ttIndex];
                ctx.globalBestScore = score;
                ctx.maxDepthReached = depth;
            }
        }

        if (ctx.globalBestMove != -1) {
            return ctx.globalBestMove;
        }
        return ctx.rootMoves[0];
    }

    private static void orderMoves(FastSearchContext ctx, int ply, int moveCount, int ttMove, TrainingPlayer current) {
        int[] moves = ctx.plyMoves[ply];
        double[] scores = ctx.plyScores[ply];
        int killer = (ply < 128) ? ctx.killerMoves[ply] : -1;
        int[] maxAtoms = ctx.rootBoard.maxAtomsArr;

        for (int i = 0; i < moveCount; i++) {
            int m = moves[i];
            if (m == ttMove) {
                scores[i] = 1_000_000_000.0;
            } else if (m == killer) {
                scores[i] = 900_000_000.0;
            } else {
                scores[i] = ctx.historyTable[current.ordinal()][m] + (5 - maxAtoms[m]) * 10.0;
            }
        }

        // In-place insertion sort
        for (int i = 1; i < moveCount; i++) {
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

    private static double pvs(FastSearchContext ctx, VirtualBoard board, TrainingPlayer current, TrainingPlayer opponent, int depth, int ply, double alpha, double beta, int extensionsLeft) {
        if (System.currentTimeMillis() - ctx.startTime >= ctx.timeLimit) {
            ctx.stopSearch = true;
            return 0;
        }
        if (ctx.stopSearch) return 0;

        long hash = board.computeHash(current);
        int ttIndex = (int)(hash & FastSearchContext.TT_MASK);
        int ttMove = -1;

        if (ctx.ttHash[ttIndex] == hash) {
            ttMove = ctx.ttBestMove[ttIndex];
            if (ctx.ttDepth[ttIndex] >= depth) {
                byte flag = ctx.ttFlag[ttIndex];
                double cachedScore = ctx.ttScore[ttIndex];
                if (flag == TT_EXACT) return cachedScore;
                if (flag == TT_LOWER) alpha = Math.max(alpha, cachedScore);
                if (flag == TT_UPPER) beta = Math.min(beta, cachedScore);
                if (alpha >= beta) return cachedScore;
            }
        }

        if (depth <= 0) {
            double eval = evaluate(board, current);
            if (ctx.ttHash[ttIndex] != hash || ctx.ttDepth[ttIndex] < 0) {
                ctx.ttHash[ttIndex] = hash;
                ctx.ttScore[ttIndex] = eval;
                ctx.ttDepth[ttIndex] = 0;
                ctx.ttFlag[ttIndex] = TT_EXACT;
                ctx.ttBestMove[ttIndex] = -1;
            }
            return eval;
        }

        int moveCount = board.getValidMoveIndices(current, ctx.plyMoves[ply]);
        if (moveCount == 0) {
            return LOSE_SCORE + ply;
        }

        orderMoves(ctx, ply, moveCount, ttMove, current);

        double bestScore = -Double.MAX_VALUE;
        int bestMove = -1;
        double originalAlpha = alpha;
        int[] moves = ctx.plyMoves[ply];

        for (int i = 0; i < moveCount; i++) {
            int move = moves[i];
            VirtualBoard next = ctx.plyBoards[ply + 1];
            next.copyFrom(board);
            double delta = next.applyMoveIdx(move, current);

            if (delta >= WIN_SCORE) {
                bestScore = WIN_SCORE - ply;
                bestMove = move;
                break;
            }

            double score;
            if (delta <= LOSE_SCORE) {
                score = LOSE_SCORE + ply;
            } else {
                int nextDepth = depth - 1;
                int nextExt = extensionsLeft;

                if (delta >= 100 && extensionsLeft > 0) {
                    nextDepth = depth;
                    nextExt = extensionsLeft - 1;
                }

                if (i == 0) {
                    score = delta - pvs(ctx, next, opponent, current, nextDepth, ply + 1, -beta, -alpha, nextExt);
                } else {
                    score = delta - pvs(ctx, next, opponent, current, nextDepth, ply + 1, -alpha - 1, -alpha, nextExt);
                    if (score > alpha && score < beta) {
                        score = delta - pvs(ctx, next, opponent, current, nextDepth, ply + 1, -beta, -score, nextExt);
                    }
                }
            }

            if (ctx.stopSearch) return 0;

            if (score > bestScore) {
                bestScore = score;
                bestMove = move;
            }

            if (score > alpha) {
                alpha = score;
            }

            if (alpha >= beta) {
                if (ply < 128) ctx.killerMoves[ply] = move;
                ctx.historyTable[current.ordinal()][move] += depth * depth;
                break;
            }
        }

        if (!ctx.stopSearch) {
            byte flag = TT_EXACT;
            if (bestScore <= originalAlpha) flag = TT_UPPER;
            else if (bestScore >= beta) flag = TT_LOWER;

            ctx.ttHash[ttIndex] = hash;
            ctx.ttScore[ttIndex] = bestScore;
            ctx.ttDepth[ttIndex] = depth;
            ctx.ttFlag[ttIndex] = flag;
            ctx.ttBestMove[ttIndex] = bestMove;
        }

        return bestScore;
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
}
