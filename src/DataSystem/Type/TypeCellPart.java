package DataSystem.Type;

import MainSystem.Object.Cell;
import MainSystem.Object.CellType.CellCannon;
import MainSystem.Object.CellType.CellCross;
import MainSystem.Object.CellType.CellMirror;
import MainSystem.Object.CellType.CellTeleport;
import MainSystem.Object.CellType.CellMoveable;
import MainSystem.Object.CellType.CellNoEntry;
import MainSystem.Object.CellType.CellNormal;
import MainSystem.Object.CellType.CellPortal;
import MainSystem.Object.CellType.CellSidePortal;
import MainSystem.Object.CellType.CellSpace;
import MainSystem.Object.CellType.CellSpecial;
import MainSystem.Object.CellType.CellSpecialPortal;
import MainSystem.Object.CellType.CellShield;
import MainSystem.Object.CellType.CellBlackHole;

public enum TypeCellPart {

    space(CellSpace::new), // 0
    normal(CellNormal::new), // 1
    portal(CellPortal::new), // 2
    special(CellSpecial::new), // 3
    specialPortal(CellSpecialPortal::new), // 4
    sidePortal(CellSidePortal::new), // 5
    teleport(CellTeleport::new), // 6
    noEntry(CellNoEntry::new), // 7
    moveable(CellMoveable::new), // 8
    shield(CellShield::new), // 9
    mirror(CellMirror::new), // 10
    cannon(CellCannon::new), // 11
    cross(CellCross::new), // 12
    blackHole(CellBlackHole::new); // 13

    // ===========================================================================================================

    @FunctionalInterface
    public interface CellFactory {
        Cell create(double x, double y, int rx, int ry);
    }

    private final CellFactory factory;

    TypeCellPart(CellFactory factory) {
        this.factory = factory;
    }

    // ===========================================================================================================

    public static TypeCellPart getTypeCellPart(int mapbit) {
        for (TypeCellPart tC : values())
            if (tC.ordinal() == mapbit) {
                return tC;
            }
        return space;
    }

    public static Cell createCell(TypeCellPart mapBit, double x, double y, int rx, int ry) {
        return mapBit.factory.create(x, y, rx, ry);
    }

}
