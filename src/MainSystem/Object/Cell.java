
package MainSystem.Object;

import DataSystem.Data.Player;
import DataSystem.Data.Position;
import DataSystem.ID.IDDirection;
import DataSystem.State.StateCell;
import DataSystem.ID.IDObject;
import DataSystem.Interface.Clickable;
import DataSystem.Interface.Renderable;
import DataSystem.Interface.Tickable;
import DataSystem.Type.TypeCellPart;
import MainSystem.Abstract.AbstractObject;
import MainSystem.Methods.MethodsNumber;
import MainSystem.Object.CellType.CellCannon;
import MainSystem.Object.CellType.CellMoveable;
import ManagerSystem.Manager.ManagerCell.ManagerAtoms;
import ManagerSystem.Manager.ManagerCell.ManagerSideCell;
import Settings.SettingsCell;
import java.awt.AlphaComposite;
import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.Image;
import java.awt.Rectangle;
import java.util.ArrayList;
import java.util.Stack;

public class Cell extends AbstractObject implements Tickable, Renderable, Clickable{

    public int rx;
    public int ry;
    
    protected TypeCellPart cellPart = TypeCellPart.space;
    
// Constructor ===============================================================================================

    public Cell(double x, double y, int rx, int ry){
        super(x, y, 40, IDObject.Cell);
        
        this.rx = rx;
        this.ry = ry;
        
        this.managerSideCell = new ManagerSideCell(this);
        this.managerAtoms = new ManagerAtoms(this);
    }

// Main Methods ==============================================================================================
    
    public Position getPosition(){
        return new Position(x, y, rx, ry);
    }
    
    public void setNewPosition(Position dp){
        this.x = dp.x;
        this.y = dp.y;
        this.rx = dp.rx;
        this.ry = dp.ry;
    }
    
    public void setNewX(double nx){
        this.x = nx;
    }
    
    public void setNewY(double ny){
        this.y = ny;
    }
    
    public boolean getExplodeReady(){
        return getManagerAtoms().atomsSize() >= this.getManagerAtoms().getMaxAtoms();
    }
    
// -----------------------------------------------------------------------------------------------------------
    
    public boolean abstractConfirmAddAtoms(Player player, boolean explodeAdd){
        return false;
    }
    
    public void confirmAddAtoms(Player player, boolean explodeAdd){
        
        if(isCellPart(TypeCellPart.shield)){
            if(!abstractConfirmAddAtoms(player, explodeAdd)){
                return;
            }
        }
        
        if(getManagerAtoms().checkAtoms(Player.Dead)){
            getManagerAtoms().replaceAll(player);
            if(!explodeAdd) return;
        }

        if(getManagerAtoms().isMaxAtoms()){
            setPop(player);
        }else switch(getManagerAtoms().getMaxAtoms()){
            case 1 -> {
                getManagerAtoms().add(player);
            }
            case 2 -> {switch(getManagerAtoms().atomsSize()){
                case 0 -> {
                    getManagerAtoms().add(player);
                }
                case 1 -> {
                    if(explodeAdd && !getManagerAtoms().checkAtoms(player)){
                        getManagerAtoms().replaceAllThenAdd(Player.Dead);
                    }else{
                        getManagerAtoms().add(player);
                    }
                }
            }}
            case 3 -> {switch(getManagerAtoms().atomsSize()){
                case 0, 1 -> {
                    getManagerAtoms().add(player);
                }
                case 2 -> {
                    if(explodeAdd){
                        if(getManagerAtoms().checkAtoms(player)){
                            getManagerAtoms().replaceAllThenAdd(player);
                        }else{
                            getManagerAtoms().replaceAllThenAdd(Player.Dead);
                        }
                    }else{
                        if(getManagerAtoms().checkAtoms(player)){
                            getManagerAtoms().replaceAllThenAdd(player);
                        }
                    }
                }
            }}
            case 4 -> {switch(getManagerAtoms().atomsSize()){
                case 0, 1, 2 -> {
                    getManagerAtoms().add(player);
                }
                case 3 -> {
                    if(explodeAdd){
                        if(getManagerAtoms().checkAtoms(player)){
                            getManagerAtoms().replaceAllThenAdd(player);
                        }else{
                            getManagerAtoms().replaceAllThenAdd(Player.Dead);
                        }
                    }else{
                        if(getManagerAtoms().checkAtoms(player)){
                            getManagerAtoms().replaceAllThenAdd(player);
                        }
                    }
                }
            }}
            default -> {
                if(getManagerAtoms().atomsSize() < getManagerAtoms().getMaxAtoms() - 1){
                    getManagerAtoms().add(player);
                }else if(getManagerAtoms().atomsSize() == getManagerAtoms().getMaxAtoms() - 1){
                    if(explodeAdd){
                        if(getManagerAtoms().checkAtoms(player)){
                            getManagerAtoms().replaceAllThenAdd(player);
                        }else{
                            getManagerAtoms().replaceAllThenAdd(Player.Dead);
                        }
                    }else{
                        if(getManagerAtoms().checkAtoms(player)){
                            getManagerAtoms().replaceAllThenAdd(player);
                        }
                    }
                }
            }
        }
    }
    
// ...........................................................................................................
    
