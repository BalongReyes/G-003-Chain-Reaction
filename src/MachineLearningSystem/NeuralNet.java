package MachineLearningSystem;

import java.io.Serializable;
import java.util.Random;

/**
 * Pure Java implementation of a Feed-Forward Neural Network.
 * Features two stacked Conv2D layers for deep spatial processing on a 17x17 board,
 * followed by fully-connected layers for strategic decision making.
 * 
 * Architecture: Conv1(10→16, 3x3) → Conv2(16→16, 3x3) → FC(4624→1024→512→289)
 * 
 * The two conv layers give a 5x5 effective receptive field, allowing the network
 * to reason about 2-hop chain reactions, defensive positioning, and attack corridors.
 */
public class NeuralNet implements Serializable {
    private static final long serialVersionUID = 2L;

    public final int[] layerSizes;
    public final double[][][] weights; // [layer][neuron][weight]
    public final double[][] biases;    // [layer][neuron]
    
    public transient double[][] lastActivations;
    private transient Random random = new Random();
    
    public ConvLayer conv1;
    public ConvLayer conv2;
    
    // Legacy field kept for deserialization compatibility with old saves.
    // If an old brain is loaded, it will have this field populated but we will
    // detect the architecture mismatch and create a new brain anyway.
    public ConvLayer convLayer = null;

    /**
     * A parameterizable 2D convolutional layer for 17x17 spatial grids.
     * Supports variable input and output channel counts.
     */
    public static class ConvLayer implements Serializable {
        private static final long serialVersionUID = 2L;
        
        public final int inputChannels;
        public final int outputChannels;
        public double[][][][] weights; // [outCh][3][3][inCh]
        public double[] biases;        // [outCh]
        public transient double[][][] lastInput;   // [17][17][inCh]
        public transient double[][][] lastOutput;  // [17][17][outCh]
        public transient double[] flatOutput;      // [17*17*outCh]
        
        public ConvLayer(int inputChannels, int outputChannels) {
            this.inputChannels = inputChannels;
            this.outputChannels = outputChannels;
            this.weights = new double[outputChannels][3][3][inputChannels];
            this.biases = new double[outputChannels];
            
            this.lastInput = new double[17][17][inputChannels];
            this.lastOutput = new double[17][17][outputChannels];
            this.flatOutput = new double[17 * 17 * outputChannels];
            
            Random r = new Random();
            double stdDev = Math.sqrt(2.0 / (3 * 3 * inputChannels));
            for (int f = 0; f < outputChannels; f++) {
                biases[f] = 0;
                for (int ky = 0; ky < 3; ky++) {
                    for (int kx = 0; kx < 3; kx++) {
                        for (int c = 0; c < inputChannels; c++) {
                            weights[f][ky][kx][c] = r.nextGaussian() * stdDev;
                        }
                    }
                }
            }
        }
        
        /**
         * Forward pass: unflatten input → convolve with LeakyReLU → flatten output.
         */
        public double[] forward(double[] flatInput) {
            if (lastInput == null) {
                this.lastInput = new double[17][17][inputChannels];
                this.lastOutput = new double[17][17][outputChannels];
                this.flatOutput = new double[17 * 17 * outputChannels];
            }
            int idx = 0;
            for (int y = 0; y < 17; y++) {
                for (int x = 0; x < 17; x++) {
                    for (int c = 0; c < inputChannels; c++) {
                        lastInput[y][x][c] = flatInput[idx++];
                    }
                }
            }
            
            int outIdx = 0;
            
            for (int y = 0; y < 17; y++) {
                for (int x = 0; x < 17; x++) {
                    for (int f = 0; f < outputChannels; f++) {
                        double sum = biases[f];
                        for (int ky = -1; ky <= 1; ky++) {
                            for (int kx = -1; kx <= 1; kx++) {
                                int ny = y + ky;
                                int nx = x + kx;
                                if (ny >= 0 && ny < 17 && nx >= 0 && nx < 17) {
                                    for (int c = 0; c < inputChannels; c++) {
                                        sum += lastInput[ny][nx][c] * weights[f][ky+1][kx+1][c];
                                    }
                                }
                            }
                        }
                        // LeakyReLU activation
                        sum = sum > 0 ? sum : sum * 0.01;
                        lastOutput[y][x][f] = sum;
                        flatOutput[outIdx++] = sum;
                    }
                }
            }
            return flatOutput;
        }
        
