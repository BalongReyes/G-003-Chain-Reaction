
package MainSystem.Object.CellType;

import DataSystem.ID.IDDirection;
import DataSystem.Type.TypeCellPart;
import static MainSystem.Abstract.AbstractObject.main;
import MainSystem.Object.Cell;
import ManagerSystem.Handlers.HandlerPlayers;
import Settings.SettingsCell;
import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Graphics2D;

public class CellPortal extends Cell{

    public CellPortal(double x, double y, int rx, int ry){
        super(x, y, rx, ry);
        cellPart = TypeCellPart.portal;
    }

// Renderable ================================================================================================
    
// Layer 1 ---------------------------------------------------------------------------------------------------
    
    @Override
    public void renderLayer1(Graphics2D g){
        super.renderLayer1(g);
        if(isCellSpace()) return;
        drawPortalLine(g);
    }  
    
// ...........................................................................................................
    
    private void drawPortalLine(Graphics2D g){
        for(IDDirection d : IDDirection.values()) if(this.getManagerSideCell().haveSide(d)){
            Cell c = this.getManagerSideCell().getSide(d);
            if(!c.isCellPart(TypeCellPart.portal) || d != IDDirection.U && d != IDDirection.L){
                if(!main.isSimulating()){
                    if(main.isCellHideHint()){
                        g.setColor(this.portalLineColor);
                    }else if(this.focused){
                        g.setColor(!this.isInvalidMove() ? main.handlerPlayers.getPlayerColor() : SettingsCell.invalidColor);
                    }else if(c.focused){
                        g.setColor(!c.isInvalidMove() ? main.handlerPlayers.getPlayerColor() : SettingsCell.invalidColor);
                    }else{
                        g.setColor(this.portalLineColor);
                    }
                }else{
                    g.setColor(this.portalLineColor);
                }

                if(this.getManagerSideCell().getDistance(c, d) >= 2){
                    Color baseColor = g.getColor();
                    int cx1 = (int)this.getX() + 20;
                    int cy1 = (int)this.getY() + 20;
                    int cx2 = (int)c.getX() + 20;
                    int cy2 = (int)c.getY() + 20;
                    
                    // 5-Layer intense glow
                    g.setStroke(new BasicStroke(14.0F, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
                    g.setColor(new Color(baseColor.getRed(), baseColor.getGreen(), baseColor.getBlue(), 20));
                    g.drawLine(cx1, cy1, cx2, cy2);
                    
                    g.setStroke(new BasicStroke(9.0F, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
                    g.setColor(new Color(baseColor.getRed(), baseColor.getGreen(), baseColor.getBlue(), 50));
                    g.drawLine(cx1, cy1, cx2, cy2);
                    
                    g.setStroke(new BasicStroke(5.0F, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
                    g.setColor(new Color(baseColor.getRed(), baseColor.getGreen(), baseColor.getBlue(), 120));
                    g.drawLine(cx1, cy1, cx2, cy2);
                    
                    g.setStroke(new BasicStroke(2.5F, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
                    g.setColor(new Color(baseColor.getRed(), baseColor.getGreen(), baseColor.getBlue(), 200));
                    g.drawLine(cx1, cy1, cx2, cy2);
                    
                    g.setStroke(new BasicStroke(1.0F, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
                    g.setColor(Color.WHITE);
                    g.drawLine(cx1, cy1, cx2, cy2);
                    
                    // High-energy Nodes
                    g.setColor(new Color(baseColor.getRed(), baseColor.getGreen(), baseColor.getBlue(), 40));
                    g.fillOval(cx1 - 10, cy1 - 10, 20, 20);
                    g.fillOval(cx2 - 10, cy2 - 10, 20, 20);

                    g.setColor(new Color(baseColor.getRed(), baseColor.getGreen(), baseColor.getBlue(), 120));
                    g.fillOval(cx1 - 6, cy1 - 6, 12, 12);
                    g.fillOval(cx2 - 6, cy2 - 6, 12, 12);

                    g.setColor(new Color(baseColor.getRed(), baseColor.getGreen(), baseColor.getBlue(), 220));
                    g.fillOval(cx1 - 3, cy1 - 3, 6, 6);
                    g.fillOval(cx2 - 3, cy2 - 3, 6, 6);

                    g.setColor(Color.WHITE);
                    g.fillOval(cx1 - 1, cy1 - 1, 2, 2);
                    g.fillOval(cx2 - 1, cy2 - 1, 2, 2);

                    g.setStroke(new BasicStroke(1.0F));
                }
            }
        }
    }
    
}