    public boolean abstractValidateClickAddAtom(Player player){
        return true;
    }
    
    public boolean validateClickAddAtom(Player player){
        boolean valid = false;
        
        if(getManagerAtoms().isEmptyOrDead()){
            valid = true;
        }else{
            if(getManagerAtoms().atomsSize() >= getManagerAtoms().getMaxAtoms()){
                if(getManagerAtoms().checkAtoms(player)){
                    valid = true;
                }
            }else{
                switch(getManagerAtoms().getMaxAtoms()){
                    case 1, 2 -> {
                        valid = true;
                    }
                    case 3 -> {
                        switch(getManagerAtoms().getDifferentAtoms().length){
                            case 0 -> {
                                valid = true;
                            }
                            case 1 -> {
                                if(getManagerAtoms().atomsSize() == 2){
                                    if(getManagerAtoms().checkAtoms(player)){
                                        valid = true;
                                    }
                                }else{
                                    valid = true;
                                }
                            }
                            case 2 -> {
                                if(getManagerAtoms().checkAtoms(player)){
                                    valid = true;
                                }
                            }
                        }
                    }
                    case 4 -> {
                        switch(getManagerAtoms().getDifferentAtoms().length){
                            case 0, 1 -> {
                                valid = true;
                            }
                            case 2 -> {
                                if(getManagerAtoms().atomsSize() == 3){
                                    if(getManagerAtoms().checkAtoms(player)){
                                        valid = true;
                                    }
                                }else{
                                    valid = true;
                                }
                            }
                            case 3 -> {
                                if(getManagerAtoms().checkAtoms(player)){
                                    valid = true;
                                }
                            }
                        }
                    }
                    default -> {
                        valid = true;
                    }
                }
            }
        }
        
        if(valid && isCellPart(TypeCellPart.shield)){
            if(!abstractValidateClickAddAtom(player)){
                valid = false;
            }
        }
        
        return valid;
    }
    
// TypeCell --------------------------------------------------------------------------------------------------
    
    public TypeCellPart getCellPart(){
        return this.cellPart;
    }

    public boolean isCellPart(TypeCellPart cellPart){
        return this.cellPart == cellPart;
    }

    public boolean isCellSpace(){
        return this.cellPart == TypeCellPart.space;
    }
    
    public boolean supportDiagonal() {
        return false;
    }
    
// Modular Hooks ---------------------------------------------------------------------------------------------
    
    /**
     * Returns the fixed max atoms for this cell type, or -1 to use the
     * default neighbor-count-based calculation.
     * Subclasses with fixed capacity override this.
     */
    public int getFixedMaxAtoms() {
        return -1;
    }
    
    /**
     * Called after construction to initialize type-specific data from map data arrays.
     * Subclasses override this instead of requiring casts in Main.java.
     */
    public void initFromMapData(int mapBitTeleport, int mapBitNoEntry, int mapBitMoveable, int mapBitMirror) {
        // Default: no-op. Subclasses override as needed.
    }
    
    /**
     * Called during updateCells() to reset type-specific visual state.
     * Override in subclasses like CellSpecialPortal, CellSidePortal.
     */
    public void resetTypeState() {
        // Default: no-op
    }
    
    /**
     * Called during updateCells() to establish type-specific neighbor links
     * (teleports, mirrors, etc.). Called after all standard side-cell adjacency is computed.
     */
    public void updateTypeLinks() {
        // Default: no-op
    }
    
    /**
     * Returns the blocked direction for this cell (e.g., NoEntry direction),
     * or null if no direction is blocked.
     */
    public IDDirection getBlockedDirection() {
        return null;
    }
    
// ManagerAtoms ----------------------------------------------------------------------------------------------
    
