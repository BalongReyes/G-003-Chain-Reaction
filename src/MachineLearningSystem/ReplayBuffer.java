package MachineLearningSystem;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;

/**
 * Prioritized Experience Replay Buffer with Sum Tree for O(log n) sampling.
 * 
 * The Sum Tree stores priorities in a binary tree where each parent node
 * holds the sum of its children. This allows proportional priority sampling
 * in O(log n) instead of the previous O(n) linear scan.
 * 
 * Capacity increased to 200k for more diverse training experiences across
 * the longer episode histories of 8-player games.
 */
public class ReplayBuffer {
    
    public static class Experience {
        public final double[] state;
        public final int actionIndex;
        public final double reward;
        public final double[] nextState;
        public final boolean done;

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

    // --- Sum Tree ---
    // The tree array has (2 * capacity - 1) nodes.
    // Leaves are at indices [capacity-1, 2*capacity-2].
    // Internal nodes store the sum of their children.
    private final int capacity;
    private final double[] tree;       // Sum tree for priorities
    private final Experience[] data;   // Leaf data storage
    private int ptr = 0;               // Circular write pointer
    private int currentSize = 0;
    private final Random random = new Random();
    
    // PER hyperparameters
    private static final double PRIORITY_EPSILON = 0.01;
    private static final double PRIORITY_ALPHA = 0.6;
    private double beta = 0.4;
    private static final double BETA_INCREMENT = 0.0001;
    private double maxPriority = 1.0;

    public ReplayBuffer(int capacity) {
        // Round up to next power of 2 for a clean binary tree
        int cap = 1;
        while (cap < capacity) cap <<= 1;
        this.capacity = cap;
        this.tree = new double[2 * cap - 1];
        this.data = new Experience[cap];
    }

    /**
     * Update a leaf's priority and propagate the change up the tree.
     */
    private void updateTree(int leafIndex, double priority) {
        int treeIndex = leafIndex + capacity - 1;
        double change = priority - tree[treeIndex];
        tree[treeIndex] = priority;
        while (treeIndex > 0) {
            treeIndex = (treeIndex - 1) / 2;
            tree[treeIndex] += change;
        }
    }

    /**
     * Retrieve the leaf index for a given cumulative priority value.
     * Walks down the tree from root, choosing left or right child.
     */
    private int retrieveLeaf(double value) {
        int idx = 0; // Start at root
        while (true) {
            int left = 2 * idx + 1;
            int right = 2 * idx + 2;
            if (left >= tree.length) {
                // Reached a leaf
                return idx - (capacity - 1);
            }
            if (value <= tree[left] || right >= tree.length) {
                idx = left;
            } else {
                value -= tree[left];
                idx = right;
            }
        }
    }

    /**
     * Total priority sum (root of the tree).
     */
    private double totalPriority() {
        return tree[0];
    }

    public synchronized void add(double[] state, int actionIndex, double reward, double[] nextState, boolean done) {
        Experience exp = new Experience(state, actionIndex, reward, nextState, done);
        double priority = Math.pow(maxPriority + PRIORITY_EPSILON, PRIORITY_ALPHA);
        
        data[ptr] = exp;
        updateTree(ptr, priority);
        
        ptr = (ptr + 1) % capacity;
        if (currentSize < capacity) currentSize++;
    }

    /**
     * Sample a batch with proportional priority sampling using the Sum Tree.
     * O(batchSize * log(capacity)) instead of the old O(batchSize * bufferSize).
     */
    public synchronized List<PrioritizedSample> samplePrioritized(int batchSize) {
        List<PrioritizedSample> batch = new ArrayList<>(batchSize);
        if (currentSize == 0) return batch;
        
        int limit = Math.min(batchSize, currentSize);
        
        // Anneal beta towards 1.0
        beta = Math.min(1.0, beta + BETA_INCREMENT);
        
        double total = totalPriority();
        if (total <= 0) total = 1.0; // Safety
        
        // Compute min probability for IS weight normalization
        // We need min_priority across all stored experiences
        double minPriority = Double.MAX_VALUE;
        for (int i = 0; i < currentSize; i++) {
            int treeIdx = i + capacity - 1;
            if (tree[treeIdx] > 0 && tree[treeIdx] < minPriority) {
                minPriority = tree[treeIdx];
            }
        }
        if (minPriority <= 0 || minPriority == Double.MAX_VALUE) minPriority = PRIORITY_EPSILON;
        double minProb = minPriority / total;
        double maxWeight = Math.pow(currentSize * minProb, -beta);
        
        // Stratified sampling: divide the total priority range into batchSize segments
        double segment = total / limit;
        
        for (int i = 0; i < limit; i++) {
            double low = segment * i;
            double high = segment * (i + 1);
            double value = low + random.nextDouble() * (high - low);
            
            int leafIdx = retrieveLeaf(value);
            
            // Safety bounds check
            if (leafIdx < 0 || leafIdx >= currentSize || data[leafIdx] == null) {
                leafIdx = random.nextInt(currentSize);
            }
            
            double prob = tree[leafIdx + capacity - 1] / total;
            if (prob <= 0) prob = PRIORITY_EPSILON / total;
            double isWeight = Math.pow(currentSize * prob, -beta) / maxWeight;
            
            batch.add(new PrioritizedSample(data[leafIdx], leafIdx, isWeight));
        }
        
        return batch;
    }
    
    /**
     * Update the priority of an experience after computing its TD-error.
     */
    public synchronized void updatePriority(int bufferIndex, double tdError) {
        if (bufferIndex >= 0 && bufferIndex < currentSize) {
            double newPriority = Math.pow(Math.abs(tdError) + PRIORITY_EPSILON, PRIORITY_ALPHA);
            updateTree(bufferIndex, newPriority);
            if (Math.abs(tdError) + PRIORITY_EPSILON > maxPriority) {
                maxPriority = Math.abs(tdError) + PRIORITY_EPSILON;
            }
        }
    }

    /**
     * Legacy uniform random sampling (kept for compatibility).
     */
    public List<Experience> sample(int batchSize) {
        List<Experience> batch = new ArrayList<>(batchSize);
        if (currentSize == 0) return batch;
        
        int limit = Math.min(batchSize, currentSize);
        for (int i = 0; i < limit; i++) {
            batch.add(data[random.nextInt(currentSize)]);
        }
        return batch;
    }

    public int size() {
        return currentSize;
    }
}
