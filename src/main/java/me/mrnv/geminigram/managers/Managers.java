package me.mrnv.geminigram.managers;

import me.mrnv.geminigram.managers.impl.*;

public class Managers
{
    public static final ConfigManager CONFIG = new ConfigManager();
    public static TelegramManager TELEGRAM = new TelegramManager();

    public static HistoryManager HISTORY;
    public static DatabaseManager DATABASE;
    public static SpamManager SPAM;
    public static ChanceManager CHANCE;
    public static LLMManager MODELS;
    public static GeminiManager GEMINI;

    public static void init()
    {
        HISTORY = new HistoryManager();
        DATABASE = new DatabaseManager();
        SPAM = new SpamManager();
        CHANCE = new ChanceManager();
        GEMINI = new GeminiManager();
        MODELS = new LLMManager();

        GEMINI.start();
    }
}