    private ManagerAtoms managerAtoms;
    
    public ManagerAtoms getManagerAtoms(){
        return managerAtoms;
    }
    
    public void updateMaxAtoms(){
        managerAtoms.updateMaxAtoms(cellPart, managerSideCell);
    }
    
// ManagerSideCell -------------------------------------------------------------------------------------------
    
    private ManagerSideCell managerSideCell;
    
    public ManagerSideCell getManagerSideCell(){
        return this.managerSideCell;
    }
    
    public void resetManagerSideCell(){
        managerSideCell.reset();
    }
    
// Add Atoms -------------------------------------------------------------------------------------------------
    
    private boolean simulateAdd = false;

    public void setSimulateAdd(boolean simulateAdd){
        this.simulateAdd = simulateAdd;
    }

    public boolean isSimulateAdd(){
        return simulateAdd;
    }
    
// Pop -------------------------------------------------------------------------------------------------------
    
    public boolean pop = false;
    public Player popPlayer = null;
    
    public void setPop(Player popPlayer){
        this.popPlayer = popPlayer;
        this.pop = true;
        ParticleSystem.spawnExplosion(getX(), getY(), popPlayer.color, 25);
    }

    private boolean simulatePop = false;
    
    public void setSimulatePop(){
        this.simulatePop = true;
    }
    
    public boolean isSimulatingPop(){
        return simulatePop;
    }
    
// Future move -----------------------------------------------------------------------------------------------
    
    public boolean futureMove = false;
    public boolean futureMoveReady = false;
    public boolean reservedForMove = false;
    
    public boolean processFutureMove(){
        boolean repeat = false;
        if(futureMove){
            ((CellMoveable)this).moveCell(false);
            futureMove = false;
        }
        return repeat;
    }
    
    public void processFutureMoveReady(){
        if(futureMoveReady){
            futureMove = true;
            futureMoveReady = false;
        }
    }
    
// Future atoms ----------------------------------------------------------------------------------------------
    
    public ArrayList<Player> futureAtoms = new ArrayList<>();
    
    public boolean hasFutureAtoms(){
        return !futureAtoms.isEmpty();
    }
    
    public void addFutureAtoms(Player player){
        this.futureAtoms.add(player);
    }

    public void processFutureAtoms(){
        for(Player a : futureAtoms.toArray(Player[]::new)){
            if(isCellPart(TypeCellPart.moveable)){
                if(getExplodeReady()){
                    futureMoveReady = true;
                }
            }
            confirmAddAtoms(a, true);
            if(this.pop){
                getManagerAtoms().replaceAll(a);
            }
        }

        this.futureAtoms.clear();
    }
    
// -----------------------------------------------------------------------------------------------------------
    
    public boolean isInvalidMove(){
        return !validateClickAddAtom(main.handlerPlayers.getPlayer());
    }
    
// Abstract Methods ==========================================================================================
    
    @Override
    public void reset(){
        this.getManagerSideCell().reset();
        this.getManagerAtoms().reset();
        this.futureAtoms.clear();
        this.resetFocused();
    }

// State ========================================================================== <editor-fold desc="State">
    
    public Stack<StateCell> stateCellStack = new Stack<>();
    
    public void resetState(){
        stateCellStack.clear();
    }
    
    protected Position lastPosition = null;
    
    public void saveState(){
        this.stateCellStack.add(new StateCell(getManagerAtoms().getArray(), getPosition()));
        if(this.stateCellStack.size() > main.undoLimit){
            this.stateCellStack.remove(0);
        }
    }

    public void undoState(){
        if(stateCellStack.empty()) return;
        StateCell sC = (StateCell) this.stateCellStack.pop();
        this.getManagerAtoms().setStateCell(sC);
        if(isCellPart(TypeCellPart.moveable)){
            ((CellMoveable)this).undoStateMove(sC);
        }
    }
    
// </editor-fold>
    
// Clickable ================================================================== <editor-fold desc="Clickable">
    
    public static Cell cellLeftPressed = null;
    
    @Override
    public void clickLeftPressed(){
        if(isCellSpace() || main.handlerTick.pause || main.handlerClick.leftPressed || main.isSimulating() || main.handlerPlayers.getPlayer().isBot) return;
        
        if(validateClickAddAtom(main.handlerPlayers.getPlayer())){
            cellLeftPressed = this;
            main.handlerClick.leftPressed = true;
        }
    }

