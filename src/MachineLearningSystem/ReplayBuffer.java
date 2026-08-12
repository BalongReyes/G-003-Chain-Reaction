package MachineLearningSystem;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;

/**
 * ReplayBuffer stores experiences (State, Action, Reward, NextState, Done)
 * for Deep Q-Learning to sample from during training.
 */
public class ReplayBuffer {
    
    public static class Experience {
        public final double[] state;
        public final int actionIndex; // The index of the chosen move (0 to 255)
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

    private final int capacity;
    private final List<Experience> buffer;
    private int ptr = 0;
    private final Random random = new Random();

    public ReplayBuffer(int capacity) {
        this.capacity = capacity;
        this.buffer = new ArrayList<>(capacity);
    }

    public void add(double[] state, int actionIndex, double reward, double[] nextState, boolean done) {
        Experience exp = new Experience(state, actionIndex, reward, nextState, done);
        
        if (buffer.size() < capacity) {
            buffer.add(exp);
        } else {
            buffer.set(ptr, exp);
            ptr = (ptr + 1) % capacity;
        }
    }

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
