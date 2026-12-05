package me.mrnv.geminigram.managers.impl;

import com.pengrad.telegrambot.Callback;
import com.pengrad.telegrambot.TelegramBot;
import com.pengrad.telegrambot.UpdatesListener;
import com.pengrad.telegrambot.model.*;
import com.pengrad.telegrambot.model.request.ChatAction;
import com.pengrad.telegrambot.model.request.ParseMode;
import com.pengrad.telegrambot.model.request.ReplyParameters;
import com.pengrad.telegrambot.request.*;
import com.pengrad.telegrambot.response.*;
import me.mrnv.geminigram.common.Attachment;
import me.mrnv.geminigram.common.AttachmentType;
import me.mrnv.geminigram.common.SpamType;
import me.mrnv.geminigram.common.TelegramBotEntry;
import me.mrnv.geminigram.managers.Managers;
import me.mrnv.geminigram.util.MarkdownToHTML;
import me.mrnv.geminigram.util.Utils;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BiConsumer;

public class TelegramManager
{
    // in seconds
    private static final int MAX_AUDIO_DURATION = 300;
    private static final int MAX_VIDEO_DURATION = 30;

    private final List< TelegramBotEntry > startlist = new ArrayList<>();
    private final List< TelegramBot > bots = new ArrayList<>();

    public void addBot( TelegramBotEntry entry )
    {
        startlist.add( entry );
    }