    @Override
    public void clickLeftReleased(){
        if(cellLeftPressed == null) return;
        
        if(cellLeftPressed == this){
            clickLeftConfirmed();
        }else{
            if(!isCellSpace() && cellLeftPressed.isCellPart(TypeCellPart.cannon)){
                ((CellCannon)cellLeftPressed).confirmCannonTarget(this);
            }
        }
    }
    
    public void clickLeftConfirmed(){
        main.saveState();
        confirmAddAtoms(main.handlerPlayers.getPlayer(), false);
        if(isCellPart(TypeCellPart.moveable) && pop){
            ((CellMoveable)this).futureMove = true;
        }
        main.handlerPlayers.nextPlayer();
    }
    
// -----------------------------------------------------------------------------------------------------------
    
    public static Cell cellRightPressed = null;

    @Override
    public void clickRightPressed(){
        if(isCellSpace() || main.handlerTick.pause || main.handlerClick.rightPressed || main.isSimulating() || main.handlerPlayers.getPlayer().isBot) return;
        
        if(validateClickAddAtom(main.handlerPlayers.getPlayer())){
            cellRightPressed = this;
            main.handlerClick.rightPressed = true;
        }
    }

    @Override
    public void clickRightReleased(){
        if(cellRightPressed == null) return;
        if(cellRightPressed == this) clickRightConfirmed();
    }
    
    public void clickRightConfirmed(){
    }

// -----------------------------------------------------------------------------------------------------------
    
    @Override
    public Rectangle getClickableBounds(){
        int boundX = this.getX() - (int) Math.floor((double) (main.gapSize / 2));
        int boundY = this.getY() - (int) Math.floor((double) (main.gapSize / 2));
        return new Rectangle(boundX, boundY, 40 + main.gapSize, 40 + main.gapSize);
    }
    
// -----------------------------------------------------------------------------------------------------------

    @Override
    public void clickMiddlePressed(){
        getManagerAtoms().add(Player.Dead);
    }

// </editor-fold>
    
// Tickable ==================================================================== <editor-fold desc="Tickable">
    
    @Override
    public void tick(){
        tickCheckFocus();
        if(isCellSpace()) return;
        
        tickAnimations();
        
        if(getManagerAtoms().getMaxAtoms() != 0){
            
            tickAngle();
            tickExplode();

            if(pop && simulatePop){
                explodeAnimation = 1.0D;
                explodeTick = main.explodeBuffer;
                explodeColor = popPlayer.color;
                explodeAngle = this.angle;
                
                tickPopReady();
                
                pop = false;
                popPlayer = null;
                getManagerAtoms().reset();
            }
        }
    }
   
// -----------------------------------------------------------------------------------------------------------
    
    private int tickAdd = 0;
    
    protected void tickAnimations(){
        if(simulateAdd){
            if(getManagerAtoms().atomsSize() == 1){
                simulateAdd = false;
                atomsDistance = 8;
            }else{
                tickAdd++;
                if(tickAdd > 25){
                    tickAdd = 0;
                    atomsDistance++;
                    if(atomsDistance >= 8){
                        simulateAdd = false;
                    }
                }
            }
        }
    }
    
// -----------------------------------------------------------------------------------------------------------
    
    public void tickPopReady(){
        for(IDDirection d : IDDirection.values()){
            Cell c = getManagerSideCell().getSide(d);
            if(c != null){
                c.addFutureAtoms(popPlayer);
            }
        }
    }
    
// -----------------------------------------------------------------------------------------------------------
    
    public void tickTurn(){
    }
    
// -----------------------------------------------------------------------------------------------------------
    
    private int explodeTick = 0;
    public double explodeAnimation = 0.0;
    public Color explodeColor;
    protected double explodeAngle = 0.0D;
    
    private void tickExplode(){
        if(explodeTick > 0){
            explodeTick--;
            explodeAnimation = (double) this.explodeTick / (double) main.explodeBuffer;
            if(this.explodeTick <= 0){
                explodeTick = 0;
                explodeAnimation = 0.0D;
                simulatePop = false;
            }
        }
    }
    
// -----------------------------------------------------------------------------------------------------------
    
    public boolean focused = false;
    public boolean partFocused = false;
    public boolean cellHideHint = false;
    
    public IDDirection sideFocused = null;
    public Cell sideFocusedCell = null;
    
    public void resetFocused(){
        focused = false;
        cellHideHint = false;
        sideFocused = null;
        
        highlightXcoord = false;
        highlightYcoord = false;
    }
    