        /**
         * Backward pass: compute gradients and update weights.
         * Returns the input deltas for chaining to a previous layer.
         */
        public double[] backward(double[] flatDeltas, double learningRate) {
            double[][][] deltas = new double[17][17][outputChannels];
            int idx = 0;
            for (int y = 0; y < 17; y++) {
                for (int x = 0; x < 17; x++) {
                    for (int f = 0; f < outputChannels; f++) {
                        double error = flatDeltas[idx++];
                        double derivative = lastOutput[y][x][f] > 0 ? 1.0 : 0.01;
                        deltas[y][x][f] = error * derivative;
                    }
                }
            }
            
            double[][][][] weightGradients = new double[outputChannels][3][3][inputChannels];
            double[] biasGradients = new double[outputChannels];
            
            // Also compute input deltas for backprop to the previous conv layer
            double[][][] inputDeltas3D = new double[17][17][inputChannels];
            
            for (int y = 0; y < 17; y++) {
                for (int x = 0; x < 17; x++) {
                    for (int f = 0; f < outputChannels; f++) {
                        double d = deltas[y][x][f];
                        biasGradients[f] += d;
                        for (int ky = -1; ky <= 1; ky++) {
                            for (int kx = -1; kx <= 1; kx++) {
                                int ny = y + ky;
                                int nx = x + kx;
                                if (ny >= 0 && ny < 17 && nx >= 0 && nx < 17) {
                                    for (int c = 0; c < inputChannels; c++) {
                                        weightGradients[f][ky+1][kx+1][c] += d * lastInput[ny][nx][c];
                                        inputDeltas3D[ny][nx][c] += d * weights[f][ky+1][kx+1][c];
                                    }
                                }
                            }
                        }
                    }
                }
            }
            
            // Update weights with gradient clipping
            for (int f = 0; f < outputChannels; f++) {
                double newBias = biases[f] - learningRate * biasGradients[f];
                if (Double.isNaN(newBias)) newBias = 0.0;
                else if (newBias > 10.0) newBias = 10.0;
                else if (newBias < -10.0) newBias = -10.0;
                biases[f] = newBias;
                
                for (int ky = 0; ky < 3; ky++) {
                    for (int kx = 0; kx < 3; kx++) {
                        for (int c = 0; c < inputChannels; c++) {
                            double newWeight = weights[f][ky][kx][c] - learningRate * weightGradients[f][ky][kx][c];
                            if (Double.isNaN(newWeight)) newWeight = 0.0;
                            else if (newWeight > 10.0) newWeight = 10.0;
                            else if (newWeight < -10.0) newWeight = -10.0;
                            weights[f][ky][kx][c] = newWeight;
                        }
                    }
                }
            }
            
            // Flatten input deltas for return
            double[] flatInputDeltas = new double[17 * 17 * inputChannels];
            int outIdx = 0;
            for (int y = 0; y < 17; y++) {
                for (int x = 0; x < 17; x++) {
                    for (int c = 0; c < inputChannels; c++) {
                        flatInputDeltas[outIdx++] = inputDeltas3D[y][x][c];
                    }
                }
            }
            return flatInputDeltas;
        }
        
        public ConvLayer cloneLayer() {
            ConvLayer copy = new ConvLayer(inputChannels, outputChannels);
            for (int f = 0; f < outputChannels; f++) {
                copy.biases[f] = biases[f];
                for (int ky = 0; ky < 3; ky++) {
                    for (int kx = 0; kx < 3; kx++) {
                        for (int c = 0; c < inputChannels; c++) {
                            copy.weights[f][ky][kx][c] = weights[f][ky][kx][c];
                        }
                    }
                }
            }
            return copy;
        }
    }

    public NeuralNet(int... layerSizes) {
        this.layerSizes = layerSizes;
        weights = new double[layerSizes.length - 1][][];
        biases = new double[layerSizes.length - 1][];

        this.lastActivations = new double[layerSizes.length][];
        for (int i = 0; i < layerSizes.length; i++) {
            this.lastActivations[i] = new double[layerSizes[i]];
        }

        for (int i = 0; i < layerSizes.length - 1; i++) {
            int currentLayerSize = layerSizes[i];
            int nextLayerSize = layerSizes[i + 1];

            weights[i] = new double[nextLayerSize][currentLayerSize];
            biases[i] = new double[nextLayerSize];

            double stdDev = Math.sqrt(2.0 / currentLayerSize);
            for (int n = 0; n < nextLayerSize; n++) {
                biases[i][n] = 0; 
                for (int w = 0; w < currentLayerSize; w++) {
                    weights[i][n][w] = getRandom().nextGaussian() * stdDev;
                }
            }
        }
        
        // Initialize both conv layers
        conv1 = new ConvLayer(10, 16);  // 10 input channels → 16 filters
        conv2 = new ConvLayer(16, 16);  // 16 → 16 filters (deepens receptive field)
    }