    public void start()
    {
        boolean reactToImages = Managers.CONFIG.getBool( "telegram.reactToImages" );
        boolean reactToVideos = Managers.CONFIG.getBool( "telegram.reactToVideos" );
        boolean reactToAudio = Managers.CONFIG.getBool( "telegram.reactToAudio" );
        boolean reactToReplies = Managers.CONFIG.getBool( "telegram.reactToReplies" );

        for( TelegramBotEntry entry : startlist )
        {
            try
            {
                TelegramBot bot = new TelegramBot( entry.apiKey() );
                GetMeResponse me = bot.execute( new GetMe() );
                if( !me.isOk() )
                    throw new IllegalStateException( "GetMe returned invalid response, error code " + me.errorCode() );

                List< String > ask = Arrays.asList( entry.askCommands() );
                List< String > instruction = Arrays.asList( entry.instructionCommands() );
                List< String > chance = Arrays.asList( entry.chanceCommands() );

                String startcmd = "/start@" + me.user().username();

                bot.setUpdatesListener( updates ->
                {
                    for( Update update : updates )
                    {
                        // check if we were kicked from a group
                        if( update.myChatMember() != null )
                        {
                            ChatMemberUpdated member = update.myChatMember();
                            if( member.chat() == null || member.newChatMember() == null ) continue;

                            ChatMember.Status status = member.newChatMember().status();
                            if( status == ChatMember.Status.kicked || status == ChatMember.Status.left )
                            {
                                // remove all information about the chat from the database
                                Managers.DATABASE.remove( me.user().id(), member.chat().id(), true );
                            }
                            else if( status == ChatMember.Status.member )
                            {
                                try
                                {
                                    String text = getHelpText( entry );
                                    bot.execute( new SendMessage( member.chat().id(), text ) );
                                }
                                catch( Throwable ignored ) {}
                            }
                        }
                        else if( update.message() != null )
                        {
                            Message message = update.message();
                            if( message.from() == null || message.chat() == null ) continue;

                            // check if the message came from a (super)group
                            Chat chat = message.chat();
                            if( chat.type() == Chat.Type.group ||
                                chat.type() == Chat.Type.supergroup )
                            {
                                User from = message.from();

                                String text;
                                if( message.photo() != null || message.video() != null || message.audio() != null )
                                    text = message.caption();
                                else
                                    text = message.text();

                                String[] split = text == null ? null : text.split( " " );

                                // start
                                if( text != null && text.startsWith( startcmd ) )
                                {
                                    try
                                    {
                                        String help = getHelpText( entry );
                                        bot.execute( new SendMessage( chat.id(), help ) );
                                    }
                                    catch( Throwable ignored ) {}

                                    continue;
                                }

                                // instruction command handling
                                if( text != null && checkCommand( me, split, instruction ) )
                                {
                                    try
                                    {
                                        String finalText1 = text;
                                        bot.execute( new GetChatMember( chat.id(), from.id() ),
                                                new Callback< GetChatMember, GetChatMemberResponse >()
                                                {
                                                    @Override
                                                    public void onResponse( GetChatMember request, GetChatMemberResponse response )
                                                    {
                                                        if( !response.isOk() || response.chatMember() == null ) return;

                                                        ChatMember.Status status = response.chatMember().status();
                                                        boolean admin = status == ChatMember.Status.creator || status == ChatMember.Status.administrator;
                                                        if( status == ChatMember.Status.administrator )
                                                        {
                                                            // this is null for creators of the group as they have all permissions
                                                            // check for an actual admin permission
                                                            if( !response.chatMember().canDeleteMessages() )
                                                                admin = false;
                                                        }

                                                        if( !admin && message.senderChat() != null )
                                                            admin = chat.id().equals( message.senderChat().id() );

                                                        if( !admin )
                                                        {
                                                            reply( bot, "Only admins can set instructions", message );
                                                            return;
                                                        }

                                                        String[] split = finalText1.split( " " );
                                                        if( split.length == 1 )
                                                        {
                                                            Managers.DATABASE.remove( me.user().id(), chat.id(), false );
                                                            reply( bot, "Instructions cleared, not responding anymore", message );
                                                        }
                                                        else
                                                        {
                                                            split = Arrays.copyOfRange( split, 1, split.length );

                                                            String instructions = String.join( " ", split );

                                                            if( instructions.length() < 1000 )
                                                            {
                                                                try
                                                                {
                                                                    Managers.DATABASE.putInstructions( me.user().id(), chat.id(), instructions.getBytes( StandardCharsets.UTF_8 ) );
                                                                    reply( bot, "Instructions set", message );
                                                                }
                                                                catch( Throwable ignored )
                                                                {
                                                                    reply( bot, "Error", message );
                                                                }
                                                            }
                                                            else
                                                            {
                                                                reply( bot, "Instructions must be shorter than 1000 characters", message );
                                                            }
                                                        }
                                                    }

                                                    @Override
                                                    public void onFailure( GetChatMember request, IOException e ) {}
                                                }
                                        );
                                    }
                                    catch( Throwable ignored ) {}

                                    continue;
                                }

                                // chance command handling
                                if( text != null && checkCommand( me, split, chance ) )
                                {
                                    try
                                    {
                                        String finalText1 = text;
                                        bot.execute( new GetChatMember( chat.id(), from.id() ),
                                                new Callback< GetChatMember, GetChatMemberResponse >()
                                                {
                                                    @Override
                                                    public void onResponse( GetChatMember request, GetChatMemberResponse response )
                                                    {
                                                        if( !response.isOk() || response.chatMember() == null ) return;

                                                        ChatMember.Status status = response.chatMember().status();
                                                        boolean admin = status == ChatMember.Status.creator || status == ChatMember.Status.administrator;
                                                        if( status == ChatMember.Status.administrator )
                                                        {
                                                            // this is null for creators of the group as they have all permissions
                                                            // check for an actual admin permission
                                                            if( !response.chatMember().canDeleteMessages() )
                                                                admin = false;
                                                        }

                                                        if( !admin && message.senderChat() != null )
                                                            admin = chat.id().equals( message.senderChat().id() );

                                                        if( !admin )
                                                        {
                                                            reply( bot, "Only admins can change the reaction chance\nCurrent reaction chance is %d%%".formatted(
                                                                    Managers.DATABASE.getChance( me.user().id(), chat.id() )
                                                            ), message );
                                                            return;
                                                        }

                                                        String[] split = finalText1.split( " " );
                                                        if( split.length == 1 )
                                                        {
                                                            reply( bot, "Usage: %s [0-100]\nCurrent reaction chance is %d%%".formatted(
                                                                    split[ 0 ],
                                                                    Managers.DATABASE.getChance( me.user().id(), chat.id() )
                                                            ), message );
                                                        }
                                                        else
                                                        {
                                                            try
                                                            {
                                                                int val = Integer.parseInt( split[ 1 ] );
                                                                if( val < 0 || val > 100 )
                                                                    reply( bot, "Invalid value provided", message );
                                                                else
                                                                {
                                                                    Managers.DATABASE.setChance( me.user().id(), chat.id(), val );
                                                                    reply( bot, "Set reaction chance to %d%%".formatted( val ), message );
                                                                }
                                                            }
                                                            catch( Throwable e )
                                                            {
                                                                if( e instanceof NumberFormatException )
                                                                    reply( bot, "Invalid value provided", message );
                                                                else
                                                                {
                                                                    e.printStackTrace();
                                                                    reply( bot, "Unknown error occurred", message );
                                                                }
                                                            }
                                                        }
                                                    }

                                                    @Override
                                                    public void onFailure( GetChatMember request, IOException e ) {}
                                                }
                                        );
                                    }
                                    catch( Throwable ignored ) {}

                                    continue;
                                }

                                // check whether we should reply
                                byte[] instructions = Managers.DATABASE.getInstructions( me.user().id(), chat.id() );
                                if( instructions == null ) continue;

                                boolean textcmd = text != null && checkCommand( me, split, ask );
                                if( textcmd )
                                {
                                    if( split.length == 1 )
                                        text = null;
                                    else
                                    {
                                        split = Arrays.copyOfRange( split, 1, split.length );
                                        text = String.join( " ", split );
                                    }
                                }

                                if( reactToReplies && isReplyingToUs( message, me ) )
                                    textcmd = true;

                                boolean hasimage = reactToImages && message.mediaGroupId() == null &&
                                        ( message.photo() != null || ( isReplyingToUs( message, me ) && message.sticker() != null ) );

                                if( hasimage )
                                {
                                    Object attachment = message.photo();
                                    if( attachment == null )
                                        attachment = message.sticker();

                                    if( attachment instanceof Sticker sticker )
                                    {
                                        // ignore animated stickers
                                        if( sticker.isAnimated() || sticker.isVideo() )
                                            continue;
                                    }

                                    if( !Managers.SPAM.check( me.user().id(), chat.id(), SpamType.IMAGES ) ) continue;
                                    if( !textcmd && !Managers.CHANCE.check( me.user().id(), chat.id() ) ) continue;

                                    String finalText2 = text;
                                    downloadAttachment( bot, attachment, ( bytes, mimetype ) ->
                                    {
                                        Managers.GEMINI.reply( bot, me, message, finalText2, instructions,
                                                new Attachment( AttachmentType.IMAGE, bytes, mimetype ) );
                                    } );

                                    continue;
                                }

                                boolean hasvideo = reactToVideos && message.mediaGroupId() == null &&
                                        ( message.video() != null || message.videoNote() != null );

                                if( hasvideo )
                                {
                                    Object attachment = message.video();
                                    if( attachment == null )
                                        attachment = message.videoNote();

                                    boolean check = false;
                                    if( attachment instanceof Video video )
                                        check = ( video.duration() <= MAX_VIDEO_DURATION );
                                    else if( attachment instanceof VideoNote videonote )
                                        check = ( videonote.duration() != null && videonote.duration() <= MAX_VIDEO_DURATION );

                                    if( check )
                                    {
                                        if( !Managers.SPAM.check( me.user().id(), chat.id(), SpamType.VIDEOS ) ) continue;
                                        if( !textcmd && !Managers.CHANCE.check( me.user().id(), chat.id() ) ) continue;

                                        String finalText2 = text;
                                        downloadAttachment( bot, attachment, ( bytes, mimetype ) ->
                                        {
                                            Managers.GEMINI.reply( bot, me, message, finalText2, instructions,
                                                    new Attachment( AttachmentType.VIDEO, bytes, mimetype ) );
                                        } );
                                    }
                                    else if( textcmd )
                                    {
                                        String response = "Videos that are longer than %d second(s) are not accepted.".formatted(
                                                MAX_VIDEO_DURATION
                                        );

                                        reply( bot, response, message );
                                    }

                                    continue;
                                }

                                boolean hasaudio = reactToAudio && ( message.audio() != null || message.voice() != null );
                                if( hasaudio )
                                {
                                    Object attachment = message.audio();
                                    if( attachment == null )
                                        attachment = message.voice();

                                    boolean check = false;
                                    if( attachment instanceof Audio audio )
                                        check = ( audio.duration() != null && audio.duration() <= MAX_AUDIO_DURATION );
                                    else if( attachment instanceof Voice voice )
                                        check = ( voice.duration() != null && voice.duration() <= MAX_AUDIO_DURATION );

                                    if( check )
                                    {
                                        if( !Managers.SPAM.check( me.user().id(), chat.id(), SpamType.AUDIO ) ) continue;
                                        if( !textcmd && !Managers.CHANCE.check( me.user().id(), chat.id() ) ) continue;

                                        String finalText2 = text;
                                        downloadAttachment( bot, attachment, ( bytes, mimetype ) ->
                                        {
                                            Managers.GEMINI.reply( bot, me, message, finalText2, instructions,
                                                    new Attachment( AttachmentType.AUDIO, bytes, mimetype ) );
                                        } );
                                    }
                                    else if( textcmd )
                                    {
                                        String response = "Audio files that are longer than %d second(s) are not accepted.".formatted(
                                                MAX_AUDIO_DURATION
                                        );

                                        reply( bot, response, message );
                                    }

                                    continue;
                                }

                                if( textcmd && ( text != null || message.replyToMessage() != null ) )
                                {
                                    if( !Managers.SPAM.check( me.user().id(), chat.id(), SpamType.TEXT ) ) continue;

                                    if( text == null )
                                        text = "";

                                    sendTyping( bot, chat );
                                    Managers.GEMINI.reply( bot, me, message, text, instructions, null );
                                }
                            }
                            else if( chat.type() == Chat.Type.Private )
                            {
                                try
                                {
                                    bot.execute( new SendMessage( chat.id(), "This bot works only in groups" ) );
                                }
                                catch( Throwable ignored ) {}
                            }
                        }
                    }

                    return UpdatesListener.CONFIRMED_UPDATES_ALL;
                }, e ->
                {
                    // dont care
                } );

                bots.add( bot );
            }
            catch( Throwable e )
            {
                throw new RuntimeException( "Failed to start Telegram bot", e );
            }
        }
    }