    private void tickCheckFocus(){
        if(main.handlerTick.cursorLocation != null && getClickableBounds().contains(main.handlerTick.cursorLocation)){
            if(!cellHideHint && cellLeftPressed != null){
                if(cellLeftPressed != this && switch(cellLeftPressed.getCellPart()){
                    case cannon, moveable -> true;
                    default -> false;
                }){
                    setCellHideHint(true);
                }
            }else if(cellHideHint && cellLeftPressed == null){
                setCellHideHint(false);
            }
            if(!focused && !isCellSpace()){
                setFocused(true);
            }
        }else{
            if(focused){
                setFocused(false);
            }
            if(cellHideHint){
                setCellHideHint(false);
            }
        }
    }
    
    protected void setCellHideHint(boolean cellHideHint){
        this.cellHideHint = cellHideHint;
    }
    
    protected void setFocused(boolean focus){
        focused = focus;
        
        if(!focus){
            for(Cell c : managerSideCell.getArray()) if(c != null) c.sideFocused = null;
            highlightXcoord = false;
            highlightYcoord = false;
        }else{
            for(IDDirection d : IDDirection.values()) if(managerSideCell.haveSide(d)){
                Cell c = managerSideCell.getSide(d);
                if(c != null){
                    c.sideFocused = d.getInverted();
                    c.sideFocusedCell = this;
                }
            }
            highlightXcoord = true;
            highlightYcoord = true;
        }
    }
    
// -----------------------------------------------------------------------------------------------------------
    
    private double angle = (double)MethodsNumber.getRandomNumber(0, 359);
    
    private void tickAngle(){
        if(this.focused && this.getManagerAtoms().checkAtoms(main.handlerPlayers.getPlayer())){
            angle += (getExplodeReady() && !simulateAdd) ? 1.2 : 0.05;
        }else{
            angle += getExplodeReady() ? 0.4 : 0.05;
        }
        if(angle >= 360.0){
            angle = 0.0;
        }
    }
    
// </editor-fold>
    
// Renderable ================================================================ <editor-fold desc="Renderable">
    
    private Color coordinateDefaultColor = new Color(50, 50, 50);
    
    public Color portalLineColor = new Color(100, 100, 100);
    
    @Override
    public boolean isRenderReady(){
        if(isCellSpace()) return drawXcoord || drawYcoord;
        return this.getManagerSideCell() != null;
    }

// Layer 1 ---------------------------------------------------------------------------------------------------
    
    @Override
    public void renderLayer1(Graphics2D g){
        if(isCellSpace()) return;
    }

// Layer 2 ---------------------------------------------------------------------------------------------------
    
    @Override
    public void renderLayer2(Graphics2D g){
        drawCoordinate(g);
        if(isCellSpace()) return;
        drawPortalDesign(g);
        drawCellBackground(g);
        drawDesign(g);
    }
    

    
    protected void drawBotMoveIndicator(Graphics2D g) {
        if (main.handlerPlayers.lastBotMove == this && main.handlerPlayers.lastBotPlayer != null && !main.isSimulating()) {
            g.setColor(main.handlerPlayers.lastBotPlayer.color);
            g.setStroke(new java.awt.BasicStroke(2.0F, java.awt.BasicStroke.CAP_BUTT, java.awt.BasicStroke.JOIN_BEVEL, 0, new float[]{4}, 0));
            this.gDrawRect(g, 1, 1, -2, -2);
            g.setStroke(new java.awt.BasicStroke(1.0F));
        }
    }

// ...........................................................................................................
    
    public boolean drawXcoord = false;
    public boolean drawYcoord = false;
    
    public boolean highlightXcoord = false;
    public boolean highlightYcoord = false;
    
