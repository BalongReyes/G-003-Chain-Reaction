
package MainSystem.Object.CellType;

import DataSystem.ID.IDDirection;
import static DataSystem.ID.IDDirection.D;
import static DataSystem.ID.IDDirection.R;
import DataSystem.Type.TypeCellPart;
import static MainSystem.Abstract.AbstractObject.main;
import MainSystem.Object.Cell;
import ManagerSystem.Handlers.HandlerPlayers;
import Settings.SettingsCell;
import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.Stroke;
import java.util.Arrays;

public class CellSpecialPortal extends Cell{

    public CellSpecialPortal(double x, double y, int rx, int ry){
        super(x, y, rx, ry);
        cellPart = TypeCellPart.specialPortal;
    }

    @Override
    public void resetTypeState() {
        resetSpecialPortalUnderground();
    }

// Tickable ==================================================================================================

    private int animationTick1 = 0;
    
    @Override
    protected void tickAnimations(){
        super.tickAnimations();
        if((focused || sideFocused != null) && !main.isCellHideHint()){
            animationTick1++;
            if(animationTick1 > 25){
                animationTick1 = 0;
                if(focused){
                    specialPortalDashPhase[1]--;
                    if(specialPortalDashPhase[1] < 1) specialPortalDashPhase[1] = 21;
                    specialPortalDashPhase[3]--;
                    if(specialPortalDashPhase[3] < 1) specialPortalDashPhase[3] = 21;
                }
                if(sideFocused != null) switch(sideFocused){
                    case D, R -> {
                        if(sideFocused == IDDirection.D){
                            specialPortalDashPhase[1]++;
                            if(specialPortalDashPhase[1] > 21) specialPortalDashPhase[1] = 1;
                        }
                        if(sideFocused == IDDirection.R){
                            specialPortalDashPhase[3]++;
                            if(specialPortalDashPhase[3] > 21) specialPortalDashPhase[3] = 1;
                        }
                    }
                }
            }
        }
    }
    
// Renderable ================================================================================================

// Layer 1 ---------------------------------------------------------------------------------------------------
    
    @Override
    public void renderLayer1(Graphics2D g){
        super.renderLayer1(g);
        if(isCellSpace()) return;
        drawSpecialPortalLine(g);
    }
    
// ...........................................................................................................
    
    private Color portalLineUndergroundColor = new Color(60, 60, 60);
    
    public int[] specialPortalDashPhase = new int[8];
    public boolean[] specialPortalUnderground = new boolean[8];
    
    public void resetSpecialPortalUnderground(){
        Arrays.fill(specialPortalUnderground, false);
    }
    
    private void drawSpecialPortalLine(Graphics2D g){
        if(!isCellPart(TypeCellPart.specialPortal)) return;
        
        for(IDDirection d : IDDirection.values()) if(this.getManagerSideCell().haveSide(d)){
            Cell c = this.getManagerSideCell().getSide(d);
            if((!c.isCellPart(TypeCellPart.specialPortal) || d != IDDirection.U && d != IDDirection.L) && !c.isCellPart(TypeCellPart.portal)){
                
                if(!main.isSimulating() && (this.focused || c.focused) && !main.isCellHideHint()){
                    if(this.focused){
                        g.setColor(!this.isInvalidMove() ? main.handlerPlayers.getPlayerColor() : SettingsCell.invalidColor);
                    }else if(c.focused){
                        g.setColor(!c.isInvalidMove() ? main.handlerPlayers.getPlayerColor() : SettingsCell.invalidColor);
                    }
                }else if(this.specialPortalUnderground[d.index]){
                    g.setColor(this.portalLineUndergroundColor);
                }else{
                    g.setColor(this.portalLineColor);
                }

                if(this.getManagerSideCell().getDistance(c, d) >= 2){
                    Color baseColor = g.getColor();
                    int cx1 = (int)this.getX() + 20;
                    int cy1 = (int)this.getY() + 20;
                    int cx2 = (int)c.getX() + 20;
                    int cy2 = (int)c.getY() + 20;
                    
                    Stroke[] strokes;
                    if(this.specialPortalUnderground[d.index]){
                        strokes = new Stroke[]{
                            new BasicStroke(14.0F, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND, 0.0F, new float[]{12.0f, 9.0f}, specialPortalDashPhase[d.index]),
                            new BasicStroke(9.0F, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND, 0.0F, new float[]{12.0f, 9.0f}, specialPortalDashPhase[d.index]),
                            new BasicStroke(5.0F, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND, 0.0F, new float[]{12.0f, 9.0f}, specialPortalDashPhase[d.index]),
                            new BasicStroke(2.5F, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND, 0.0F, new float[]{12.0f, 9.0f}, specialPortalDashPhase[d.index]),
                            new BasicStroke(1.0F, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND, 0.0F, new float[]{12.0f, 9.0f}, specialPortalDashPhase[d.index])
                        };
                    } else {
                        strokes = new Stroke[]{
                            new BasicStroke(14.0F, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND),
                            new BasicStroke(9.0F, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND),
                            new BasicStroke(5.0F, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND),
                            new BasicStroke(2.5F, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND),
                            new BasicStroke(1.0F, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND)
                        };
                    }

                    g.setStroke(strokes[0]);
                    g.setColor(new Color(baseColor.getRed(), baseColor.getGreen(), baseColor.getBlue(), 20));
                    g.drawLine(cx1, cy1, cx2, cy2);
                    
                    g.setStroke(strokes[1]);
                    g.setColor(new Color(baseColor.getRed(), baseColor.getGreen(), baseColor.getBlue(), 50));
                    g.drawLine(cx1, cy1, cx2, cy2);
                    
                    g.setStroke(strokes[2]);
                    g.setColor(new Color(baseColor.getRed(), baseColor.getGreen(), baseColor.getBlue(), 120));
                    g.drawLine(cx1, cy1, cx2, cy2);
                    
                    g.setStroke(strokes[3]);
                    g.setColor(new Color(baseColor.getRed(), baseColor.getGreen(), baseColor.getBlue(), 200));
                    g.drawLine(cx1, cy1, cx2, cy2);
                    
                    g.setStroke(strokes[4]);
                    g.setColor(Color.WHITE);
                    g.drawLine(cx1, cy1, cx2, cy2);
                    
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