    public void shutdown()
    {
        for( TelegramBot bot : bots )
        {
            try
            {
                bot.removeGetUpdatesListener();
            }
            catch( Throwable ignored ) {}

            try
            {
                bot.shutdown();
            }
            catch( Throwable ignored ) {}
        }
    }

    public void reply( TelegramBot bot, String text, Message message )
    {
        List< String > chunks = Utils.splitChunks( text, 4050 );
        int replyid = -1; // if there will be 2 chunks and history is enabled

        for( int i = 0; i < chunks.size(); i++ )
        {
            try
            {
                String chunk = chunks.get( i );

                SendMessage send;

                try
                {
                    send = new SendMessage( message.chat().id(), MarkdownToHTML.convert( chunk ) )
                            .parseMode( ParseMode.HTML );
                }
                catch( Throwable ignored )
                {
                    send = new SendMessage( message.chat().id(), chunk )
                            .parseMode( ParseMode.MarkdownV2 );
                }

                // only reply to someone when sending the first chunk
                // other chunks will be sent as normal messages
                boolean reply = i == 0;

                if( reply )
                    send.setReplyParameters( new ReplyParameters( message.messageId() ) );

                if( Managers.HISTORY.isEnabled() && reply ) // save other person's message only once
                {
                    String username = getUserName( message );
                    String msgtext = message.text();
                    if( msgtext == null )
                        msgtext = "";

                    Managers.HISTORY.add( message, username, msgtext, -1, false ); // -1 will be ignored
                }

                SendResponse response = bot.execute( send );

                if( !response.isOk() )
                {
                    // send without markdown
                    send = new SendMessage( message.chat().id(), cleanResponse( chunk ) );

                    if( reply )
                        send.setReplyParameters( new ReplyParameters( message.messageId() ) );

                    response = bot.execute( send );
                }

                if( response.isOk() && response.message() != null )
                {
                    Managers.HISTORY.add( response.message(), "model", response.message().text(), replyid, true );
                    replyid = response.message().messageId();
                }
            }
            catch( Throwable ignored ) {}
        }
    }