    private void drawCoordinate(Graphics2D g){
        if(this.drawXcoord){
            boolean draw = false;
            for(Cell c : main.handlerCell.getArray()) if(c.rx == rx && c.highlightXcoord){
                draw = true;
                break;
            }
            
            if (draw) {
                g.setColor(Color.white);
            } else if (main.handlerPlayers.lastBotMove != null && main.handlerPlayers.lastBotMove.rx == this.rx && !main.isSimulating() && main.handlerPlayers.lastBotPlayer != null) {
                g.setColor(main.handlerPlayers.lastBotPlayer.color);
            } else {
                g.setColor(this.coordinateDefaultColor);
            }
            
            g.drawString(String.valueOf(this.rx + 1), this.getX() + 15, this.getY() - this.ry * main.totalSize - 20);
        }
        if(this.drawYcoord){
            boolean draw = false;
            for(Cell c : main.handlerCell.getArray()) if(c.ry == ry && c.highlightYcoord){
                draw = true;
                break;
            }
            
            if (draw) {
                g.setColor(Color.white);
            } else if (main.handlerPlayers.lastBotMove != null && main.handlerPlayers.lastBotMove.ry == this.ry && !main.isSimulating() && main.handlerPlayers.lastBotPlayer != null) {
                g.setColor(main.handlerPlayers.lastBotPlayer.color);
            } else {
                g.setColor(this.coordinateDefaultColor);
            }
            
            g.drawString(String.valueOf(this.ry + 1), this.getX() + (SettingsCell.xCell - this.rx) * main.totalSize + 10, this.getY() + 23);
        }
    }
    
// ...........................................................................................................
    
    private void drawPortalDesign(Graphics2D g){
        g.setColor(SettingsCell.cellBoxColor);
        for(IDDirection d : IDDirection.values()){
            Cell c = this.getManagerSideCell().getSide(d);
            if(c == null) continue;
            
            if(switch(c.getCellPart()){
                case portal, specialPortal, sidePortal -> true;
                default -> false;
            } || switch(getCellPart()){
                case portal, specialPortal, sidePortal -> true;
                default -> false;
            }){
                drawPortalDesignColor(g, d);
                switch(d){
                    case U -> {
                        if(this.ry == 0 || this.ry - c.ry >= 2) this.gFillRect(g, 13, -4, -25, -36);
                    }
                    case D -> {
                        if(this.ry == main.map.mapSize[1] - 1 || c.ry - this.ry >= 2) this.gFillRect(g, 13, 40, -25, -36);
                    }
                    case L -> {
                        if(this.rx == 0 || this.rx - c.rx >= 2) this.gFillRect(g, -4, 13, -36, -25);
                    }
                    case R -> {
                        if(this.rx == main.map.mapSize[0] - 1 || c.rx - this.rx >= 2) this.gFillRect(g, 40, 13, -36, -25);
                    }
                }
            }
        }
    }
    
    private void drawPortalDesignColor(Graphics2D g, IDDirection d){
        g.setColor(SettingsCell.cellBoxColor);
        if(!main.isSimulating() && !main.isCellHideHint()){
            if(focused){
                g.setColor(isInvalidMove() ? SettingsCell.invalidColor : main.handlerPlayers.getPlayerColor());
            }else if(sideFocused == d && sideFocusedCell != null){
                g.setColor(sideFocusedCell.isInvalidMove() ? SettingsCell.invalidColor : main.handlerPlayers.getPlayerColor());
            }
        }
    }
    
// ...........................................................................................................
    
    private void drawCellBackground(Graphics2D g){
        if(main.handlerPlayers.currentPlayer.hintEnabled){
            gFillRect(g, isInvalidMove() ? SettingsCell.cellBackgroundInvalid : SettingsCell.cellBackgroundValid, 0, 0, 0, 0);
        }else{
            gFillRect(g, SettingsCell.cellBackgroundValid, 0, 0, 0, 0);
        }
    }
    
// ...........................................................................................................
    
    private void drawDesign(Graphics2D g){
        g.setColor(Color.lightGray);
        switch(getManagerSideCell().countSide()){
            case 1 -> {
                if(this.getManagerSideCell().haveU()){
                    drawDetailLine(g, IDDirection.D, IDDirection.L);
                    drawDetailLine(g, IDDirection.D, IDDirection.R);
                }else if(this.getManagerSideCell().haveD()){
                    drawDetailLine(g, IDDirection.U, IDDirection.L);
                    drawDetailLine(g, IDDirection.U, IDDirection.R);
                }else if(this.getManagerSideCell().haveL()){
                    drawDetailLine(g, IDDirection.U, IDDirection.R);
                    drawDetailLine(g, IDDirection.D, IDDirection.R);
                }else if(this.getManagerSideCell().haveR()){
                    drawDetailLine(g, IDDirection.U, IDDirection.L);
                    drawDetailLine(g, IDDirection.D, IDDirection.L);
                }
            }
            case 2 -> {
                if(this.getManagerSideCell().haveH()){
                    drawDetailLine(g, IDDirection.U);
                    drawDetailLine(g, IDDirection.D);
                }else if(this.getManagerSideCell().haveV()){
                    drawDetailLine(g, IDDirection.L);
                    drawDetailLine(g, IDDirection.R);
                }else if(this.getManagerSideCell().haveU()){
                    if(this.getManagerSideCell().haveL()){
                        drawDetailLine(g, IDDirection.D, IDDirection.R);
                    }else if(this.getManagerSideCell().haveR()){
                        drawDetailLine(g, IDDirection.D, IDDirection.L);
                    }
                }else if(this.getManagerSideCell().haveD()){
                    if(this.getManagerSideCell().haveL()){
                        drawDetailLine(g, IDDirection.U, IDDirection.R);
                    }else if(this.getManagerSideCell().haveR()){
                        drawDetailLine(g, IDDirection.U, IDDirection.L);
                    }
                }
            }
            case 3 -> {
                if(!this.getManagerSideCell().haveU()){
                    drawDetailLine(g, IDDirection.U);
                }else if(!this.getManagerSideCell().haveD()){
                    drawDetailLine(g, IDDirection.D);
                }else if(!this.getManagerSideCell().haveL()){
                    drawDetailLine(g, IDDirection.L);
                }else if(!this.getManagerSideCell().haveR()){
                    drawDetailLine(g, IDDirection.R);
                }
            }
        }
    }
    