    private Random getRandom() {
        if (random == null) random = new Random();
        return random;
    }

    public double[] forward(double[] input) {
        // 10-channel input: 17*17*10 = 2890
        if (input.length == 2890) {
            input = conv1.forward(input);   // 2890 → 4624 (17*17*16)
            input = conv2.forward(input);   // 4624 → 4624 (17*17*16)
        }
        
        if (input.length != layerSizes[0]) {
            throw new IllegalArgumentException("Input size mismatch! Expected " + layerSizes[0] + ", got " + input.length);
        }

        if (lastActivations == null) {
            lastActivations = new double[layerSizes.length][];
            for (int i = 0; i < layerSizes.length; i++) {
                lastActivations[i] = new double[layerSizes[i]];
            }
        }

        System.arraycopy(input, 0, lastActivations[0], 0, input.length);
        double[] currentActivation = lastActivations[0];

        for (int i = 0; i < weights.length; i++) {
            double[] nextActivation = lastActivations[i + 1];
            for (int n = 0; n < layerSizes[i + 1]; n++) {
                double sum = biases[i][n];
                for (int w = 0; w < layerSizes[i]; w++) {
                    sum += weights[i][n][w] * currentActivation[w];
                }
                
                if (i == weights.length - 1) {
                    nextActivation[n] = sum; 
                } else {
                    nextActivation[n] = sum > 0 ? sum : sum * 0.01;
                }
            }
            currentActivation = nextActivation;
        }

        return currentActivation;
    }

    public NeuralNet cloneNet() {
        NeuralNet copy = new NeuralNet(layerSizes.clone());
        if (this.conv1 != null) {
            copy.conv1 = this.conv1.cloneLayer();
        }
        if (this.conv2 != null) {
            copy.conv2 = this.conv2.cloneLayer();
        }
        for (int i = 0; i < weights.length; i++) {
            for (int n = 0; n < weights[i].length; n++) {
                System.arraycopy(weights[i][n], 0, copy.weights[i][n], 0, weights[i][n].length);
                copy.biases[i][n] = biases[i][n];
            }
        }
        return copy;
    }

    /**
     * Backward pass using Huber loss.
     * Uses lastActivations from the most recent forward() call.
     */
    public void backward(double[] targetOutputs, double learningRate) {
        if (lastActivations == null) {
            throw new IllegalStateException("Must call forward() before backward()");
        }
        backwardInternal(targetOutputs, learningRate);
    }

    /**
     * SAFE backward pass: runs a fresh forward(state) to set correct lastActivations,
     * then computes gradients. This eliminates the stale activations bug where
     * trainBatch() would call forward() on multiple states but backward() would
     * use whichever state was forwarded last.
     */
    public void backwardWithState(double[] state, double[] targetOutputs, double learningRate) {
        forward(state);  // Guarantee lastActivations match this state
        backwardInternal(targetOutputs, learningRate);
    }