    private String cleanResponse( String text )
    {
        String ret = text;
        if( ret.startsWith( "*" ) )
            ret = ret.substring( 1 );

        if( ret.endsWith( "*" ) )
            ret = ret.substring( 0, ret.length() - 1 );

        ret = ret.replace( "* *", " " );

        return ret;
    }

    private boolean downloadAttachment( TelegramBot bot, Object attachment, BiConsumer< byte[], String > callback )
    {
        try
        {
            String fileid = null;
            String mimetype = null;

            // we will be checking the duration of video and audio attachments here again
            // because someone can reply to a message with an attachment and use /ask

            if( attachment instanceof PhotoSize[] photos )
            {
                // find the biggest photo
                PhotoSize pick = photos[ 0 ];
                for( PhotoSize photo : photos )
                {
                    if( photo.width() > pick.width() )
                        pick = photo;
                }

                fileid = pick.fileId();
                mimetype = "image/jpeg";
            }
            else if( attachment instanceof Sticker sticker )
            {
                fileid = sticker.fileId();
                mimetype = "image/webp";
            }
            else if( attachment instanceof Video video )
            {
                // limit to mp4 videos only
                if( video.mimeType() == null || !"video/mp4".equals( video.mimeType() ) )
                    return false;

                if( video.duration() > MAX_VIDEO_DURATION )
                    return false;

                fileid = video.fileId();
                mimetype = video.mimeType();
            }
            else if( attachment instanceof VideoNote videonote )
            {
                if( videonote.duration() == null || videonote.duration() > MAX_VIDEO_DURATION )
                    return false;

                fileid = videonote.fileId();
                mimetype = "video/mp4";
            }
            else if( attachment instanceof Audio audio )
            {
                // mp3 and ogg files only
                if( audio.mimeType() == null )
                    return false;

                if( !"audio/mpeg".equals( audio.mimeType() ) && !"audio/ogg".equals( audio.mimeType() ) )
                    return false;

                if( audio.duration() == null || audio.duration() > MAX_AUDIO_DURATION )
                    return false;

                fileid = audio.fileId();

                mimetype = audio.mimeType();
                if( mimetype.endsWith( "mpeg" ) )
                    mimetype = "audio/mp3";
            }
            else if( attachment instanceof Voice voice )
            {
                if( voice.duration() == null || voice.duration() > MAX_AUDIO_DURATION )
                    return false;

                fileid = voice.fileId();
                mimetype = "audio/ogg";
            }

            // shouldnt happen
            if( fileid == null ) return false;

            String finalMimetype = mimetype;
            bot.execute( new GetFile( fileid ),
                    new Callback< GetFile, GetFileResponse >()
                    {
                        @Override
                        public void onResponse( GetFile request, GetFileResponse response )
                        {
                            if( !response.isOk() || response.file() == null ) return;

                            try
                            {
                                String url = bot.getFullFilePath( response.file() );

                                try( HttpClient client = HttpClient.newHttpClient() )
                                {
                                    HttpRequest httpreq = HttpRequest.newBuilder()
                                            .GET()
                                            .uri( URI.create( url ) )
                                            .build();

                                    HttpResponse< byte[] > httpres = client.send( httpreq, HttpResponse.BodyHandlers.ofByteArray() );
                                    if( httpres.statusCode() == 200 )
                                    {
                                        byte[] bytes = httpres.body();
                                        callback.accept( bytes, finalMimetype );
                                    }
                                }
                            }
                            catch( Throwable ignored ) {}
                        }

                        @Override
                        public void onFailure( GetFile request, IOException e ) {}
                    }
            );
        }
        catch( Throwable ignored )
        {
            return false;
        }

        return true;
    }

