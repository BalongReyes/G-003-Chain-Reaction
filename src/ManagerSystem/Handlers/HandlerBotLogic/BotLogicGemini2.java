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

public class BotLogicGemini2 {

    public enum Difficulty { EASY, MEDIUM, HARD }
    public static Difficulty currentDifficulty = Difficulty.HARD;
    public static Cell lastBotMove = null;
    public static Player lastBotPlayer = null;

    private static final double WIN_SCORE = 1_000_000_000;
    private static final double LOSE_SCORE = -1_000_000_000;
    
    // MCTS Node
    private static class Node {
        VirtualBoard state;
        Node parent;
        int moveIdx;
        Player playerToMove; // The player who will make a move FROM this state
        Player justMoved;    // The player who made the move leading TO this state
        
        int visits;
        double score; // From perspective of the root bot player
        
        List<Node> children = new ArrayList<>();
        int[] unexpandedMoves;
        int unexpandedCount;

        Node(VirtualBoard state, Node parent, int moveIdx, Player playerToMove, Player justMoved) {
            this.state = state;
            this.parent = parent;
            this.moveIdx = moveIdx;
            this.playerToMove = playerToMove;
            this.justMoved = justMoved;
            this.visits = 0;
            this.score = 0;
            
            int[] allMoves = state.getValidMoveIndices(playerToMove);
            this.unexpandedMoves = allMoves;
            this.unexpandedCount = allMoves.length;
        }
    }

    public static Cell calculateBestMove(Player botPlayer, Main main) {
        long timeBudget;
        switch (currentDifficulty) {
            case EASY: timeBudget = 100; break; // Basically just play a random good move
            case MEDIUM: timeBudget = 600; break;
            case HARD:
            default: timeBudget = 1500; break;
        }
        
        return mctsSearch(botPlayer, main, timeBudget);
    }

    private static Cell mctsSearch(Player botPlayer, Main main, long timeLimitMs) {
        VirtualBoard rootBoard = new VirtualBoard(main);

        // --- 1-Ply Win Shortcut ---
        int[] validMoves = rootBoard.getValidMoveIndices(botPlayer);
        for (int moveIdx : validMoves) {
            VirtualBoard testBoard = new VirtualBoard(rootBoard);
            double delta = testBoard.applyMoveIdx(moveIdx, botPlayer);
            if (delta >= WIN_SCORE) {
                System.out.println("Gemini2 MCTS: 1-Ply forced win found!");
                return rootBoard.indexToCell[moveIdx];
            }
        }
        // --------------------------

        Node root = new Node(rootBoard, null, -1, botPlayer, Player.GetNextPlayer(botPlayer, true));
        
        long startTime = System.currentTimeMillis();
        int simulations = 0;
        
        // If only 1 move, just play it
        if (root.unexpandedCount == 1) {
            return rootBoard.indexToCell[root.unexpandedMoves[0]];
        }
        
        while (System.currentTimeMillis() - startTime < timeLimitMs) {
            Node node = selectAndExpand(root);
            double result = simulate(node, botPlayer);
            backpropagate(node, result);
            simulations++;
        }
        
        // Select best child
        if (root.children.isEmpty()) {
            if (root.unexpandedMoves.length > 0) {
                return rootBoard.indexToCell[root.unexpandedMoves[0]];
            }
            return null;
        }
        
        Node bestChild = null;
        int maxVisits = -1;
        for (Node child : root.children) {
            if (child.visits > maxVisits) {
                maxVisits = child.visits;
                bestChild = child;
            }
        }
        
        if (bestChild != null) {
            return rootBoard.indexToCell[bestChild.moveIdx];
        }
        return null;
    }

    private static Node selectAndExpand(Node node) {
        while (node.unexpandedCount == 0 && !node.children.isEmpty()) {
            node = bestUCTChild(node);
        }
        
        if (node.unexpandedCount > 0) {
            // Expand
            int expandIdx = --node.unexpandedCount;
            int moveIdx = node.unexpandedMoves[expandIdx];
            
            VirtualBoard nextState = new VirtualBoard(node.state);
            double delta = nextState.applyMoveIdx(moveIdx, node.playerToMove);
            
            // Check win/loss
            if (delta >= WIN_SCORE) {
                // If it's a win, just register as a terminal node essentially
            }
            
            Player nextPlayer = nextState.getNextPlayer(node.playerToMove);
            Node child = new Node(nextState, node, moveIdx, nextPlayer, node.playerToMove);
            node.children.add(child);
            return child;
        }
        return node;
    }

    private static final double EXPLORATION_CONSTANT = 0.8;

    private static Node bestUCTChild(Node node) {
        Node best = null;
        double bestVal = -Double.MAX_VALUE;
        
        for (Node child : node.children) {
            if (child.visits == 0) return child; // Should not happen with current logic
            
            double exploit = child.score / child.visits;
            double explore = EXPLORATION_CONSTANT * Math.sqrt(Math.log(node.visits) / child.visits);
            double uctVal = exploit + explore;
            
            if (uctVal > bestVal) {
                bestVal = uctVal;
                best = child;
            }
        }
        return best;
    }

