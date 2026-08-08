package DataSystem.Maps;

public class Map17 extends AbstractMap {

    public Map17() {
        this.map = new int[][] {
            { 11, 1, 1, 1, 1, 1, 1, 1, 5, 1, 1, 1, 1, 1, 1, 1, 11 },
            { 1, 3, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 3, 1, 1 },
            { 1, 1, 6, 0, 0, 0, 0, 0, 8, 0, 0, 0, 0, 0, 6, 1, 1 },
            { 1, 1, 0, 9, 1, 1, 1, 1, 7, 1, 1, 1, 1, 9, 0, 1, 1 },
            { 1, 1, 0, 1, 4, 1, 1, 1, 1, 1, 1, 1, 4, 1, 0, 1, 1 },
            { 1, 1, 0, 1, 1, 2, 0, 0, 0, 0, 0, 2, 1, 1, 0, 1, 1 },
            { 1, 1, 0, 1, 1, 0, 1, 1, 12, 1, 1, 0, 1, 1, 0, 1, 1 },
            { 1, 1, 0, 1, 1, 0, 1, 10, 1, 10, 1, 0, 1, 1, 0, 1, 1 },
            { 5, 1, 8, 7, 1, 0, 12, 1, 13, 1, 12, 0, 1, 7, 8, 1, 5 },
            { 1, 1, 0, 1, 1, 0, 1, 10, 1, 10, 1, 0, 1, 1, 0, 1, 1 },
            { 1, 1, 0, 1, 1, 0, 1, 1, 12, 1, 1, 0, 1, 1, 0, 1, 1 },
            { 1, 1, 0, 1, 1, 2, 0, 0, 0, 0, 0, 2, 1, 1, 0, 1, 1 },
            { 1, 1, 0, 1, 4, 1, 1, 1, 1, 1, 1, 1, 4, 1, 0, 1, 1 },
            { 1, 1, 0, 9, 1, 1, 1, 1, 7, 1, 1, 1, 1, 9, 0, 1, 1 },
            { 1, 1, 6, 0, 0, 0, 0, 0, 8, 0, 0, 0, 0, 0, 6, 1, 1 },
            { 1, 3, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 3, 1, 1 },
            { 11, 1, 1, 1, 1, 1, 1, 1, 5, 1, 1, 1, 1, 1, 1, 1, 11 }
        };

        this.mirrorCells = new int[17][17];
        this.mirrorCells[7][7] = 1;
        this.mirrorCells[9][9] = 1;
        this.mirrorCells[7][9] = 2;
        this.mirrorCells[9][7] = 2;

        this.teleportCells = new int[17][17];
        this.teleportCells[2][2] = 1;
        this.teleportCells[14][14] = 1;
        this.teleportCells[14][2] = 2;
        this.teleportCells[2][14] = 2;

        this.noEntryCells = new int[17][17];
        // 0=U, 1=D, 2=L, 3=R
        this.noEntryCells[3][8] = 0; // U
        this.noEntryCells[13][8] = 1; // D
        this.noEntryCells[8][3] = 2; // L
        this.noEntryCells[8][13] = 3; // R

        this.moveable = new int[17][17];
        // 1=Vertical
        this.moveable[8][2] = 1;
        this.moveable[8][14] = 1;
        // 2=Horizontal
        this.moveable[2][8] = 2;
        this.moveable[14][8] = 2;

        this.mapSize = new int[] { 17, 17 };
    }
}