    // this method should not be used normally because it is not async
    public Attachment getAttachment( TelegramBot bot, Message message )
    {
        try
        {
            Object attachment = null;

            if( message.photo() != null )
                attachment = message.photo();
            else if( message.sticker() != null )
                attachment = message.sticker();
            else if( message.audio() != null )
                attachment = message.audio();
            else if( message.voice() != null )
                attachment = message.voice();
            else if( message.video() != null )
                attachment = message.video();

            if( attachment == null ) return null;

            CountDownLatch latch = new CountDownLatch( 1 );
            AtomicReference< Attachment > ret = new AtomicReference<>();

            BiConsumer< byte[], String > callback = ( bytes, mimetype ) ->
            {
                AttachmentType type = AttachmentType.IMAGE;

                if( mimetype.startsWith( "video" ) )
                    type = AttachmentType.VIDEO;
                else if( mimetype.startsWith( "audio" ) )
                    type = AttachmentType.AUDIO;

                ret.set( new Attachment( type, bytes, mimetype ) );
                latch.countDown();
            };

            if( !downloadAttachment( bot, attachment, callback ) )
                return null;

            // wait 10 seconds for the attachment to download
            if( latch.await( 10, TimeUnit.SECONDS ) )
                return ret.get();
        }
        catch( Throwable ignored ) {}

        return null;
    }

