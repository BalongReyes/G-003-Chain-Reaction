# Evo AI System Analysis

The Evo AI in this game is a machine-learning-based bot trained using **Deep Q-Learning (DQL)**. Unlike traditional heuristic-based bots that rely on deep minimax tree searches to find the best move, the Evo AI evaluates the board in a single pass using a Neural Network. This allows it to instantly recognize strategic patterns and pick moves based on "intuition" rather than raw calculation.

Below is a detailed breakdown of how the Evo AI is built, trained, and executed.

## 1. Neural Network Architecture
The brain of the Evo AI (`NeuralNet.java`) is a custom, pure Java feed-forward neural network that combines Convolutional (Conv2D) layers with Fully Connected (FC) layers.

*   **Conv1**: 10 input channels → 16 filters (3x3 kernel).
*   **Conv2**: 16 channels → 16 filters (3x3 kernel).
*   **Fully Connected Layers**: 4624 (which is 17x17x16) → 1024 → 512 → 256 → 289 (Output).

**Why Convolutional Layers?**
The two 3x3 Conv layers stack to create a **5x5 effective receptive field**. This allows the AI to natively understand 2-hop spatial relationships, such as chain reactions, defensive positioning, and attack corridors, without needing to calculate the entire board state for every possible move.

## 2. State Encoding (The 10-Channel Input)
To feed the game board (a 17x17 grid) into the neural network, the AI translates the board into a 3D tensor of shape `17 x 17 x 10` (2890 total elements). Each of the 10 "channels" isolates a specific strategic signal (`Trainer.java`):

*   **Ch 0 (My Fill Level)**: How full my cells are (atoms / max capacity).
*   **Ch 1 (Enemy Fill Level)**: How full enemy cells are.
*   **Ch 2 (Pressure)**: Flags cells that are exactly 1 atom away from exploding.
*   **Ch 3 (Vacancy)**: How much room is left in a cell before it explodes.
*   **Ch 4 (Threat)**: Number of adjacent enemy critical (ready to explode) cells.
*   **Ch 5 (Opportunity)**: Number of adjacent enemy cells.
*   **Ch 6 (Chain Potential)**: Number of adjacent friendly critical cells (sets up chain reactions).
*   **Ch 7 (Territory)**: +1 for mine, -1 for enemy, 0 for neutral.
*   **Ch 8 (Cell Capacity)**: The maximum atoms a cell can hold (corners vs. edges vs. center).
*   **Ch 9 (Valid Move)**: Flags cells where the AI is legally allowed to play.

## 3. Training Process (`Trainer.java`)
The AI is trained using an asynchronous, multi-threaded worker system leveraging several advanced Reinforcement Learning techniques:

### A. Double Deep Q-Learning
Standard Q-Learning often overestimates the value of certain moves. The Evo AI uses two networks (`brain` and `targetBrain`). The `brain` selects the best action, but the `targetBrain` evaluates it. This results in much more stable training.

### B. Curriculum Training
The AI doesn't start by playing massive 8-player games. It gradually scales up the difficulty:
*   **Episodes 0-5,000**: 1v1 against the `Gemini3` bot.
*   **Episodes 5,001-15,000**: 1v3.
*   **Episodes 15,001+**: Full 1v7 chaotic games.

### C. Prioritized Experience Replay
Instead of learning from random past moves, the AI stores its experiences in a buffer and actively seeks out the most "surprising" or critical moments (where the target Q-value differed greatly from the predicted Q-value) to train on.

### D. Strategic Reward Shaping
The AI receives highly curated rewards to teach it the nuances of the game:
*   **Win/Loss**: +10,000 for winning, -2,000 for losing/suicide.
*   **Territory**: +30 for expanding territory, -50 for losing territory (strong punishment for loss).
*   **Building Pressure**: +20 for turning a normal cell into a critical cell.
*   **Defensive Save**: +150 for playing on a critical cell that was directly threatened by an enemy.
*   **Ignoring Threats**: -15 if it allows the enemy to build critical mass unchecked.
*(Note: Farmable rewards like territory are capped per game to prevent the AI from intentionally stalling games just to farm points).*

## 4. In-Game Execution (`BotLogicEvo.java`)
When it's the Evo AI's turn to play:
1.  It loads the trained weights from `evo_best_brain.dat`.
2.  It snapshots the board and generates the 10-channel input tensor.
3.  It runs a single forward pass through the Neural Network.
4.  The network outputs an array of 289 Q-values (one for each cell on the board).
5.  It masks out all invalid moves, and simply selects the valid move with the highest Q-value.
6.  If enabled, it can draw a heatmap overlay (`BrainVisualizerUI`) showing exactly which cells the neural network favored and which it ignored.