    private void drawDetailLine(Graphics2D g, IDDirection d1){
        drawDetailLine(g, d1, null);
    }
    
    private void drawDetailLine(Graphics2D g, IDDirection d1, IDDirection d2){
        switch(d1){
            case U -> { 
                if(d2 != null) switch(d2){
                    case L -> {
                        g.drawLine(getX(6), getY(6), getX(6), getY(13));
                        g.drawLine(getX(6), getY(6), getX(13), getY(6));
                    }
                    case R -> {
                        g.drawLine(getXW(-6), getY(6), getXW(-6), getY(13));
                        g.drawLine(getXW(-6), getY(6), getXW(-13), getY(6));
                    }
                }else{
                    g.drawLine(getX(15), getY(6), getXW(-15), getY(6));
                }
            }
            case D -> {
                if(d2 != null) switch(d2){
                    case L -> {
                        g.drawLine(getX(6), getYH(-6), getX(6), getYH(-13));
                        g.drawLine(getX(6), getYH(-6), getX(13), getYH(-6));
                    }
                    case R -> {
                        g.drawLine(getXW(-6), getYH(-6), getXW(-6), getYH(-13));
                        g.drawLine(getXW(-6), getYH(-6), getXW(-13), getYH(-6));
                    }
                }else{
                    g.drawLine(getX(15), getYH(-6), getXW(-15), getYH(-6));
                }
            }
            case L -> {
                g.drawLine(getX(6), getY(15), getX(6), getYH(-15));
            }
            case R -> {
                g.drawLine(getXW(-6), getY(15), getXW(-6), getYH(-15));
            }
        }
    }
    
// Layer 3 ---------------------------------------------------------------------------------------------------
    
    @Override
    public void renderLayer3(Graphics2D g){
        if(isCellSpace()) return;
        drawCellBorder(g);
    }
    
// ...........................................................................................................
    
    public Color drawBorder = null;
    
    private void drawCellBorder(Graphics2D g){
        
        if(!main.isSimulating()){
            if(focused){
                if(cellLeftPressed == null || (cellLeftPressed != null && cellLeftPressed == this) || (cellLeftPressed != null && !cellLeftPressed.isCellPart(TypeCellPart.cannon))){
                    drawCellBorderFocused(g);
                    drawBorder = isInvalidMove() ? SettingsCell.invalidColor : main.handlerPlayers.getPlayerColor();
                }else{
                    if(this.isCellPart(TypeCellPart.cannon)){
                        drawBorder = main.handlerPlayers.getPlayerColor();
                    }else{
                        drawBorder = SettingsCell.invalidColor;
                    }
                }
            }else if(main.isCellHideHint()){
                boolean confirmCellHideHint = true;
                if(cellLeftPressed != null){
                    if(cellLeftPressed.isCellPart(TypeCellPart.cannon) && isCellPart(TypeCellPart.cannon)){
                        confirmCellHideHint = false;
                    }
                }
                if(confirmCellHideHint){
                    drawBorder = Color.darkGray;
                }
            }
        }

        if(drawBorder != null){
            g.setColor(drawBorder);
        }else{
            g.setColor(SettingsCell.cellBoxColor);
        }
        g.setStroke(new BasicStroke(2.0F));
        gDrawRect(g, 0, 0, 0, 0);
        g.setStroke(new BasicStroke(1.0F));
        
        drawBorder = null;
    }
    