    public void sendTyping( TelegramBot bot, Chat chat )
    {
        try
        {
            bot.execute( new SendChatAction( chat.id(), ChatAction.typing ),
                    new Callback< SendChatAction, BaseResponse >()
                    {
                        @Override
                        public void onResponse( SendChatAction request, BaseResponse response ) {}

                        @Override
                        public void onFailure( SendChatAction request, IOException e ) {}
                    }
            );
        }
        catch( Throwable ignored ) {}
    }

    private boolean checkCommand( GetMeResponse me, String[] split, List< String > commands )
    {
        for( String cmd : commands )
        {
            String cmduser = "%s@%s".formatted( cmd, me.user().username() );

            if( split[ 0 ].equalsIgnoreCase( cmd ) || split[ 0 ].equalsIgnoreCase( cmduser ) )
                return true;
        }

        return false;
    }

    private String getHelpText( TelegramBotEntry entry )
    {
        return """
                Available commands for this bot:
                
                %s - send a prompt to Gemini
                %s - set instructions (chat admins only) (don't provide anything to clear instructions)
                %s - set the bot's attachment reaction chance (chat admins only)
                
                The bot will be inactive in this chat without instructions set."""
                .formatted( listCommands( entry.askCommands() ),
                        listCommands( entry.instructionCommands() ),
                        listCommands( entry.chanceCommands() ) );
    }

    private String listCommands( String[] commands )
    {
        return String.join( ", ", commands ).replaceFirst(
                "(?s)(.*), ", "$1 or "
        );
    }

    private boolean isReplyingToUs( Message message, GetMeResponse me )
    {
        // dont respond if someone is just quoting us
        if( message.replyToMessage() != null && message.quote() == null )
        {
            Message replied = message.replyToMessage();
            return replied.from() != null && replied.from().id().equals( me.user().id() );
        }

        return false;
    }

    public String getUserName( Message message )
    {
        if( message.senderChat() != null )
            return message.senderChat().title();
        else if( message.from() != null )
        {
            User user = message.from();

            if( user.username() != null && !user.username().isEmpty() )
                return "@" + user.username();

            if( user.firstName() != null )
                return user.firstName();

            return "";
        }

        return null;
    }
}
