package me.mrnv.geminigram.common;

public record TelegramBotEntry( String apiKey,
                                String[] askCommands, String[] instructionCommands, String[] chanceCommands )
{
}
