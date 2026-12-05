package me.mrnv.geminigram.managers.impl;

import com.pengrad.telegrambot.model.Message;
import lombok.Getter;
import me.mrnv.geminigram.common.HistoryEntry;
import me.mrnv.geminigram.managers.Managers;

import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;

public class HistoryManager
{
    @Getter private boolean enabled = Managers.CONFIG.getBool( "history.enabled" );
    private long maxMessages = Managers.CONFIG.getLong( "history.maxMessages" );
    private long lifetime = Managers.CONFIG.getLong( "history.lifetime" );

    private final Map< Long, List< HistoryEntry > > history =
            new ConcurrentHashMap<>();

    private long cleanuptime = 0;

    public HistoryManager()
    {
        if( !Managers.CONFIG.getBool( "telegram.reactToReplies" ) )
            enabled = false;

        if( !enabled ) return;

        if( maxMessages < 4 )
            maxMessages = 4;

        if( lifetime <= 0 )
            enabled = false;
        else
            lifetime = TimeUnit.MINUTES.toMillis( lifetime );
    }

    public void add( Message message, String user, String text, int replyid, boolean frombot )
    {
        if( !enabled ) return;
        if( text == null ) return;

        long chatid = message.chat().id();
        int messageid = message.messageId();

        if( message.replyToMessage() != null )
            replyid = message.replyToMessage().messageId();

        synchronized( history )
        {
            if( !history.containsKey( chatid ) )
                history.put( chatid, Collections.synchronizedList( new ArrayList<>() ) );

            List< HistoryEntry > entries = history.get( chatid );
            if( findMessage( entries, messageid ) != null )
            {
                // this message has already been added
                return;
            }

            HistoryEntry entry = new HistoryEntry( messageid, replyid, user, text, null,
                    System.currentTimeMillis() + lifetime, frombot );

            entries.addFirst( entry );

            // cleanup all old messages
            if( System.currentTimeMillis() > cleanuptime )
            {
                Iterator< Long > it = history.keySet().iterator();

                while( it.hasNext() )
                {
                    long chat = it.next();

                    List< HistoryEntry > messages = history.get( chat );
                    messages.removeIf( msg -> System.currentTimeMillis() >= msg.removalTime() );

                    if( messages.isEmpty() )
                        it.remove();
                }

                cleanuptime = System.currentTimeMillis() + 60000; // 1 minute
            }
        }
    }

    public List< HistoryEntry > get( Message message )
    {
        if( !enabled || message.replyToMessage() == null ) return new ArrayList<>();

        long chatid = message.chat().id();
        int lookup = message.replyToMessage().messageId();

        synchronized( history )
        {
            // chat not yet recorded
            if( !history.containsKey( chatid ) )
                return new ArrayList<>();

            List< HistoryEntry > ret = new ArrayList<>();
            List< HistoryEntry > entries = history.get( chatid );

            Iterator< HistoryEntry > it = entries.iterator();

            while( it.hasNext() )
            {
                HistoryEntry entry = it.next();
                if( System.currentTimeMillis() >= entry.removalTime() )
                {
                    it.remove();
                    continue;
                }

                if( entry.messageId() == lookup )
                {
                    if( ret.size() < maxMessages )
                        ret.addFirst( entry );
                    else
                        break;

                    lookup = entry.replyId();
                    if( lookup == -1 ) break;
                }
            }

            return ret;
        }
    }

    private HistoryEntry findMessage( List< HistoryEntry > entries, int messageid )
    {
        return entries.stream()
                .filter( entry -> entry.messageId() == messageid )
                .findFirst()
                .orElse( null );
    }
}
