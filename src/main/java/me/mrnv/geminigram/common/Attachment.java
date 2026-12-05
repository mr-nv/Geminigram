package me.mrnv.geminigram.common;

public record Attachment( AttachmentType type, byte[] bytes, String mimetype )
{
}
