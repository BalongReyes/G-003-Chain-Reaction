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

/**
 * A highly optimized, allocation-free simulation board for Neural Evolution using TrainingPlayer.
 */
public class FastTrainingBoard {
    public Cell[]   indexToCell;
    public int[]    maxAtomsArr;
    public int[][]  explosionTargetsArr;
    public int      activeCellCount;
    public boolean[] isShieldArr;
    public boolean  hasShields;
    private static final int MAX_PLAYERS = TrainingPlayer.values().length;

    public int[]    atoms;
    public TrainingPlayer[] owners;
    public int[]    atomMaskArr;
    public TrainingPlayer[] shieldOwnerArr;
    public int[]    shieldDamageArr;
    public int[]    cellCounts;
    public int[]    simulatedAtomsPlayed;
    public boolean[] isPlayerInGame;
    
    // 2D lookup table to convert physical X,Y coordinate to the internal array index
    public int[][] gridToIndex;
    
    public FastTrainingBoard(Main main) {
        hasShields = false;
        List<Cell> activeCells = new ArrayList<>();
        for (Cell c : main.handlerCell.getArray()) {
            if (!c.isCellSpace()) activeCells.add(c);
        }
        activeCellCount = activeCells.size();
        indexToCell = new Cell[activeCellCount];
        Map<Cell, Integer> cellToIndex = new HashMap<>();
        
        gridToIndex = new int[17][17];
        for (int x = 0; x < 17; x++) {
            for (int y = 0; y < 17; y++) {
                gridToIndex[x][y] = -1;
            }
        }
        
        for (int i = 0; i < activeCellCount; i++) {
            indexToCell[i] = activeCells.get(i);
            cellToIndex.put(indexToCell[i], i);
            Cell c = indexToCell[i];
            if (c.rx >= 0 && c.rx < 17 && c.ry >= 0 && c.ry < 17) {
                gridToIndex[c.rx][c.ry] = i;
            }
        }

        maxAtomsArr         = new int[activeCellCount];
        explosionTargetsArr = new int[activeCellCount][];
        isShieldArr         = new boolean[activeCellCount];
        atoms               = new int[activeCellCount];
        owners              = new TrainingPlayer[activeCellCount];
        atomMaskArr         = new int[activeCellCount];
        shieldOwnerArr      = new TrainingPlayer[activeCellCount];
        shieldDamageArr     = new int[activeCellCount];

        for (int i = 0; i < activeCellCount; i++) {
            Cell c = indexToCell[i];
            atoms[i]  = c.getManagerAtoms().atomsSize();
            // Since we use TrainingPlayer, we map by ordinal if possible, but safe fallback
            int realOrdinal = c.getManagerAtoms().getPlayer() != null ? c.getManagerAtoms().getPlayer().ordinal() : -1;
            owners[i] = realOrdinal >= 0 && realOrdinal < TrainingPlayer.values().length ? TrainingPlayer.values()[realOrdinal] : null;

            int mask = 0;
            for (DataSystem.Data.Player p : c.getManagerAtoms().getDifferentAtoms()) {
                if(p.ordinal() < TrainingPlayer.values().length)
                    mask |= (1 << p.ordinal());
            }
            atomMaskArr[i] = mask;

            if (c instanceof CellBlackHole) maxAtomsArr[i] = 999_999;
            else maxAtomsArr[i] = c.getManagerAtoms().getMaxAtoms();

            if (c instanceof CellShield) {
                isShieldArr[i] = true;
                hasShields = true;
                CellShield cs = (CellShield) c;
                int sOrdinal = cs.getManagerShield().getShield() != null ? cs.getManagerShield().getShield().ordinal() : -1;
                shieldOwnerArr[i]  = sOrdinal >= 0 && sOrdinal < TrainingPlayer.values().length ? TrainingPlayer.values()[sOrdinal] : null;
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
        }

        cellCounts = new int[MAX_PLAYERS];
        for (int i = 0; i < activeCellCount; i++) {
            if (owners[i] != null) cellCounts[owners[i].ordinal()]++;
        }

        isPlayerInGame = new boolean[MAX_PLAYERS];
        simulatedAtomsPlayed = new int[MAX_PLAYERS];
        for (TrainingPlayer p : TrainingPlayer.values()) {
            if (p != TrainingPlayer.Dead && (p.atoms == -1 || p.atoms > 0)) isPlayerInGame[p.ordinal()] = true;
            simulatedAtomsPlayed[p.ordinal()] = p.atoms;
        }
    }

    public FastTrainingBoard(FastTrainingBoard other) {
        this.indexToCell         = other.indexToCell;
        this.maxAtomsArr         = other.maxAtomsArr;
        this.explosionTargetsArr = other.explosionTargetsArr;
        this.activeCellCount     = other.activeCellCount;
        this.isShieldArr         = other.isShieldArr;
        this.hasShields          = other.hasShields;
        this.gridToIndex         = other.gridToIndex;

        this.atoms       = new int[activeCellCount];
        this.owners      = new TrainingPlayer[activeCellCount];
        this.atomMaskArr = new int[activeCellCount];
        System.arraycopy(other.atoms,       0, this.atoms,       0, activeCellCount);
        System.arraycopy(other.owners,      0, this.owners,      0, activeCellCount);
        System.arraycopy(other.atomMaskArr,  0, this.atomMaskArr, 0, activeCellCount);

        if (hasShields) {
            this.shieldOwnerArr  = new TrainingPlayer[activeCellCount];
            this.shieldDamageArr = new int[activeCellCount];
            System.arraycopy(other.shieldOwnerArr,  0, this.shieldOwnerArr,  0, activeCellCount);
            System.arraycopy(other.shieldDamageArr, 0, this.shieldDamageArr, 0, activeCellCount);
        } else {
            this.shieldOwnerArr  = other.shieldOwnerArr;
            this.shieldDamageArr = other.shieldDamageArr;
        }

        this.cellCounts = new int[MAX_PLAYERS];
        System.arraycopy(other.cellCounts, 0, this.cellCounts, 0, MAX_PLAYERS);
        this.isPlayerInGame = new boolean[MAX_PLAYERS];
        System.arraycopy(other.isPlayerInGame, 0, this.isPlayerInGame, 0, MAX_PLAYERS);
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

    public TrainingPlayer getNextPlayer(TrainingPlayer current) {
        int idx = current.ordinal();
        for (int i = 1; i <= MAX_PLAYERS; i++) {
            int nextIdx = (idx + i) % MAX_PLAYERS;
            TrainingPlayer p = TrainingPlayer.values()[nextIdx];
            if (p != TrainingPlayer.Dead && isPlayerInGame[nextIdx]) {
                if (simulatedAtomsPlayed[nextIdx] == -1 || cellCounts[nextIdx] > 0) {
                    return p;
                }
            }
        }
        return current;
    }

    private int countAliveEnemies(TrainingPlayer p) {
        int count = 0;
        for (int i = 0; i < MAX_PLAYERS; i++) {
            if (i != p.ordinal() && i != TrainingPlayer.Dead.ordinal() && isPlayerInGame[i]) {
                if (simulatedAtomsPlayed[i] == -1 || cellCounts[i] > 0) {
                    count++;
                }
            }
        }
        return count;
    }

    public double applyMoveIdx(int moveIdx, TrainingPlayer p) {
        double score = 0;
        int enemiesBefore = countAliveEnemies(p);
        int maxA = maxAtomsArr[moveIdx];
        int curA = atoms[moveIdx];

        if (isShieldArr != null && isShieldArr[moveIdx]) {
            if (shieldOwnerArr[moveIdx] == null) {
                shieldOwnerArr[moveIdx] = p;
                atomMaskArr[moveIdx] = (1 << p.ordinal());
                setCellOwner(moveIdx, p);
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

        if (owners[moveIdx] == TrainingPlayer.Dead) {
            atomMaskArr[moveIdx] = (1 << p.ordinal());
            setCellOwner(moveIdx, p);
            
            if (simulatedAtomsPlayed[p.ordinal()] == -1) simulatedAtomsPlayed[p.ordinal()] = 1;
            else simulatedAtomsPlayed[p.ordinal()]++;
            
            return score + 20; // Small reward for claiming Dead Atoms
        }

        atoms[moveIdx] = curA + 1;
        atomMaskArr[moveIdx] |= (1 << p.ordinal());

        if (owners[moveIdx] == null || owners[moveIdx] == TrainingPlayer.Dead || atoms[moveIdx] >= maxA) {
            setCellOwner(moveIdx, p);
        }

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
            TrainingPlayer popPlayer = owners[current];
            if (atoms[current] < maxAtomsArr[current]) continue;

            atoms[current] = 0;
            atomMaskArr[current] = 0;
            setCellOwner(current, null);

            for (int adj : explosionTargetsArr[current]) {
                if (isShieldArr != null && isShieldArr[adj]) {
                    if (shieldOwnerArr[adj] == null) {
                        shieldOwnerArr[adj] = popPlayer;
                        atomMaskArr[adj] = (1 << popPlayer.ordinal());
                        setCellOwner(adj, popPlayer);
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
                
                // Dead Atom Revival! If the cell is Dead, the explosion instantly claims it.
                // Also, if the cell has a capacity of 1 (corners), it instantly claims it without checking Dead Atom logic.
                if (adjOwner == TrainingPlayer.Dead || maxAtomsArr[adj] == 1) {
                    hasMine = true;
                }

                if (vAtoms < maxAtomsArr[adj] - 1) {
                    atoms[adj]++;
                    atomMaskArr[adj] = (1 << popPlayer.ordinal());
                    setCellOwner(adj, popPlayer);
                    if (atoms[adj] == maxAtomsArr[adj] - 1) score += 50;
                } else if (vAtoms == maxAtomsArr[adj] - 1) {
                    atoms[adj]++;
                    if (hasMine) {
                        if (adjOwner != null && adjOwner != popPlayer && adjOwner != TrainingPlayer.Dead)
                            score += 100 + vAtoms * 25; // Massive reward for capturing enemy atoms!
                        atomMaskArr[adj] = (1 << popPlayer.ordinal());
                        setCellOwner(adj, popPlayer);
                        if (tail >= explodeQueue.length) {
                            int[] newQ = new int[explodeQueue.length * 2];
                            System.arraycopy(explodeQueue, 0, newQ, 0, explodeQueue.length);
                            explodeQueue = newQ;
                        }
                        explodeQueue[tail++] = adj;
                        score += 40;
                    } else {
                        // Dead Atoms Mechanic!
                        atomMaskArr[adj] = (1 << TrainingPlayer.Dead.ordinal());
                        setCellOwner(adj, TrainingPlayer.Dead);
                        // Do NOT add to explodeQueue; the atoms are dead!
                    }
                } else {
                    atoms[adj]++;
                    atomMaskArr[adj] = (1 << popPlayer.ordinal());
                    setCellOwner(adj, popPlayer);
                }
            }
        }

        boolean botAlive = cellCounts[p.ordinal()] > 0;
        int enemiesAfter = countAliveEnemies(p);
        
        if (enemiesBefore > enemiesAfter) {
            score += 2500 * (enemiesBefore - enemiesAfter); // MASSIVE reward for completely eliminating an enemy!
        }

        if (!botAlive) return -1_000_000_000;
        if (enemiesAfter == 0) return 1_000_000_000;

        return score;
    }
}
