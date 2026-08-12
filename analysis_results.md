# Evo Training System — Full Audit

## 1. Neural Network Architecture

**File:** [NeuralNet.java](file:///d:/Java/G-003-Chain-Reaction/src/MachineLearningSystem/NeuralNet.java)

| Component | Details |
|---|---|
| **Conv2D Layer** | 8 filters, 3×3 kernel, 4 input channels → 17×17×8 = **2312** output |
| **FC Layers** | `2312 → 768 → 512 → 289` |
| **Hidden Activation** | Leaky ReLU (α=0.01) |
| **Output Activation** | Linear (raw Q-values) — ✅ correct for DQN |
| **Weight Init** | He initialization `sqrt(2/fan_in)` — ✅ correct for ReLU |
| **Gradient Clipping** | Deltas clamped to [-1, 1], weights/biases clamped to [-10, 10] — ✅ prevents explosion |

**Input encoding** (1156 = 17×17×4 channels per cell):
| Channel | Meaning |
|---|---|
| 0 | My atom present (0/1) |
| 1 | Enemy atom present (0/1) |
| 2 | Atom count / 4.0 |
| 3 | Max atoms (capped at 5) / 4.0 |

**Output:** 289 = 17×17 Q-values, one per grid position.

### ✅ Architecture Verdict: Solid

The Conv2D → FC pipeline is appropriate for spatial board games. The conv layer captures local spatial patterns (adjacency/near-explosion threats), and the FC layers handle global strategic reasoning.

> [!NOTE]
> The conv layer backward pass correctly propagates deltas back through the conv layer to the FC layers.

---

## 2. Simulation Board vs Training Board vs Main Game

### Cell Types in the Game

Your game has **14 cell types**. Here is how each one is handled in the simulation boards:

| Cell Type | Main Game Behavior | FastSimulationBoard | FastTrainingBoard | Status |
|---|---|---|---|---|
| **CellNormal** | Standard explosion rules | ✅ via default `getSide()` | ✅ via default `getSide()` | ✅ OK |
| **CellSpace** | Excluded (not playable) | ✅ Filtered out | ✅ Filtered out | ✅ OK |
| **CellCannon** | Explodes to `CannonTarget` if set, else normal sides | ✅ Line 95-103 | ✅ Line 101-109 | ✅ OK |
| **CellTeleport** | Explodes to sides + teleport target | ✅ Line 109-115 | ✅ Line 115-121 | ✅ OK |
| **CellBlackHole** | maxAtoms = 999,999 (never explodes), supports diagonals | ✅ `maxAtomsArr[i] = 999_999` | ✅ `maxAtomsArr[i] = 999_999` | ✅ OK |
| **CellShield** | Shield ownership blocks/damages | ✅ Full shield logic | ✅ Full shield logic | ✅ OK |
| **CellMirror** | Syncs atoms to paired mirrors, maxAtoms=4 | ⚠️ **NOT SIMULATED** | ⚠️ **NOT SIMULATED** | 🔴 **BUG** |
| **CellCross** | Just a normal cell variant | ✅ (treated as default) | ✅ (treated as default) | ✅ OK |
| **CellPortal** | Visual only, sides determined by `setSide()` | ✅ (treated as default) | ✅ (treated as default) | ✅ OK |
| **CellSpecial** | maxAtoms=1 (always) | ✅ (via `updateMaxAtoms` from ManagerAtoms) | ✅ | ✅ OK |
| **CellSpecialPortal** | Visual only, sides from `setSide()` | ✅ (treated as default) | ✅ (treated as default) | ✅ OK |
| **CellSidePortal** | Visual only, sides from `setSide()` | ✅ (treated as default) | ✅ (treated as default) | ✅ OK |
| **CellMoveable** | Right-click moves cell to a new position | ❌ **NOT SIMULATED** | ❌ **NOT SIMULATED** | 🟡 **Minor** |
| **CellNoEntry** | Blocks entry from one direction | ❌ **NOT SIMULATED** | ❌ **NOT SIMULATED** | 🟡 **Minor** |

> [!WARNING]
> ### 🔴 CellMirror — NOT simulated
> **CellMirror** is a significant gameplay mechanic. When an atom is added to a Mirror cell, all paired mirror cells **also** receive that atom via `confirmAddAtoms`. When a mirror cell explodes, all its paired mirrors **also explode** via `setPop()`.
> 
> Both `FastSimulationBoard` and `FastTrainingBoard` completely ignore this syncing behavior. Mirror cells are treated as normal 4-neighbor cells with maxAtoms=4. This means:
> - The AI never learns that placing on a mirror affects multiple cells simultaneously
> - Explosion chain predictions through mirrors are wrong
> - If the current map uses mirrors, training will learn incorrect game physics

> [!NOTE]
> ### 🟡 CellMoveable & CellNoEntry — Minor gaps
> - **CellMoveable**: The right-click movement is a player interaction mechanic. Since the training uses left-click-equivalent (add atom) moves only, this is acceptable for training.
> - **CellNoEntry**: Blocks entry from a specific direction. The explosion targets are pre-computed from `getSide()` at board construction time, so this should already be handled correctly IF `getSide()` returns `null` for the blocked direction. However, CellNoEntry doesn't override `tickPopReady()`, meaning explosions still go in all directions — the NoEntry only affects **incoming** adjacency, not outgoing explosions. Since the boards iterate `IDDirection.values()` for explosion targets, and side cells are set up properly, this should be fine.

---

## 3. Simulation Logic Comparison

### 3a. `getValidMoveIndices()` — ✅ Correct
Both boards replicate the main game's `validateClickAddAtom()` logic:
- Empty/Dead cells → valid
- Saturated cells → valid only if player has atoms there
- maxAtoms-1 cells → valid only if player has atoms there
- Shield cells → blocked for non-owners

### 3b. `applyMoveIdx()` — Explosion Chain

| Aspect | Main Game | SimBoard / TrainingBoard | Match? |
|---|---|---|---|
| Atom added, check explosion | `confirmAddAtoms` → `setPop` | `atoms[i]++`, check `>= maxA` | ✅ |
| Dead atom claiming | `replaceAll(player)` | `atomMaskArr = (1 << p.ordinal())` | ✅ |
| Dead atom on explosion (no ownership) | `replaceAllThenAdd(Player.Dead)` | `atomMaskArr = (1 << Dead.ordinal())` | ✅ |
| Explosion queue BFS | `addFutureAtoms` → `processFutureAtoms` (tick-based) | BFS queue with `head/tail` (instant) | ✅ Equivalent |
| Explosion limit | None (visual tick-based) | `600` iterations cap | ✅ Reasonable |

> [!IMPORTANT]
> ### Key Difference: FastTrainingBoard vs FastSimulationBoard explosion scoring
> 
> **FastSimulationBoard** (used by the main game's bot):
> - `vAtoms < maxA - 1`: Adds atom, keeps existing mask with `|=` (line 328)
> 
> **FastTrainingBoard** (used for training):
> - `vAtoms < maxA - 1`: Adds atom, **replaces mask entirely** with `= (1 << popPlayer.ordinal())` (line 348), and sets owner to popPlayer (line 349)
> 
> This is a **bug** in `FastTrainingBoard`. When a non-critical atom lands on a cell that isn't at max-1, the SimBoard correctly appends the player's bit to the existing mask, while the TrainingBoard replaces the entire mask with only the exploding player. This means multi-player atom ownership information is lost during training explosions.

---

## 4. Trainer Logic

**File:** [Trainer.java](file:///d:/Java/G-003-Chain-Reaction/src/MachineLearningSystem/Trainer.java)

### 4a. DQN Implementation

| Component | Implementation | Assessment |
|---|---|---|
| **Algorithm** | Deep Q-Learning with Target Network | ✅ |
| **Replay Buffer** | 50,000 capacity, uniform random sampling | ✅ |
| **Epsilon** | 1.0 → 0.05, decay 0.9995 per episode | ✅ |
| **Gamma** | 0.99 | ✅ |
| **Learning Rate** | 0.001 | ✅ |
| **Batch Size** | 64 | ✅ |
| **Target Net Update** | Every 100 episodes (hard copy) | ✅ |
| **Best Brain Update** | Every 1000 episodes | ✅ |

### 4b. Self-Play Setup

The Evo trains as **Player1** against **7 opponents** (Player2-8). Opponents use `bestBrain` (a snapshot of a previous good network) with 5% epsilon, or `BotLogicGemini3Training` if configured.

> [!WARNING]
> ### 🔴 Win History Tracking is INVERTED
> 
> The `winHistory` tracks wins from the **BestBrain's perspective**, not the training brain's:
> - Line 180: `winHistory.add(true)` — labeled "Evo died → BestBrain WIN" ✅ correct label
> - Line 189: `winHistory.add(false)` — labeled "Enemies died → BestBrain LOSS" ✅ correct label
> - Line 276: `winHistory.add(false)` — labeled "Evo wins → BestBrain LOSS" ✅ correct label
> - Line 280: `winHistory.add(true)` — labeled "Enemy wins → BestBrain WIN" ✅ correct label
> 
> The labels are consistent! The winHistory is tracking **BestBrain win rate** (opponents), which is actually useful for measuring training progress. When the win rate (from BestBrain perspective) drops, it means the training brain is improving. This is actually fine, just non-obvious.

### 4c. Reward Shaping

| Event | Reward | Assessment |
|---|---|---|
| Win | +10,000 | ✅ |
| Loss / Suicide | -2,000 | ✅ |
| Timeout (2000 moves) | -100 penalty | ✅ |
| Explosion triggered | +100 | ✅ |
| Near-critical (maxA - 1) | +40 | ✅ |
| Capture enemy atoms | +100 + atoms×25 (TrainingBoard) | ✅ |
| Claim dead atoms | +20 | ✅ |
| Shield claim (own) | -100 | Reasonable |
| Shield attack (enemy) | -10 | Reasonable |
| Elimination bonus | +2500 per enemy eliminated | ✅ |
| Speed penalty | -1 per move | ✅ |

### 4d. Training Batch (`trainBatch`)

```
For each experience in batch:
  1. Forward pass → get current Q-values
  2. Compute target: reward + gamma * max(targetBrain Q-values)  
  3. Clone current Q-values, replace only the action's Q with target
  4. Forward again (set activations), backward pass
```

> [!NOTE]
> This is standard DQN training. The double forward pass (lines 127, 142) is necessary because `backward()` uses `lastActivations`, so the activations must match the state being trained on.

---

## 5. Summary of Issues Found

### 🔴 Critical Bugs

| # | Issue | Location | Impact |
|---|---|---|---|
| 1 | **CellMirror not simulated** — Mirror atom syncing and explosion syncing completely missing | [FastSimulationBoard](file:///d:/Java/G-003-Chain-Reaction/src/MachineLearningSystem/FastSimulationBoard.java), [FastTrainingBoard](file:///d:/Java/G-003-Chain-Reaction/src/MachineLearningSystem/FastTrainingBoard.java) | AI learns wrong physics on maps with mirrors |
| 2 | **FastTrainingBoard atom mask overwrite** — Line 348 uses `=` instead of `|=` for sub-critical explosions | [FastTrainingBoard.java#L348](file:///d:/Java/G-003-Chain-Reaction/src/MachineLearningSystem/FastTrainingBoard.java#L348) | Ownership info corrupted during training chains |

### 🟡 Minor Issues

| # | Issue | Location | Impact |
|---|---|---|---|
| 3 | `maxAtomsArr` for BlackHole is `999_999` but ManagerAtoms sets it to `6` | [ManagerAtoms.java#L81](file:///d:/Java/G-003-Chain-Reaction/src/ManagerSystem/Manager/ManagerCell/ManagerAtoms.java#L81) vs [FastSimulationBoard.java#L83](file:///d:/Java/G-003-Chain-Reaction/src/MachineLearningSystem/FastSimulationBoard.java#L83) | BlackHole **can** explode in game (at 6 atoms) but **never** in simulation (at 999,999). Check which is intended. |
| 4 | Input channel 3 normalizes `maxAtoms` as `min(maxAtoms, 5) / 4.0` — BlackHole will show as 1.25 regardless | [Trainer.java#L326](file:///d:/Java/G-003-Chain-Reaction/src/MachineLearningSystem/Trainer.java#L326) | Minor, the clamp at 5 prevents extreme values |
| 5 | Player count mismatch: `Player` has 10 values (Dead + 9 players), `TrainingPlayer` has 9 (Dead + 8) — ordinal mapping works only because ordinals 0-8 match | [Player.java](file:///d:/Java/G-003-Chain-Reaction/src/DataSystem/Data/Player.java) vs [TrainingPlayer.java](file:///d:/Java/G-003-Chain-Reaction/src/DataSystem/Data/TrainingPlayer.java) | Works correctly since training only uses Player1-8 |

### ✅ What's Working Well
- Neural network architecture (Conv2D + FC) is well-designed for spatial board reasoning
- DQN training loop is correctly implemented (target network, replay buffer, epsilon decay)
- Most cell types are properly simulated (Cannon, Teleport, Shield, Special, BlackHole)
- Reward shaping has good coverage of key game events
- BotLogicGemini3Training opponent is a strong minimax adversary with alpha-beta pruning + transposition table

---

## 6. Recommended Fixes

### Fix 1: FastTrainingBoard atom mask (line 348)
```diff
-                    atomMaskArr[adj] = (1 << popPlayer.ordinal());
-                    setCellOwner(adj, popPlayer);
+                    atomMaskArr[adj] |= (1 << popPlayer.ordinal());
+                    if (owners[adj] == null) setCellOwner(adj, popPlayer);
```
This aligns the TrainingBoard with the SimulationBoard behavior.

### Fix 2: CellMirror simulation
Add `instanceof CellMirror` handling in both board constructors to link mirror pairs, and modify `applyMoveIdx` to propagate atoms/explosions to paired mirrors.

### Fix 3: BlackHole maxAtoms consistency
Decide whether BlackHole should be `maxAtoms=6` (can explode, per ManagerAtoms) or `maxAtoms=999_999` (absorbs infinitely, per simulation). Make both sides consistent.
