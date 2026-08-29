package MainSystem.Object.CellType;

import DataSystem.Data.Player;
import DataSystem.Type.TypeCellPart;
import MainSystem.Methods.MethodsNumber;
import MainSystem.Object.Cell;
import ManagerSystem.Handlers.HandlerObject.HandlerCell;
import ManagerSystem.Handlers.HandlerPlayers;
import ManagerSystem.Manager.ManagerCell.ManagerMirror;
import Settings.SettingsCell;
import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.Image;
import java.util.List;
import javax.swing.ImageIcon;

public class CellMirror extends Cell {

    public ManagerMirror managerMirror;
    private boolean isSyncing = false;
    
    private int animationTickCount1 = 0, animationTickCount2 = 0;
    private int animationTickDelay1 = 50, animationTickDelay2 = 50;
    private int animationTick1 = 0, animationTick2 = 0;
    private boolean animationPhase1 = false, animationPhase2 = false;

    public CellMirror(double x, double y, int rx, int ry) {
        super(x, y, rx, ry);
        cellPart = TypeCellPart.mirror;
        managerMirror = new ManagerMirror(this);
        
        animationTick1 = MethodsNumber.getRandomNumber(0, 40);
        animationTick2 = MethodsNumber.getRandomNumber(0, 40);
    }

    @Override
    public int getFixedMaxAtoms() {
        return 4;
    }

    @Override
    public void initFromMapData(int mapBitTeleport, int mapBitNoEntry, int mapBitMoveable, int mapBitMirror) {
        if(mapBitMirror >= 0) setMirror(mapBitMirror);
    }

    @Override
    public void updateTypeLinks() {
        updateMirror();
    }

    public ManagerMirror getManagerMirror() {
        return managerMirror;
    }

    public void setMirror(int mirrorCellPart) {
        managerMirror.setMirrorCellPart(mirrorCellPart);
    }

    public boolean isMirrorPart(int mirrorCellPart) {
        return getManagerMirror().getMirrorCellPart() == mirrorCellPart;
    }

    public void updateMirror() {
        List<Cell> mirrors = main.handlerCell.getCellMirror(getManagerMirror().getMirrorCellPart());
        if (mirrors != null) {
            for (Cell c : mirrors) {
                if (c != this) {
                    getManagerMirror().addMirrorCell(c);
                }
            }
        }
    }

    @Override
    public void confirmAddAtoms(Player player, boolean explodeAdd) {
        if (isSyncing) {
            super.confirmAddAtoms(player, explodeAdd);
            return;
        }

        isSyncing = true;
        super.confirmAddAtoms(player, explodeAdd);
        for (Cell cellMirror : getManagerMirror().getMirrorCells()) {
            if (cellMirror != null) {
                ((CellMirror) cellMirror).isSyncing = true;
                cellMirror.confirmAddAtoms(player, explodeAdd);
                ((CellMirror) cellMirror).isSyncing = false;
            }
        }
        isSyncing = false;
    }

    @Override
    public void setPop(Player popPlayer) {
        if (this.pop) {
            return;
        }
        super.setPop(popPlayer);
        for (Cell mirrorCell : getManagerMirror().getMirrorCells()) {
            if (mirrorCell != null) {
                mirrorCell.setPop(popPlayer);
            }
        }
    }

    @Override
    protected void tickAnimations() {
        super.tickAnimations();
        
        animationTickCount1++;
        if(animationTickCount1 > animationTickDelay1){
            animationTickCount1 = 0;
            
            if(animationPhase1){
                animationTick1--;
                if(animationTick1 <= 0){
                    animationTick1 = 0;
                    animationPhase1 = false;
                    animationTickDelay1 = MethodsNumber.getRandomNumber(20, 40);
                }
            }else{
                animationTick1++;
                if(animationTick1 >= 80){
                    animationTick1 = 80;
                    animationPhase1 = true;
                    animationTickDelay1 = MethodsNumber.getRandomNumber(20, 40);
                }
            }
        }
        
        animationTickCount2++;
        if(animationTickCount2 > animationTickDelay2){
            animationTickCount2 = 0;
            
            if(animationPhase2){
                animationTick2--;
                if(animationTick2 <= 0){
                    animationTick2 = 0;
                    animationPhase2 = false;
                    animationTickDelay2 = MethodsNumber.getRandomNumber(20, 40);
                }
            }else{
                animationTick2++;
                if(animationTick2 >= 80){
                    animationTick2 = 80;
                    animationPhase2 = true;
                    animationTickDelay2 = MethodsNumber.getRandomNumber(20, 40);
                }
            }
        }
    }

// -----------------------------------------------------------------------------------------------------------
    
    @Override
    protected void setFocused(boolean focus){
        super.setFocused(focus);
        
        for(Cell c : getManagerMirror().getMirrorCells()){
            c.partFocused = focus;
        }
    }
    
// Layer 2 ---------------------------------------------------------------------------------------------------
    
    @Override
    public void renderLayer2(Graphics2D g) {
        super.renderLayer2(g);
        if (isCellSpace()) {
            return;
        }
        drawDesign(g);
    }

    private void drawDesign(Graphics2D g) {
        g.setStroke(new BasicStroke(2.0F));
        
        g.setColor((focused || partFocused) ? Color.white : Color.darkGray);
        if(animationTick1 < 40){
            g.drawLine(getX(animationTick1), getY(), getX(), getY(animationTick1));
        }else{
            g.drawLine(getXW(), getY(animationTick1 - 40), getX(animationTick1 - 40), getYH());
        }
        
        g.setColor((focused || partFocused) ? Color.white : Color.gray);
        if(animationTick2 < 40){
            g.drawLine(getXW(-animationTick2), getY(), getXW(), getY(animationTick2));
        }else{
            g.drawLine(getX(), getY(animationTick2 - 40), getXW(-(animationTick2 - 40)), getYH());
        }
        
        g.setStroke(new BasicStroke(1.0F));
    }
    
// Layer 4 ---------------------------------------------------------------------------------------------------
    
    @Override
    public void renderLayer4(Graphics2D g){
        super.renderLayer4(g);
        if(isCellSpace()) return;
        drawDesignIcon(g);
    }
    
    public Image ImageMirror = new ImageIcon(new javax.swing.ImageIcon(getClass().getResource("/DataSystem/Pictures/Mirror.png")).getImage().getScaledInstance(40, 40, Image.SCALE_SMOOTH)).getImage();
    
    private void drawDesignIcon(Graphics2D g){
        drawImage(g, ImageMirror, SettingsCell.getCellIconAlpha(focused));
    }
    
// Layer 5 ---------------------------------------------------------------------------------------------------
    
    @Override
    public void renderLayer5(Graphics2D g){
        super.renderLayer5(g);
        if(isCellSpace()) return;
    }

// ...........................................................................................................
    
    @Override
    public void drawCellBorderFocused(Graphics2D g){
        super.drawCellBorderFocused(g);
        
        for(Cell c : getManagerMirror().getMirrorCells()){
            if(c.drawBorder != null) continue;
            c.drawBorder = isInvalidMove() ? SettingsCell.invalidColor : main.handlerPlayers.getPlayerColor();
            c.drawCellBorderFocused(g);
        }
    }
    
}
