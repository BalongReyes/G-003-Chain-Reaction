package MainSystem.Object.CellType;

import DataSystem.Type.TypeCellPart;
import MainSystem.Object.Cell;
import java.awt.Color;
import java.awt.Graphics2D;

public class CellBlackHole extends Cell {

    public CellBlackHole(double x, double y, int rx, int ry) {
        super(x, y, rx, ry);
        cellPart = TypeCellPart.blackHole;
    }

    @Override
    public boolean supportDiagonal() {
        return true;
    }

    @Override
    public int getFixedMaxAtoms() {
        return 6;
    }

    @Override
    public void renderLayer2(Graphics2D g) {
        if (isCellSpace())
            return;

        // Outer gravitational glow rings
        g.setColor(new Color(50, 20, 80, 25));
        g.fillOval(getX(), getY(), 40, 40);

        g.setColor(new Color(40, 15, 70, 45));
        g.fillOval(getX(4), getY(4), 32, 32);

        g.setColor(new Color(30, 10, 55, 70));
        g.fillOval(getX(7), getY(7), 26, 26);

        g.setColor(new Color(20, 5, 40, 100));
        g.fillOval(getX(10), getY(10), 20, 20);

        // Dark core
        g.setColor(new Color(5, 5, 10));
        g.fillOval(getX(13), getY(13), 14, 14);

        // Accretion ring outlines
        g.setColor(new Color(80, 40, 130, 35));
        g.drawOval(getX(4), getY(4), 32, 32);
        g.setColor(new Color(60, 30, 110, 55));
        g.drawOval(getX(7), getY(7), 26, 26);
        g.setColor(new Color(40, 20, 90, 80));
        g.drawOval(getX(10), getY(10), 20, 20);
    }
}
