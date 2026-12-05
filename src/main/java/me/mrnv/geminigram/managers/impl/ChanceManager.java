package me.mrnv.geminigram.managers.impl;

import me.mrnv.geminigram.common.SpamEntry;
import me.mrnv.geminigram.managers.Managers;

import java.util.*;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;

public class ChanceManager
{
    private static final long ADDTIME =
            TimeUnit.MINUTES.toMillis( 20L );

    private final Map< Long, List< SpamEntry > > timers =
            Collections.synchronizedMap( new HashMap<>() );

    public boolean check( long bot, long chat )
    {
        synchronized( timers )
        {
            int chance = Managers.DATABASE.getChance( bot, chat );
            if( chance == 0 ) return false;

            long time = System.currentTimeMillis();

            if( !timers.containsKey( bot ) )
                timers.put( bot, new ArrayList<>() );

            List< SpamEntry > entries = timers.get( bot );

            entries.removeIf(
                    entry -> time >= entry.getTime()
            );

            SpamEntry entry = entries.stream().filter( e -> e.getChat() == chat )
                    .findFirst()
                    .orElse( null );

            if( entry != null )
                entry.setTime( time + ADDTIME );
            else
            {
                // too much time has passed without a reaction from the bot
                entry = new SpamEntry( chat );
                entry.setTime( time + ADDTIME );
                entries.add( entry );

                return true;
            }

            return ( ThreadLocalRandom.current().nextInt( 100 ) + 1 ) <= chance;
        }
    }
}
