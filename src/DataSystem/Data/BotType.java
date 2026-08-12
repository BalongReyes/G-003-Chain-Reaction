package DataSystem.Data;

/**
 * Identifies which bot-logic implementation a Player uses.
 * Assign this in the Player enum constants to control AI behaviour
 * without touching any other file.
 */
public enum BotType {
    /** No bot logic — used for human players or the Dead pseudo-player. */
    NONE(null),
    /** Original BotLogicGemini (NegaMax, depth 4, 500 ms). */
    GEMINI("ManagerSystem.Handlers.HandlerBotLogic.BotLogicGemini"),
    /**
     * BotLogicClaude (NegaMax + Zobrist TT + strategic evaluator, depth 5, 800 ms).
     */
    CLAUDE("ManagerSystem.Handlers.HandlerBotLogic.BotLogicClaude"),
    /**
     * BotLogicGemini2 (MCTS + UCT + Heuristic Rollouts, completely new method).
     */
    GEMINI2("ManagerSystem.Handlers.HandlerBotLogic.BotLogicGemini2"),
    /**
     * BotLogicGemini3 (Lazy SMP + PVS + Multi-threading, ultimate method).
     */
    GEMINI3("ManagerSystem.Handlers.HandlerBotLogic.BotLogicGemini3"),
    /**
     * BotLogicClaude2 (Lazy SMP + PVS + Superior evaluation, Gemini3-killer).
     */
    CLAUDE2("ManagerSystem.Handlers.HandlerBotLogic.BotLogicClaude2"),
    /**
     * BotLogicGemini4 (Humanized Macro-Strategy, Anti-Bait, Cluster Analysis).
     */
    GEMINI4("ManagerSystem.Handlers.HandlerBotLogic.BotLogicGemini4"),
    /**
     * BotLogicEvo (Machine Learning Neural Network Bot trained via Genetic Algorithm).
     */
    EVO("ManagerSystem.Handlers.HandlerBotLogic.BotLogicEvo");

    private final String className;

    BotType(String className) {
        this.className = className;
    }

    public String getClassName() {
        return className;
    }
}
