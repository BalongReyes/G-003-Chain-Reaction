package MainSystem.Object;

import java.awt.Color;
import java.awt.Graphics2D;

public class Particle {
    public double x, y;
    public double vx, vy;
    public double life;
    public double maxLife;
    public Color color;
    public int size;

    public Particle(double x, double y, double vx, double vy, double life, Color color, int size) {
        this.x = x;
        this.y = y;
        this.vx = vx;
        this.vy = vy;
        this.life = life;
        this.maxLife = life;
        this.color = color;
        this.size = size;
    }

    public void tick() {
        x += vx;
        y += vy;
        life -= 1;
    }

    public void render(Graphics2D g) {
        if (life <= 0) return;
        float alpha = (float) (life / maxLife);
        if (alpha < 0) alpha = 0;
        if (alpha > 1) alpha = 1;
        
        Color c = new Color(color.getRed(), color.getGreen(), color.getBlue(), (int) (alpha * 255));
        g.setColor(c);
        g.fillOval((int) x - size / 2, (int) y - size / 2, size, size);
    }
}
