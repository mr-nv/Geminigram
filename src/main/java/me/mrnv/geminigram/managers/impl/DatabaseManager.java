package me.mrnv.geminigram.managers.impl;

import me.mrnv.geminigram.Main;
import me.mrnv.geminigram.managers.Managers;
import org.sqlite.SQLiteConfig;
import org.sqlite.SQLiteOpenMode;

import java.sql.*;

// database for storing instructions
public class DatabaseManager
{
    private final Connection connection;

    public DatabaseManager()
    {
        try
        {
            Class.forName( "org.sqlite.JDBC" );
        }
        catch( Throwable ignored )
        {
            throw new RuntimeException( "SQLite driver not loaded" );
        }

        try
        {
            SQLiteConfig config = new SQLiteConfig();
            config.setOpenMode( SQLiteOpenMode.FULLMUTEX );

            connection = DriverManager.getConnection( "jdbc:sqlite:instructions.db", config.toProperties() );
            connection.setAutoCommit( true );

            try( Statement statement = connection.createStatement() )
            {
                statement.execute( "CREATE TABLE IF NOT EXISTS instructions (chat LONG, bot LONG, data BLOB, PRIMARY KEY (chat, bot))" );
                statement.execute( "PRAGMA journal_mode = WAL;" );
            }

            if( !columnExists( "chance" ) )
            {
                Main.LOGGER.info( "Adding new 'chance' column to the database" );

                long chance = Math.clamp( Managers.CONFIG.getLong( "telegram.defaultChance" ), 0, 100 );

                try( Statement statement = connection.createStatement() )
                {
                    statement.execute(
                            "ALTER TABLE instructions ADD COLUMN chance INTEGER DEFAULT %d;".formatted( chance ) );
                }
            }
        }
        catch( Throwable e )
        {
            throw new RuntimeException( "Failed to initialize the database manager", e );
        }
    }

    public void putInstructions( long bot, long chat, byte[] value ) throws SQLException
    {
        synchronized( connection )
        {
            try( PreparedStatement update = connection.prepareStatement(
                    "UPDATE instructions SET data = ? WHERE chat = ? AND bot = ?" ) )
            {
                update.setBytes( 1, value );
                update.setLong( 2, chat );
                update.setLong( 3, bot );

                if( update.executeUpdate() == 0 )
                {
                    try( PreparedStatement insert = connection.prepareStatement(
                            "INSERT OR REPLACE INTO instructions (chat, bot, data) VALUES (?, ?, ?)" ) )
                    {
                        insert.setLong( 1, chat );
                        insert.setLong( 2, bot );
                        insert.setBytes( 3, value );
                        insert.executeUpdate();
                    }
                }
            }
        }
    }

    public byte[] getInstructions( long bot, long chat )
    {
        try
        {
            synchronized( connection )
            {
                try( PreparedStatement statement = connection.prepareStatement(
                        "SELECT data FROM instructions WHERE chat = ? AND bot = ?" ) )
                {
                    statement.setLong( 1, chat );
                    statement.setLong( 2, bot );
                    try( ResultSet set = statement.executeQuery() )
                    {
                        if( set.next() )
                            return set.getBytes( "data" );
                    }
                }
            }
        }
        catch( Throwable ignored ) {}

        return null;
    }

    public void remove( long bot, long chat, boolean full )
    {
        try
        {
            synchronized( connection )
            {
                if( full )
                {
                    try( PreparedStatement statement = connection.prepareStatement(
                            "DELETE FROM instructions WHERE chat = ? AND bot = ?" ) )
                    {
                        statement.setLong( 1, chat );
                        statement.setLong( 2, bot );
                        statement.executeUpdate();
                    }
                }
                else
                {
                    try( PreparedStatement statement = connection.prepareStatement(
                            "INSERT OR REPLACE INTO instructions (chat, bot, data) VALUES (?, ?, null)" ) )
                    {
                        statement.setLong( 1, chat );
                        statement.setLong( 2, bot );
                        statement.executeUpdate();
                    }
                }
            }
        }
        catch( Throwable ignored ) {}
    }

    public void setChance( long bot, long chat, int chance ) throws SQLException
    {
        synchronized( connection )
        {
            try( PreparedStatement update = connection.prepareStatement(
                    "UPDATE instructions SET chance = ? WHERE chat = ? AND bot = ?" ) )
            {
                update.setInt( 1, chance );
                update.setLong( 2, chat );
                update.setLong( 3, bot );

                if( update.executeUpdate() == 0 )
                {
                    try( PreparedStatement insert = connection.prepareStatement(
                            "INSERT OR REPLACE INTO instructions (chat, bot, chance) VALUES (?, ?, ?)" ) )
                    {
                        insert.setLong( 1, chat );
                        insert.setLong( 2, bot );
                        insert.setInt( 3, chance );
                        insert.executeUpdate();
                    }
                }
            }
        }
    }

    public int getChance( long bot, long chat )
    {
        try
        {
            synchronized( connection )
            {
                try( PreparedStatement statement = connection.prepareStatement(
                        "SELECT chance FROM instructions WHERE chat = ? AND bot = ?" ) )
                {
                    statement.setLong( 1, chat );
                    statement.setLong( 2, bot );
                    try( ResultSet set = statement.executeQuery() )
                    {
                        if( set.next() )
                            return set.getInt( "chance" );
                    }
                }
            }
        }
        catch( Throwable ignored ) {}

        return Math.clamp( Managers.CONFIG.getLong( "telegram.defaultChance" ), 0, 100 );
    }

    public void shutdown()
    {
        synchronized( connection )
        {
            try
            {
                if( !connection.isClosed() )
                    connection.close();
            }
            catch( Throwable ignored ) {}
        }
    }

    private boolean columnExists( String name ) throws SQLException
    {
        synchronized( connection )
        {
            try( PreparedStatement statement = connection.prepareStatement(
                    "PRAGMA table_info(instructions)" ) )
            {
                try( ResultSet set = statement.executeQuery() )
                {
                    while( set.next() )
                    {
                        String column = set.getString( "name" );
                        if( name.equals( column ) )
                            return true;
                    }
                }
            }

            return false;
        }
    }
}
