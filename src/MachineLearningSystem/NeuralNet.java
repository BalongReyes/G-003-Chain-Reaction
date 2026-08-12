package MachineLearningSystem;

import java.io.Serializable;
import java.util.Random;

/**
 * Pure Java implementation of a Feed-Forward Neural Network.
 * Now features a hardcoded Conv2D layer for 17x17 map spatial processing!
 */
public class NeuralNet implements Serializable {
    private static final long serialVersionUID = 1L;

    public final int[] layerSizes;
    public final double[][][] weights; // [layer][neuron][weight]
    public final double[][] biases;    // [layer][neuron]
    
    public transient double[][] lastActivations;
    private transient Random random = new Random();
    
    public ConvLayer convLayer = new ConvLayer();

    public static class ConvLayer implements Serializable {
        public double[][][][] weights = new double[8][3][3][4];
        public double[] biases = new double[8];
        public transient double[][][] lastInput;
        public transient double[][][] lastOutput;
        
        public ConvLayer() {
            Random r = new Random();
            double stdDev = Math.sqrt(2.0 / (3 * 3 * 4));
            for (int f = 0; f < 8; f++) {
                biases[f] = 0;
                for (int ky = 0; ky < 3; ky++) {
                    for (int kx = 0; kx < 3; kx++) {
                        for (int c = 0; c < 4; c++) {
                            weights[f][ky][kx][c] = r.nextGaussian() * stdDev;
                        }
                    }
                }
            }
        }
        
        public double[] forward(double[] flatInput) {
            lastInput = new double[17][17][4];
            int idx = 0;
            for (int y = 0; y < 17; y++) {
                for (int x = 0; x < 17; x++) {
                    for (int c = 0; c < 4; c++) {
                        lastInput[y][x][c] = flatInput[idx++];
                    }
                }
            }
            
            lastOutput = new double[17][17][8];
            double[] flatOutput = new double[2312];
            int outIdx = 0;
            
            for (int y = 0; y < 17; y++) {
                for (int x = 0; x < 17; x++) {
                    for (int f = 0; f < 8; f++) {
                        double sum = biases[f];
                        for (int ky = -1; ky <= 1; ky++) {
                            for (int kx = -1; kx <= 1; kx++) {
                                int ny = y + ky;
                                int nx = x + kx;
                                if (ny >= 0 && ny < 17 && nx >= 0 && nx < 17) {
                                    for (int c = 0; c < 4; c++) {
                                        sum += lastInput[ny][nx][c] * weights[f][ky+1][kx+1][c];
                                    }
                                }
                            }
                        }
                        sum = sum > 0 ? sum : sum * 0.01;
                        lastOutput[y][x][f] = sum;
                        flatOutput[outIdx++] = sum;
                    }
                }
            }
            return flatOutput;
        }
        
        public void backward(double[] flatDeltas, double learningRate) {
            double[][][] deltas = new double[17][17][8];
            int idx = 0;
            for (int y = 0; y < 17; y++) {
                for (int x = 0; x < 17; x++) {
                    for (int f = 0; f < 8; f++) {
                        double error = flatDeltas[idx++];
                        double derivative = lastOutput[y][x][f] > 0 ? 1.0 : 0.01;
                        deltas[y][x][f] = error * derivative;
                    }
                }
            }
            
            double[][][][] weightGradients = new double[8][3][3][4];
            double[] biasGradients = new double[8];
            
            for (int y = 0; y < 17; y++) {
                for (int x = 0; x < 17; x++) {
                    for (int f = 0; f < 8; f++) {
                        double d = deltas[y][x][f];
                        biasGradients[f] += d;
                        for (int ky = -1; ky <= 1; ky++) {
                            for (int kx = -1; kx <= 1; kx++) {
                                int ny = y + ky;
                                int nx = x + kx;
                                if (ny >= 0 && ny < 17 && nx >= 0 && nx < 17) {
                                    for (int c = 0; c < 4; c++) {
                                        weightGradients[f][ky+1][kx+1][c] += d * lastInput[ny][nx][c];
                                    }
                                }
                            }
                        }
                    }
                }
            }
            
            for (int f = 0; f < 8; f++) {
                double newBias = biases[f] - learningRate * biasGradients[f];
                if (Double.isNaN(newBias)) newBias = 0.0;
                else if (newBias > 10.0) newBias = 10.0;
                else if (newBias < -10.0) newBias = -10.0;
                biases[f] = newBias;
                
                for (int ky = 0; ky < 3; ky++) {
                    for (int kx = 0; kx < 3; kx++) {
                        for (int c = 0; c < 4; c++) {
                            double newWeight = weights[f][ky][kx][c] - learningRate * weightGradients[f][ky][kx][c];
                            if (Double.isNaN(newWeight)) newWeight = 0.0;
                            else if (newWeight > 10.0) newWeight = 10.0;
                            else if (newWeight < -10.0) newWeight = -10.0;
                            weights[f][ky][kx][c] = newWeight;
                        }
                    }
                }
            }
        }
        
