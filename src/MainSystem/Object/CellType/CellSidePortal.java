
package MainSystem.Object.CellType;

import DataSystem.ID.IDDirection;
import static DataSystem.ID.IDDirection.D;
import static DataSystem.ID.IDDirection.L;
import static DataSystem.ID.IDDirection.R;
import static DataSystem.ID.IDDirection.U;
import DataSystem.Type.TypeCellPart;
import MainSystem.Object.Cell;
import java.awt.Graphics2D;
import java.util.Arrays;

public class CellSidePortal extends Cell{

    public CellSidePortal(double x, double y, int rx, int ry){
        super(x, y, rx, ry);
        cellPart = TypeCellPart.sidePortal;
    }

    @Override
    public void resetTypeState() {
        resetHighlightSidePortal();
    }
    
// Renderable ================================================================================================
    
// Layer 2 ---------------------------------------------------------------------------------------------------

    @Override
    public void renderLayer2(Graphics2D g){
        super.renderLayer2(g);
        if(isCellSpace()) return;
        drawSidePortal(g);
    }
    
// ...........................................................................................................
    
    public boolean[] highlightSidePortal = new boolean[8];
    
    public void resetHighlightSidePortal(){
        Arrays.fill(this.highlightSidePortal, false);
    }
    
    private void drawSidePortal(Graphics2D g){
        int bx = this.getX();
        int by = this.getY();
        for(IDDirection d : IDDirection.values()){
            if(!this.highlightSidePortal[d.index]) continue;
            switch(d){
                case U -> {
                    // Two upward chevrons (▴▴)
                    g.fillPolygon(new int[]{bx + 20, bx + 14, bx + 26}, new int[]{by + 4, by + 10, by + 10}, 3);
                    g.fillPolygon(new int[]{bx + 20, bx + 15, bx + 25}, new int[]{by + 0, by + 5, by + 5}, 3);
                }
                case D -> {
                    // Two downward chevrons (▾▾)
                    g.fillPolygon(new int[]{bx + 20, bx + 14, bx + 26}, new int[]{by + 36, by + 30, by + 30}, 3);
                    g.fillPolygon(new int[]{bx + 20, bx + 15, bx + 25}, new int[]{by + 40, by + 35, by + 35}, 3);
                }
                case L -> {
                    // Two leftward chevrons (◂◂)
                    g.fillPolygon(new int[]{bx + 4, bx + 10, bx + 10}, new int[]{by + 20, by + 14, by + 26}, 3);
                    g.fillPolygon(new int[]{bx + 0, bx + 5, bx + 5}, new int[]{by + 20, by + 15, by + 25}, 3);
                }
                case R -> {
                    // Two rightward chevrons (▸▸)
                    g.fillPolygon(new int[]{bx + 36, bx + 30, bx + 30}, new int[]{by + 20, by + 14, by + 26}, 3);
                    g.fillPolygon(new int[]{bx + 40, bx + 35, bx + 35}, new int[]{by + 20, by + 15, by + 25}, 3);
                }
                case UL, UR, DL, DR -> {}
            }
        }
    }

}