    /**
     * Internal backward pass with Huber loss (delta=1.0).
     * Below delta: MSE gradient (precise for small errors).
     * Above delta: MAE gradient (robust to large reward outliers).
     */
    private void backwardInternal(double[] targetOutputs, double learningRate) {
        int numLayers = layerSizes.length;
        double[][] deltas = new double[numLayers - 1][];
        
        int outputLayerIdx = numLayers - 2;
        deltas[outputLayerIdx] = new double[layerSizes[numLayers - 1]];
        double[] outputActivations = lastActivations[numLayers - 1];
        
        // Huber loss gradient at output layer
        final double HUBER_DELTA = 1.0;
        for (int i = 0; i < outputActivations.length; i++) {
            double error = outputActivations[i] - targetOutputs[i];
            double absError = Math.abs(error);
            double grad;
            if (absError <= HUBER_DELTA) {
                grad = error;  // MSE gradient: (pred - target)
            } else {
                // MAE gradient: sign(error) * delta
                grad = (error > 0 ? HUBER_DELTA : -HUBER_DELTA);
            }
            // Gradient clipping
            if (grad > 1.0) grad = 1.0;
            if (grad < -1.0) grad = -1.0;
            deltas[outputLayerIdx][i] = grad;
        }
        
        for (int i = outputLayerIdx - 1; i >= 0; i--) {
            deltas[i] = new double[layerSizes[i + 1]];
            double[] hiddenActivations = lastActivations[i + 1];
            
            for (int n = 0; n < layerSizes[i + 1]; n++) {
                double error = 0;
                for (int nextN = 0; nextN < layerSizes[i + 2]; nextN++) {
                    error += deltas[i + 1][nextN] * weights[i + 1][nextN][n];
                }
                
                double derivative = hiddenActivations[n] > 0 ? 1.0 : 0.01;
                double delta = error * derivative;
                
                if (delta > 1.0) delta = 1.0;
                if (delta < -1.0) delta = -1.0;
                
                deltas[i][n] = delta;
            }
        }
        
        // Compute input deltas for backprop through conv layers
        double[] inputDeltas = new double[layerSizes[0]];
        for (int n = 0; n < layerSizes[0]; n++) {
            double error = 0;
            for (int nextN = 0; nextN < layerSizes[1]; nextN++) {
                error += deltas[0][nextN] * weights[0][nextN][n];
            }
            inputDeltas[n] = error;
        }
        
        // Backprop through conv2 then conv1
        if (conv2 != null && conv2.lastOutput != null) {
            inputDeltas = conv2.backward(inputDeltas, learningRate);
        }
        if (conv1 != null && conv1.lastOutput != null) {
            conv1.backward(inputDeltas, learningRate);
        }
        
        // Update FC weights
        for (int i = 0; i < weights.length; i++) {
            double[] prevActivations = lastActivations[i];
            
            for (int n = 0; n < weights[i].length; n++) {
                double newBias = biases[i][n] - learningRate * deltas[i][n];
                if (Double.isNaN(newBias)) newBias = 0.0;
                else if (newBias > 10.0) newBias = 10.0;
                else if (newBias < -10.0) newBias = -10.0;
                biases[i][n] = newBias;
                
                for (int w = 0; w < weights[i][n].length; w++) {
                    double newWeight = weights[i][n][w] - learningRate * deltas[i][n] * prevActivations[w];
                    if (Double.isNaN(newWeight)) newWeight = 0.0;
                    else if (newWeight > 10.0) newWeight = 10.0;
                    else if (newWeight < -10.0) newWeight = -10.0;
                    weights[i][n][w] = newWeight;
                }
            }
        }
    }
    public void copyWeightsFrom(NeuralNet other) {
        synchronized (other) {
            if (other.layerSizes.length != this.layerSizes.length) return;
            
            for (int i = 0; i < weights.length; i++) {
                for (int j = 0; j < weights[i].length; j++) {
                    System.arraycopy(other.weights[i][j], 0, this.weights[i][j], 0, weights[i][j].length);
                }
                System.arraycopy(other.biases[i], 0, this.biases[i], 0, biases[i].length);
            }
            
            copyConvWeights(this.conv1, other.conv1);
            copyConvWeights(this.conv2, other.conv2);
        }
    }

    /**
     * Polyak (soft) update: this = (1 - tau) * this + tau * other.
     * Much smoother than hard-copying every N batches.
     * Typical tau = 0.005 (slow blend towards the online network).
     */
    public void softUpdateFrom(NeuralNet other, double tau) {
        synchronized (other) {
            if (other.layerSizes.length != this.layerSizes.length) return;
            
            for (int i = 0; i < weights.length; i++) {
                for (int j = 0; j < weights[i].length; j++) {
                    for (int w = 0; w < weights[i][j].length; w++) {
                        weights[i][j][w] = (1.0 - tau) * weights[i][j][w] + tau * other.weights[i][j][w];
                    }
                }
                for (int j = 0; j < biases[i].length; j++) {
                    biases[i][j] = (1.0 - tau) * biases[i][j] + tau * other.biases[i][j];
                }
            }
            
            softUpdateConv(this.conv1, other.conv1, tau);
            softUpdateConv(this.conv2, other.conv2, tau);
        }
    }
    
    private void copyConvWeights(ConvLayer target, ConvLayer source) {
        if (target == null || source == null) return;
        System.arraycopy(source.biases, 0, target.biases, 0, target.biases.length);
        for (int f = 0; f < target.outputChannels; f++) {
            for (int ky = 0; ky < 3; ky++) {
                for (int kx = 0; kx < 3; kx++) {
                    System.arraycopy(source.weights[f][ky][kx], 0, target.weights[f][ky][kx], 0, target.inputChannels);
                }
            }
        }
    }

    private void softUpdateConv(ConvLayer target, ConvLayer source, double tau) {
        if (target == null || source == null) return;
        for (int f = 0; f < target.outputChannels; f++) {
            target.biases[f] = (1.0 - tau) * target.biases[f] + tau * source.biases[f];
            for (int ky = 0; ky < 3; ky++) {
                for (int kx = 0; kx < 3; kx++) {
                    for (int c = 0; c < target.inputChannels; c++) {
                        target.weights[f][ky][kx][c] = (1.0 - tau) * target.weights[f][ky][kx][c] + tau * source.weights[f][ky][kx][c];
                    }
                }
            }
        }
    }
}
