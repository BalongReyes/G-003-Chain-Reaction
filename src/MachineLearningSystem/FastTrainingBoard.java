package MachineLearningSystem;

import DataSystem.Data.TrainingPlayer;
import DataSystem.ID.IDDirection;
import MainSystem.Main.Main;
import MainSystem.Object.Cell;
import MainSystem.Object.CellType.CellCannon;
import MainSystem.Object.CellType.CellMirror;
import MainSystem.Object.CellType.CellTeleport;
import MainSystem.Object.CellType.CellBlackHole;
import MainSystem.Object.CellType.CellShield;
import MainSystem.Object.CellType.CellMoveable;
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
    public boolean  hasMoveable;
    public int[][]  mirrorPartnerIndices;
    public int[]    rxArr;
    public int[]    ryArr;
    public int[]    moveableArr;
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
    
    
    // Personality flag removed — the Trainer's reward shaping handles strategy signals.
    // Keeping the field for deserialization compatibility but it is no longer used.
    public boolean aggressivePersonality = false;
    
    public FastTrainingBoard(Main main) {
        hasShields = false;
        hasMoveable = false;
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
        rxArr               = new int[activeCellCount];
        ryArr               = new int[activeCellCount];
        moveableArr         = new int[activeCellCount];

        for (int i = 0; i < activeCellCount; i++) {
            Cell c = indexToCell[i];
            rxArr[i] = c.rx;
            ryArr[i] = c.ry;
            if (c instanceof CellMoveable) {
                moveableArr[i] = ((CellMoveable) c).getMoveable();
                hasMoveable = true;
            }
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

            maxAtomsArr[i] = c.getManagerAtoms().getMaxAtoms();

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

        // Build mirror partner lookup
        mirrorPartnerIndices = new int[activeCellCount][];
        for (int i = 0; i < activeCellCount; i++) {
            Cell c = indexToCell[i];
            if (c instanceof CellMirror) {
                CellMirror cm = (CellMirror) c;
                java.util.List<Cell> partners = cm.getManagerMirror().getMirrorCells();
                java.util.List<Integer> partnerIdx = new java.util.ArrayList<>();
                for (Cell p : partners) {
                    Integer idx = cellToIndex.get(p);
                    if (idx != null) partnerIdx.add(idx);
                }
                mirrorPartnerIndices[i] = new int[partnerIdx.size()];
                for (int j = 0; j < partnerIdx.size(); j++) mirrorPartnerIndices[i][j] = partnerIdx.get(j);
            } else {
                mirrorPartnerIndices[i] = new int[0];
            }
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
        this.activeCellCount     = other.activeCellCount;
        this.isShieldArr         = other.isShieldArr;
        this.hasShields          = other.hasShields;
        this.hasMoveable         = other.hasMoveable;
        this.aggressivePersonality = other.aggressivePersonality;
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

            for (int baseAdj : explosionTargetsArr[current]) {
                int[] mirr = mirrorPartnerIndices[baseAdj];
                int[] targetsToUpdate = new int[1 + mirr.length];
                targetsToUpdate[0] = baseAdj;
                if (mirr.length > 0) System.arraycopy(mirr, 0, targetsToUpdate, 1, mirr.length);

                for (int adj : targetsToUpdate) {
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
                    atomMaskArr[adj] |= (1 << popPlayer.ordinal());
                    if (owners[adj] == null) setCellOwner(adj, popPlayer);
                    if (atoms[adj] == maxAtomsArr[adj] - 1) score += 50;
                } else if (vAtoms == maxAtomsArr[adj] - 1) {
                    atoms[adj]++;
                    if (hasMine) {
                        if (adjOwner != null && adjOwner != popPlayer && adjOwner != TrainingPlayer.Dead) {
                            double captureReward = 100 + vAtoms * 25;
                            // No personality multiplier — let the Trainer shape strategy
                            score += captureReward; 
                        }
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
                    atomMaskArr[adj] |= (1 << popPlayer.ordinal());
                    if (owners[adj] == null) setCellOwner(adj, popPlayer);
                }
                }
            }

            if (hasMoveable && moveableArr[current] > 0) {
                processMoveable(current);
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