    // Returns a score from the perspective of the root bot player
    private static double simulate(Node node, Player rootPlayer) {
        VirtualBoard current = new VirtualBoard(node.state);
        Player currentPlayer = node.playerToMove;
        
        int maxDepth = 40; // Prevent infinite simulation
        
        for (int depth = 0; depth < maxDepth; depth++) {
            int[] moves = current.getValidMoveIndices(currentPlayer);
            if (moves.length == 0) {
                if (currentPlayer == rootPlayer) return 0.0; // Loss for us
                return 1.0; // Loss for them -> Win for us
            }
            
            // Epsilon-Greedy heuristic rollout
            int moveIdx;
            if (Math.random() < 0.8 && moves.length > 0) {
                moveIdx = moves[0]; // 80% chance to play the best heuristic move
            } else {
                int poolSize = Math.min(moves.length, 3);
                moveIdx = moves[(int)(Math.random() * poolSize)];
            }
            
            double delta = current.applyMoveIdx(moveIdx, currentPlayer);
            if (delta >= WIN_SCORE) {
                if (currentPlayer == rootPlayer) return 1.0;
                return 0.0;
            } else if (delta <= LOSE_SCORE) {
                if (currentPlayer == rootPlayer) return 0.0;
                return 1.0;
            }
            
            currentPlayer = current.getNextPlayer(currentPlayer);
        }
        
        // Evaluate non-terminal states
        return evaluateStatic(current, rootPlayer);
    }
    
    private static double evaluateStatic(VirtualBoard board, Player rootPlayer) {
        double myScore = 0;
        double enemyScore = 0;

        for (int i = 0; i < board.activeCellCount; i++) {
            Player owner = board.owners[i];
            double posVal = board.positionWeights[i];

            if (owner == null || owner == Player.Dead) continue;

            int ats = board.atoms[i];
            int maxA = board.maxAtomsArr[i];
            int distToExplode = maxA - ats;

            if (owner == rootPlayer) {
                myScore += ats * 10.0;
                myScore += posVal * 8.0;

                if (distToExplode <= 1) {
                    myScore += posVal * 45.0; // Threat premium
                    for (int adj : board.explosionTargetsArr[i]) {
                        if (board.owners[adj] == rootPlayer && board.atoms[adj] >= board.maxAtomsArr[adj] - 1) {
                            myScore += 180.0;
                        } else if (board.owners[adj] != null && board.owners[adj] != rootPlayer && board.owners[adj] != Player.Dead) {
                            myScore += 150.0 + (board.atoms[adj] * 40.0);
                        }
                    }
                }
            } else {
                enemyScore += ats * 10.0;
                enemyScore += posVal * 8.0;

                if (distToExplode <= 1) {
                    enemyScore += posVal * 45.0;
                    for (int adj : board.explosionTargetsArr[i]) {
                        if (board.owners[adj] == owner && board.atoms[adj] >= board.maxAtomsArr[adj] - 1) {
                            enemyScore += 180.0;
                        } else if (board.owners[adj] != null && board.owners[adj] != owner && board.owners[adj] != Player.Dead) {
                            enemyScore += 150.0 + (board.atoms[adj] * 40.0);
                        }
                    }
                }
            }
        }
        
        double diff = myScore - enemyScore;
        // Map [-infinity, +infinity] to [0, 1] using sigmoid
        return 1.0 / (1.0 + Math.exp(-diff / 300.0));
    }

    private static void backpropagate(Node node, double result) {
        while (node != null) {
            node.visits++;
            node.score += result;
            node = node.parent;
        }
    }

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
        int[] simulatedAtomsPlayed;
        boolean[] isPlayerInGame;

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
            
            isPlayerInGame = new boolean[MAX_PLAYERS];
            simulatedAtomsPlayed = new int[MAX_PLAYERS];
            for(Player p : Player.values()) {
                if (p != Player.Dead && (p.atoms == -1 || p.atoms > 0)) {
                    isPlayerInGame[p.ordinal()] = true;
                }
                simulatedAtomsPlayed[p.ordinal()] = p.atoms;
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
            
            this.isPlayerInGame = other.isPlayerInGame;
            this.simulatedAtomsPlayed = new int[MAX_PLAYERS];
            System.arraycopy(other.simulatedAtomsPlayed, 0, this.simulatedAtomsPlayed, 0, MAX_PLAYERS);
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

        public Player getNextPlayer(Player current) {
            int index = current.ordinal();
            int count = 0;
            Player dP;
            do {
                count++;
                index++;
                if (index >= MAX_PLAYERS) index = 0;
                dP = Player.values()[index];
                
                if (count > MAX_PLAYERS) return current;
                
                if (dP != Player.Dead && isPlayerInGame[dP.ordinal()]) {
                    if (simulatedAtomsPlayed[dP.ordinal()] == -1 || cellCounts[dP.ordinal()] > 0) {
                        return dP;
                    }
                }
            } while (true);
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
            
            if (simulatedAtomsPlayed[p.ordinal()] == -1) {
                simulatedAtomsPlayed[p.ordinal()] = 1;
            } else {
                simulatedAtomsPlayed[p.ordinal()]++;
            }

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
                if (i != p.ordinal() && i != Player.Dead.ordinal() && isPlayerInGame[i]) {
                    if (simulatedAtomsPlayed[i] == -1 || cellCounts[i] > 0) {
                        enemyAlive = true;
                        break;
                    }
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
