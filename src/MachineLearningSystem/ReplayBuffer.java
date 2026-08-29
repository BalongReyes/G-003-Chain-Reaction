package MachineLearningSystem;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;

/**
 * Prioritized Experience Replay Buffer for Deep Q-Learning.
 * 
 * Experiences with higher TD-error (where the network was most wrong)
 * are sampled more frequently, focusing training on critical moments
 * like captures, near-deaths, and chain reactions.
 * 
 * Uses proportional priority sampling with importance-sampling weights
 * to correct for the sampling bias.
 */
public class ReplayBuffer {
    
    public static class Experience {
        public final double[] state;
        public final int actionIndex;
        public final double reward;
        public final double[] nextState;
        public final boolean done;
        public double priority;

        public Experience(double[] state, int actionIndex, double reward, double[] nextState, boolean done) {
            this.state = state.clone();
            this.actionIndex = actionIndex;
            this.reward = reward;
            if (nextState != null) {
                this.nextState = nextState.clone();
            } else {
                this.nextState = null;
            }
            this.done = done;
            this.priority = 1.0; // Default max priority so new experiences are sampled
        }
    }
    
    /**
     * Result of a prioritized sample, including the experience,
     * its index in the buffer (for priority updates), and its
     * importance-sampling weight.
     */
    public static class PrioritizedSample {
        public final Experience experience;
        public final int bufferIndex;
        public final double isWeight; // Importance-Sampling weight
        
        public PrioritizedSample(Experience exp, int bufferIndex, double isWeight) {
            this.experience = exp;
            this.bufferIndex = bufferIndex;
            this.isWeight = isWeight;
        }
    }

    private final int capacity;
    private final List<Experience> buffer;
    private int ptr = 0;
    private final Random random = new Random();
    
    // PER hyperparameters
    private static final double PRIORITY_EPSILON = 0.01;  // Small constant to avoid zero priority
    private static final double PRIORITY_ALPHA = 0.6;     // How much prioritization (0 = uniform, 1 = full priority)
    private double beta = 0.4;                            // Importance-sampling correction (anneals to 1.0)
    private static final double BETA_INCREMENT = 0.0001;  // Anneal speed
    private double maxPriority = 1.0;                     // Track max for new experiences

    public ReplayBuffer(int capacity) {
        this.capacity = capacity;
        this.buffer = new ArrayList<>(capacity);
    }

    public synchronized void add(double[] state, int actionIndex, double reward, double[] nextState, boolean done) {
        Experience exp = new Experience(state, actionIndex, reward, nextState, done);
        exp.priority = maxPriority; // New experiences get max priority
        
        if (buffer.size() < capacity) {
            buffer.add(exp);
        } else {
            buffer.set(ptr, exp);
            ptr = (ptr + 1) % capacity;
        }
    }

    /**
     * Sample a batch with proportional priority sampling.
     * Returns PrioritizedSample objects containing the experience,
     * its buffer index (for updatePriority), and the IS weight.
     */
    public synchronized List<PrioritizedSample> samplePrioritized(int batchSize) {
        List<PrioritizedSample> batch = new ArrayList<>(batchSize);
        if (buffer.isEmpty()) return batch;
        
        int limit = Math.min(batchSize, buffer.size());
        
        // Compute priority sum for probability calculation
        double totalPriority = 0;
        for (Experience exp : buffer) {
            totalPriority += Math.pow(exp.priority + PRIORITY_EPSILON, PRIORITY_ALPHA);
        }
        
        // Anneal beta towards 1.0
        beta = Math.min(1.0, beta + BETA_INCREMENT);
        
        double maxWeight = 0;
        
        // First pass: find max weight for normalization
        for (Experience exp : buffer) {
            double prob = Math.pow(exp.priority + PRIORITY_EPSILON, PRIORITY_ALPHA) / totalPriority;
            double weight = Math.pow(buffer.size() * prob, -beta);
            if (weight > maxWeight) maxWeight = weight;
        }
        
        // Sample proportional to priority
        for (int i = 0; i < limit; i++) {
            double target = random.nextDouble() * totalPriority;
            double cumulative = 0;
            int chosenIdx = 0;
            
            for (int j = 0; j < buffer.size(); j++) {
                cumulative += Math.pow(buffer.get(j).priority + PRIORITY_EPSILON, PRIORITY_ALPHA);
                if (cumulative >= target) {
                    chosenIdx = j;
                    break;
                }
            }
            
            Experience exp = buffer.get(chosenIdx);
            double prob = Math.pow(exp.priority + PRIORITY_EPSILON, PRIORITY_ALPHA) / totalPriority;
            double isWeight = Math.pow(buffer.size() * prob, -beta) / maxWeight;
            
            batch.add(new PrioritizedSample(exp, chosenIdx, isWeight));
        }
        
        return batch;
    }
    
    /**
     * Update the priority of an experience after computing its TD-error.
     * Call this after each training step with |TD-error| as the new priority.
     */
    public synchronized void updatePriority(int bufferIndex, double tdError) {
        if (bufferIndex >= 0 && bufferIndex < buffer.size()) {
            double newPriority = Math.abs(tdError) + PRIORITY_EPSILON;
            buffer.get(bufferIndex).priority = newPriority;
            if (newPriority > maxPriority) maxPriority = newPriority;
        }
    }

    /**
     * Legacy uniform random sampling (kept for compatibility).
     */
    public List<Experience> sample(int batchSize) {
        List<Experience> batch = new ArrayList<>(batchSize);
        if (buffer.isEmpty()) return batch;
        
        int limit = Math.min(batchSize, buffer.size());
        for (int i = 0; i < limit; i++) {
            batch.add(buffer.get(random.nextInt(buffer.size())));
        }
        return batch;
    }

    public int size() {
        return buffer.size();
    }
}
