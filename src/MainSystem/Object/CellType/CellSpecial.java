
package MainSystem.Object.CellType;

import DataSystem.Type.TypeCellPart;
import MainSystem.Object.Cell;
import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Graphics2D;

public class CellSpecial extends Cell{

    public CellSpecial(double x, double y, int rx, int ry){
        super(x, y, rx, ry);
        cellPart = TypeCellPart.special;
    }

    @Override
    public int getFixedMaxAtoms() {
        return 1;
    }

// Renderable ================================================================================================
    
// Layer 2 ---------------------------------------------------------------------------------------------------

    @Override
    public void renderLayer2(Graphics2D g){
        super.renderLayer2(g);
        if(isCellSpace()) return;
        drawDesign(g);
    }
    
// ...........................................................................................................
    
    private void drawDesign(Graphics2D g){
        g.setColor(Color.gray);
        g.setStroke(new BasicStroke(2.0F));
        // Diamond shape (rotated square)
        int cx = this.getX() + 20;
        int cy = this.getY() + 20;
        g.drawPolygon(new int[]{cx, cx + 8, cx, cx - 8}, new int[]{cy - 8, cy, cy + 8, cy}, 4);
        g.setStroke(new BasicStroke(1.0F));
    }
    
}
