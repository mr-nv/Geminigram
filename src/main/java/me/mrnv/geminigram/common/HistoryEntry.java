package me.mrnv.geminigram.common;

public record HistoryEntry( long messageId, int replyId, String user, String message,
                            Attachment attachment, long removalTime, boolean isFromBot )
{
}