        public ConvLayer cloneLayer() {
            ConvLayer copy = new ConvLayer();
            for (int f = 0; f < 8; f++) {
                copy.biases[f] = biases[f];
                for (int ky = 0; ky < 3; ky++) {
                    for (int kx = 0; kx < 3; kx++) {
                        for (int c = 0; c < 4; c++) {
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
    }

    private Random getRandom() {
        if (random == null) random = new Random();
        return random;
    }

    public double[] forward(double[] input) {
        if (input.length == 1156) {
            input = convLayer.forward(input);
        }
        
        if (input.length != layerSizes[0]) {
            throw new IllegalArgumentException("Input size mismatch! Expected " + layerSizes[0] + ", got " + input.length);
        }

        if (lastActivations == null) {
            lastActivations = new double[layerSizes.length][];
        }

        double[] currentActivation = input;
        lastActivations[0] = input.clone();

        for (int i = 0; i < weights.length; i++) {
            double[] nextActivation = new double[layerSizes[i + 1]];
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
            lastActivations[i + 1] = currentActivation.clone();
        }

        return currentActivation;
    }

    public NeuralNet cloneNet() {
        NeuralNet copy = new NeuralNet(layerSizes.clone());
        if (this.convLayer != null) {
            copy.convLayer = this.convLayer.cloneLayer();
        }
        for (int i = 0; i < weights.length; i++) {
            for (int n = 0; n < weights[i].length; n++) {
                System.arraycopy(weights[i][n], 0, copy.weights[i][n], 0, weights[i][n].length);
                copy.biases[i][n] = biases[i][n];
            }
        }
        return copy;
    }

    public void backward(double[] targetOutputs, double learningRate) {
        if (lastActivations == null) {
            throw new IllegalStateException("Must call forward() before backward()");
        }
        
        int numLayers = layerSizes.length;
        double[][] deltas = new double[numLayers - 1][];
        
        int outputLayerIdx = numLayers - 2;
        deltas[outputLayerIdx] = new double[layerSizes[numLayers - 1]];
        double[] outputActivations = lastActivations[numLayers - 1];
        
        for (int i = 0; i < outputActivations.length; i++) {
            double delta = outputActivations[i] - targetOutputs[i];
            if (delta > 1.0) delta = 1.0;
            if (delta < -1.0) delta = -1.0;
            deltas[outputLayerIdx][i] = delta;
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
        
        double[] inputDeltas = new double[layerSizes[0]];
        for (int n = 0; n < layerSizes[0]; n++) {
            double error = 0;
            for (int nextN = 0; nextN < layerSizes[1]; nextN++) {
                error += deltas[0][nextN] * weights[0][nextN][n];
            }
            inputDeltas[n] = error;
        }
        
        if (convLayer != null) {
            convLayer.backward(inputDeltas, learningRate);
        }
        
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
}
