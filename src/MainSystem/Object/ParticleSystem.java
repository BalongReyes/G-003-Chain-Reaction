package MainSystem.Object;

import java.awt.Color;
import java.awt.Graphics2D;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;

public class ParticleSystem {
    private static final List<Particle> particles = new ArrayList<>();

    public static void spawnExplosion(double x, double y, Color color, int count) {
        for (int i = 0; i < count; i++) {
            double angle = Math.random() * Math.PI * 2;
            double speed = Math.random() * 3 + 1;
            double vx = Math.cos(angle) * speed;
            double vy = Math.sin(angle) * speed;
            double life = Math.random() * 20 + 20;
            int size = (int) (Math.random() * 4 + 4);
            particles.add(new Particle(x, y, vx, vy, life, color, size));
        }
    }

    public static void tick() {
        Iterator<Particle> it = particles.iterator();
        while (it.hasNext()) {
            Particle p = it.next();
            p.tick();
            if (p.life <= 0) {
                it.remove();
            }
        }
    }

    public static void render(Graphics2D g) {
        for (Particle p : particles) {
            p.render(g);
        }
    }
}