    public void drawCellBorderFocused(Graphics2D g){
        for(Cell c : getManagerSideCell().getArray()) if(c != null){
            c.drawBorder = isInvalidMove() ? SettingsCell.invalidColor : main.handlerPlayers.getPlayerColor();
        }
    }
    
// Layer 4 ---------------------------------------------------------------------------------------------------
    
    @Override
    public void renderLayer4(Graphics2D g){
        if(isCellSpace()) return;
    }
    
// Layer 5 ---------------------------------------------------------------------------------------------------
    
    @Override
    public void renderLayer5(Graphics2D g){
        if(isCellSpace()) return;
        drawAtoms(g);
        drawExplode(g);
        drawBotMoveIndicator(g);
    }

// ...........................................................................................................
    
    protected int atomSize = 10;
    public int atomsDistance = 8;
    
    private void drawAtoms(Graphics2D g) {
        int atomCount = getManagerAtoms().atomsSize();
        if (atomCount == 0) {
            return;
        }

        int half = (20 - atomSize) + (atomSize / 2);

        if(atomCount == 1){
            g.setColor(getManagerAtoms().getColor(0));
            if (getManagerAtoms().getMaxAtoms() == 1){
                double radians = this.angle / 180.0 * Math.PI;
                double x1 = 3 * Math.cos(-radians);
                double y1 = 3 * Math.sin(-radians);
                gEllipse(g, getX((int) x1 + half), getY((int) y1 + half), atomSize);
            }else{
                gEllipse(g, getX(half), getY(half), atomSize);
            }
        }else{
            double angleIncrement = 360.0 / atomCount;
            for (int i = 0; i < atomCount; i++) {
                double radians = (this.angle + i * angleIncrement) / 180.0 * Math.PI;
                double x1 = atomsDistance * Math.cos(-radians);
                double y1 = atomsDistance * Math.sin(-radians);
                gEllipse(g, getManagerAtoms().getColor(i), getDoubleX(x1 + half), getDoubleY(y1 + half), atomSize);
            }
        }
    }
    
// ...........................................................................................................
    
    protected int drawExplodeHalf = 0;
    
    private void drawExplode(Graphics2D g){
        drawExplodeHalf = (20 - atomSize) + (int)(atomSize / 2);
        
        if(this.explodeAnimation != 0.0D){
            drawExplodeSet(g);
        }
    }
    
    protected void drawFlyingAtom(Graphics2D g, Cell target, int index, int N, double angleIncrement, double startRadius, double animation) {
        if (target == null) return;
        
        int tRx = target.rx - this.rx;
        int tRy = target.ry - this.ry;

        // Starting offset of the atom in the cell before it popped
        double radians = (this.explodeAngle + (index % N) * angleIncrement) / 180.0D * Math.PI;
        double startX = startRadius * Math.cos(-radians);
        double startY = startRadius * Math.sin(-radians);

        // Target position in the adjacent cell
        double endX = (double)(40 + main.gapSize) * tRx;
        double endY = (double)(40 + main.gapSize) * tRy;

        // Interpolate position
        double currentX = startX + (endX - startX) * animation;
        double currentY = startY + (endY - startY) * animation;

        gEllipse(g, getDoubleX(drawExplodeHalf + currentX), getDoubleY(drawExplodeHalf + currentY), atomSize);
    }
    
    protected void drawExplodeSet(Graphics2D g){
        g.setColor(this.explodeColor);

        double animation = 1.0D - this.explodeAnimation;
        int N = Math.max(1, this.getManagerAtoms().getMaxAtoms());
        double startRadius = (N == 1) ? 3.0D : 8.0D;
        double angleIncrement = 360.0D / N;

        int index = 0;
        for(IDDirection d : IDDirection.values()){
            Cell c = getManagerSideCell().getSide(d);
            if(c != null){
                drawFlyingAtom(g, c, index, N, angleIncrement, startRadius, animation);
                index++;
            }
        }
    }
    
// -----------------------------------------------------------------------------------------------------------
    
    public void drawImage(Graphics2D g, Image image, float f){
        g.setComposite(AlphaComposite.getInstance(AlphaComposite.SRC_OVER, f));
        g.drawImage(image, getX(), getY(), null);
        g.setComposite(AlphaComposite.getInstance(AlphaComposite.SRC_OVER, 1f));
    }
    
// </editor-fold>
    
}
// Cache bust
