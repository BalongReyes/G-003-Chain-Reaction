
package MainSystem.Object.CellType;

import DataSystem.ID.IDDirection;
import static DataSystem.ID.IDDirection.D;
import static DataSystem.ID.IDDirection.L;
import static DataSystem.ID.IDDirection.R;
import static DataSystem.ID.IDDirection.U;
import DataSystem.Type.TypeCellPart;
import MainSystem.Object.Cell;
import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Graphics2D;

public class CellNoEntry extends Cell{

    public CellNoEntry(double x, double y, int rx, int ry){
        super(x, y, rx, ry);
        cellPart = TypeCellPart.noEntry;
    }

    @Override
    public void initFromMapData(int mapBitTeleport, int mapBitNoEntry, int mapBitMoveable, int mapBitMirror) {
        if(mapBitNoEntry >= 0) setNoEntry(mapBitNoEntry);
    }

    @Override
    public IDDirection getBlockedDirection() {
        return noEntry;
    }

// ManagerOneWay =============================================================================================
    
    private IDDirection noEntry;

    public void setNoEntry(int mapBitNoEntry){
        this.noEntry = IDDirection.getValue(mapBitNoEntry);
    }

    public IDDirection getNoEntry(){
        return noEntry;
    }
    
// Renderable ================================================================================================
    
// Layer 4 ---------------------------------------------------------------------------------------------------
    
    @Override
    public void renderLayer4(Graphics2D g){
        super.renderLayer4(g);
        if(isCellSpace()) return;
        drawNoEntryDesign(g);
    }
    
// ...........................................................................................................
    
    public void drawNoEntryDesign(Graphics2D g){
        if(this.focused){
            g.setColor(Color.red);
        }else{
            g.setColor(Color.gray);
        }
        switch(noEntry){
            case U -> {
                // Thick gate bar with posts
                g.setStroke(new BasicStroke(3.0F, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
                g.drawLine(getX(10), getY(10), getXW(-10), getY(10));
                g.setStroke(new BasicStroke(2.0F));
                g.drawLine(getX(10), getY(6), getX(10), getY(14));
                g.drawLine(getXW(-10), getY(6), getXW(-10), getY(14));
            }
            case D -> {
                g.setStroke(new BasicStroke(3.0F, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
                g.drawLine(getX(10), getYH(-10), getXW(-10), getYH(-10));
                g.setStroke(new BasicStroke(2.0F));
                g.drawLine(getX(10), getYH(-6), getX(10), getYH(-14));
                g.drawLine(getXW(-10), getYH(-6), getXW(-10), getYH(-14));
            }
            case L -> {
                g.setStroke(new BasicStroke(3.0F, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
                g.drawLine(getX(10), getY(10), getX(10), getYH(-10));
                g.setStroke(new BasicStroke(2.0F));
                g.drawLine(getX(6), getY(10), getX(14), getY(10));
                g.drawLine(getX(6), getYH(-10), getX(14), getYH(-10));
            }
            case R -> {
                g.setStroke(new BasicStroke(3.0F, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
                g.drawLine(getXW(-10), getY(10), getXW(-10), getYH(-10));
                g.setStroke(new BasicStroke(2.0F));
                g.drawLine(getXW(-6), getY(10), getXW(-14), getY(10));
                g.drawLine(getXW(-6), getYH(-10), getXW(-14), getYH(-10));
            }
        }
        g.setStroke(new BasicStroke(1.0F));
    }
    
}
// Cache bust
