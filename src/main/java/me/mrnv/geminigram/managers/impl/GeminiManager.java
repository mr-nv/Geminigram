package me.mrnv.geminigram.managers.impl;

import com.google.common.collect.ImmutableList;
import com.google.genai.Client;
import com.google.genai.types.*;
import com.pengrad.telegrambot.TelegramBot;
import com.pengrad.telegrambot.model.Message;
import com.pengrad.telegrambot.response.GetMeResponse;
import me.mrnv.geminigram.Main;
import me.mrnv.geminigram.common.*;
import me.mrnv.geminigram.managers.Managers;
import me.mrnv.geminigram.util.OpenRouterAPI;
import me.mrnv.geminigram.util.Utils;
import org.jetbrains.annotations.Nullable;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedList;
import java.util.List;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ThreadLocalRandom;

public class GeminiManager extends Thread
{
    private final String API_KEY = Managers.CONFIG.getString( "gemini.apiKey" );

    private final String[] textmodels = Managers.CONFIG.getArray( "gemini.text.models" );
    private final String[] imagemodels = Managers.CONFIG.getArray( "gemini.images.models" );
    private final String[] videomodels = Managers.CONFIG.getArray( "gemini.videos.models" );
    private final String[] audiomodels = Managers.CONFIG.getArray( "gemini.audio.models" );

    private final String textthink = Managers.CONFIG.getString( "gemini.text.thinking.enabled" );
    private final String imagethink = Managers.CONFIG.getString( "gemini.images.thinking.enabled" );
    private final String videothink = Managers.CONFIG.getString( "gemini.videos.thinking.enabled" );
    private final String audiothink = Managers.CONFIG.getString( "gemini.audio.thinking.enabled" );

    private final String textbudget = Managers.CONFIG.getString( "gemini.text.thinking.budget" );
    private final String imagebudget = Managers.CONFIG.getString( "gemini.images.thinking.budget" );
    private final String videobudget = Managers.CONFIG.getString( "gemini.videos.thinking.budget" );
    private final String audiobudget = Managers.CONFIG.getString( "gemini.audio.thinking.budget" );

    private final String textlevel = Managers.CONFIG.getString( "gemini.text.thinking.level" );
    private final String imagelevel = Managers.CONFIG.getString( "gemini.images.thinking.level" );
    private final String videolevel = Managers.CONFIG.getString( "gemini.videos.thinking.level" );
    private final String audiolevel = Managers.CONFIG.getString( "gemini.audio.thinking.level" );

    private final boolean textsearch = Managers.CONFIG.getBool( "gemini.text.webSearch" );
    private final boolean imagesearch = Managers.CONFIG.getBool( "gemini.images.webSearch" );
    private final boolean videosearch = Managers.CONFIG.getBool( "gemini.videos.webSearch" );
    private final boolean audiosearch = Managers.CONFIG.getBool( "gemini.audio.webSearch" );

    private final BlockingQueue< Runnable > queue = new LinkedBlockingQueue<>();

    public GeminiManager()
    {
        try
        {
            for( Model model : getClient().models.list( null ) )
            {
                if( model.name().isEmpty() ) continue;

                String name = model.name().get();
                boolean canthink = model.thinking().isPresent();

                int slash = name.indexOf( '/' );
                if( slash != -1 )
                    name = name.substring( slash + 1 );

                try
                {
                    LLM.valueOf( name );
                }
                catch( Throwable ignored )
                {
                    // model not found, add it at runtime
                    // unfortunately this API does not return the limits
                    LLM.addRuntimeLLM( new LLM( name, 100000, 100000, canthink, 0 ) );
                }
            }
        }
        catch( Throwable e )
        {
            throw new RuntimeException( "GeminiManager initialization failed. Is your Gemini API key valid?", e );
        }
    }

    @Override
    public void run()
    {
        long lastcall = 0;

        while( !Main.SHUTDOWN )
        {
            try
            {
                Runnable task = queue.take();
                long diff = 600 - ( System.currentTimeMillis() - lastcall );
                if( diff > 0 )
                    Utils.sleep( diff );

                lastcall = System.currentTimeMillis();

                task.run();
            }
            catch( Throwable ignored ) { ignored.printStackTrace(); }
        }
    }

    public void reply( TelegramBot bot, GetMeResponse me, Message message, String text,
                       byte[] instructions, @Nullable Attachment attachment )
    {
        queue.add( () -> internal( bot, me, message, text, instructions, attachment, null ) );
    }

    private void internal( TelegramBot bot, GetMeResponse me, Message message, String text,
                           byte[] instructions, @Nullable Attachment attachment,
                           @Nullable LLMRates ratelimiter )
    {
        String[] models = null;
        SpamType spamtype = null;

        String user = Managers.TELEGRAM.getUserName( message );
        List< HistoryEntry > history = Managers.HISTORY.get( message );

        if( message.replyToMessage() != null )
        {
            Message replied = message.replyToMessage();
            if( history.stream().noneMatch( entry -> entry.messageId() == replied.messageId() ) )
            {
                Attachment repliedattach = Managers.TELEGRAM.getAttachment( bot, replied );
                if( repliedattach != null )
                {
                    models = switch( repliedattach.type() )
                    {
                        case IMAGE -> imagemodels;
                        case VIDEO -> videomodels;
                        case AUDIO -> audiomodels;
                    };

                    spamtype = switch( repliedattach.type() )
                    {
                        case IMAGE -> SpamType.IMAGES;
                        case VIDEO -> SpamType.VIDEOS;
                        case AUDIO -> SpamType.AUDIO;
                    };
                }

                String replieduser = Managers.TELEGRAM.getUserName( replied );
                boolean frombot = replied.from().id().equals( me.user().id() );

                history.add( new HistoryEntry( -1, -1,
                        replieduser, replied.text(), repliedattach, -1,
                        frombot
                ) );

                Managers.HISTORY.add( replied, replieduser, replied.text(), -1, frombot );
            }
        }

        if( models == null )
        {
            if( attachment == null )
            {
                models = textmodels;
                spamtype = SpamType.TEXT;
            }
            else
            {
                models = switch( attachment.type() )
                {
                    case IMAGE -> imagemodels;
                    case VIDEO -> videomodels;
                    case AUDIO -> audiomodels;
                };

                spamtype = switch( attachment.type() )
                {
                    case IMAGE -> SpamType.IMAGES;
                    case VIDEO -> SpamType.VIDEOS;
                    case AUDIO -> SpamType.AUDIO;
                };
            }
        }

        boolean canretry = ratelimiter == null;
        List< LLMRates > list;
        if( ratelimiter == null )
        {
            // get available models, then get a random model
            list = Managers.MODELS.getAvailableModels( models );
            if( list == null ) return;

            ratelimiter = list.get( ThreadLocalRandom.current().nextInt( list.size() ) );
        }
        else
        {
            list = null;
        }

        LLM model = ratelimiter.getModel();

        AttachmentType attach = attachment != null ? attachment.type() : null;

        boolean think = model.isCanThink();
        if( think )
            think = shouldThink( attach );

        // force thinking
        if( attachment == null && model.equals( LLM.GEMINI_2_5_FLASH ) )
            think = true;
        
        // cant disable thinking for Gemini 2.5 Pro
        if( model.equals( LLM.GEMINI_2_5_PRO ) )
            think = true;

        // disable thinking for text only prompts using Gemini 2.5 Flash Lite
        if( attachment == null && model.equals( LLM.GEMINI_2_5_FLASH_LITE ) )
            think = false;

        SpamType finalSpamtype = spamtype;

        try
        {
            // text prompts already send the typing action
            if( attach != null || !canretry )
                Managers.TELEGRAM.sendTyping( bot, message.chat() );

            boolean websearch = shouldSearchWeb( attach );

            if( model.getCode().startsWith( "open:" ) )
            {
                String openmodel = model.getCode().substring( 5 );

                LLMRates finalRatelimiter1 = ratelimiter;
                OpenRouterAPI.sendPrompt( instructions, openmodel, user, text, attachment, history, websearch )
                        .thenAccept( ( response ) ->
                        {
                            if( response == null ) // fail
                            {
                                if( canretry )
                                {
                                    finalRatelimiter1.decreaseCount( 1 );
                                    list.remove( finalRatelimiter1 );

                                    if( !list.isEmpty() )
                                    {
                                        LLMRates random = list.get( ThreadLocalRandom.current().nextInt( list.size() ) );
                                        queue.add( () -> internal( bot, me, message, text, instructions, attachment, random ) );
                                    }
                                }
                                else if( attachment == null )
                                    Managers.TELEGRAM.reply( bot, "Response generation failed after 2 attempts", message );
                            }
                            else
                            {
                                Managers.SPAM.forceUpdateTime( me.user().id(), message.chat().id(), finalSpamtype );

                                String send = response;
                                if( Managers.CONFIG.getBool( "telegram.debug" ) )
                                {
                                    send += "\n\n%s - %d - %d".formatted(
                                            model.getCode(), list != null ? list.size() : -1,
                                            history == null ? -1 : history.size()
                                    );
                                }

                                Managers.TELEGRAM.reply( bot, send, message );
                            }
                        } );

                return;
            }

            ratelimiter.setTime( System.currentTimeMillis() );
            ratelimiter.increaseCount( 1 );

            try( Client client = getClient() )
            {
                ImmutableList< SafetySetting > safety = ImmutableList.of(
                        SafetySetting.builder()
                                .category( HarmCategory.Known.HARM_CATEGORY_HARASSMENT )
                                .threshold( HarmBlockThreshold.Known.BLOCK_NONE )
                                .build(),
                        SafetySetting.builder()
                                .category( HarmCategory.Known.HARM_CATEGORY_HATE_SPEECH )
                                .threshold( HarmBlockThreshold.Known.BLOCK_NONE )
                                .build(),
                        SafetySetting.builder()
                                .category( HarmCategory.Known.HARM_CATEGORY_CIVIC_INTEGRITY )
                                .threshold( HarmBlockThreshold.Known.BLOCK_NONE )
                                .build()
                );

                Content inst = Content.fromParts(
                        Part.fromText( new String( instructions, StandardCharsets.UTF_8 ) )
                );

                List< Part > parts = makeParts( user, text, attachment );

                ThinkingConfig.Builder thinking = ThinkingConfig.builder();
                if( model.equals( LLM.GEMINI_2_5_FLASH ) || model.equals( LLM.GEMINI_2_5_FLASH_LITE ) ||
                    model.equals( LLM.GEMINI_2_5_PRO ) )
                {
                    int budget = getThinkingBudget( think, model, attach );
                    thinking = thinking.thinkingBudget( budget );
                }
                else
                {
                    ThinkingLevel.Known level = getThinkingLevel( think, model, attach );
                    thinking = thinking.thinkingLevel( level );
                }

                List< Content > content = new LinkedList<>();
                if( history != null )
                {
                    for( HistoryEntry entry : history )
                    {
                        String historymsg = entry.message();
                        String historyuser = entry.user();
                        if( entry.isFromBot() )
                            historyuser = null;

                        List< Part > historypart = makeParts( historyuser, historymsg, entry.attachment() );
                        if( !historypart.isEmpty() )
                        {
                            if( historyuser == null )
                                historyuser = "model";
                            else
                                historyuser = "user";

                            content.add(
                                    Content.builder()
                                            .role( historyuser )
                                            .parts( historypart )
                                            .build()
                            );
                        }
                    }
                }

                content.add( Content.fromParts( parts.toArray( new Part[ 0 ] ) ) );

                GenerateContentConfig.Builder cfg = GenerateContentConfig.builder()
                        .thinkingConfig( thinking )
                        .candidateCount( 1 )
                        .systemInstruction( inst )
                        .safetySettings( safety );

                if( websearch )
                {
                    // im not sure if this actually works
                    Tool searchtool = Tool.builder()
                            .googleSearch( GoogleSearch.builder().build() )
                            .build();

                    cfg.tools( searchtool );
                }

                CompletableFuture< GenerateContentResponse > future =
                        client.async.models.generateContent( model.getCode(), content, cfg.build() );

                LLMRates finalRatelimiter = ratelimiter;
                future.exceptionally( e ->
                {
                    if( canretry )
                    {
                        finalRatelimiter.decreaseCount( 1 );
                        list.remove( finalRatelimiter );

                        if( !list.isEmpty() )
                        {
                            Utils.sleep( 20000L );

                            LLMRates random = list.get( ThreadLocalRandom.current().nextInt( list.size() ) );
                            queue.add( () -> internal( bot, me, message, text, instructions, attachment, random ) );
                        }
                    }
                    else if( attachment == null )
                        Managers.TELEGRAM.reply( bot, "Response generation failed after 2 attempts", message );

                    return null;
                } ).thenAccept( response ->
                {
                    if( response == null ) return;

                    String send = response.text();
                    if( send == null )
                    {
                        if( attachment != null ) return;

                        send = "Empty response";
                    }

                    Managers.SPAM.forceUpdateTime( me.user().id(), message.chat().id(), finalSpamtype );

                    if( Managers.CONFIG.getBool( "telegram.debug" ) )
                    {
                        send += "\n\n%s - %d - %d".formatted(
                                model.getCode(), list != null ? list.size() : -1,
                                history == null ? -1 : history.size()
                        );
                    }

                    Managers.TELEGRAM.reply( bot, send, message );
                } );
            }
        }
        catch( Throwable e )
        {
            Managers.TELEGRAM.reply( bot, "Error: " + e.getMessage(), message );
        }
    }

    private Client getClient()
    {
        return Client.builder()
                .apiKey( API_KEY )
                .vertexAI( false )
                .httpOptions( HttpOptions.builder().apiVersion( "v1" ).build() )
                .build();
    }

    private boolean shouldThink( @Nullable AttachmentType attachment )
    {
        String str;
        if( attachment == null )
            str = textthink;
        else
        {
            str = switch( attachment )
            {
                case IMAGE -> imagethink;
                case VIDEO -> videothink;
                case AUDIO -> audiothink;
            };
        }

        return switch( str )
        {
            case "true" -> true;
            case "random" -> ThreadLocalRandom.current().nextBoolean();
            default -> false; // and case "false"
        };
    }

    private int getThinkingBudget( boolean shouldthink, LLM model, @Nullable AttachmentType attachment )
    {
        if( !shouldthink ) return 0; // dont think

        String value;
        if( attachment == null )
            value = textbudget;
        else
        {
            value = switch( attachment )
            {
                case IMAGE -> imagebudget;
                case VIDEO -> videobudget;
                case AUDIO -> audiobudget;
            };
        }

        if( "auto".equalsIgnoreCase( value ) )
            return -1;

        try
        {
            int ret = Integer.parseInt( value );
            if( ret < -1 )
                ret = -1;
            else if( ret > 0 )
                ret = Math.max( ret, model.getMinimumThinkingBudget() );

            return ret;
        }
        catch( Throwable ignored )
        {
            return -1;
        }
    }

    private ThinkingLevel.Known getThinkingLevel( boolean shouldthink, LLM model, AttachmentType attachment )
    {
        if( !shouldthink )
        {
            // dont think
            return model.equals( LLM.GEMINI_3_1_PRO )
                    ? ThinkingLevel.Known.LOW
                    : ThinkingLevel.Known.MINIMAL;
        }

        String value;
        if( attachment == null )
            value = textlevel;
        else
        {
            value = switch( attachment )
            {
                case IMAGE -> imagelevel;
                case VIDEO -> videolevel;
                case AUDIO -> audiolevel;
            };
        }

        ThinkingLevel.Known ret;

        if( "random".equalsIgnoreCase( value ) )
        {
            int random = ThreadLocalRandom.current().nextInt( 4 );

            ret = switch( random )
            {
                case 0 -> ThinkingLevel.Known.MINIMAL;
                case 1 -> ThinkingLevel.Known.LOW;
                case 2 -> ThinkingLevel.Known.MEDIUM;
                default -> ThinkingLevel.Known.HIGH;
            };
        }
        else
        {
            ret = switch( value )
            {
                case "minimal" -> ThinkingLevel.Known.MINIMAL;
                case "low" -> ThinkingLevel.Known.LOW;
                case "medium" -> ThinkingLevel.Known.MEDIUM;
                default -> ThinkingLevel.Known.HIGH;
            };
        }

        // gemini 3.1 pro doesnt support minimal thinking
        if( ret == ThinkingLevel.Known.MINIMAL && model.equals( LLM.GEMINI_3_1_PRO ) )
            ret = ThinkingLevel.Known.LOW;

        // gemma 4 only supports minimal and high thinking levels
        if( model.equals( LLM.GEMMA_4_26B ) || model.equals( LLM.GEMMA_4_31B ) )
        {
            if( ret == ThinkingLevel.Known.LOW )
                ret = ThinkingLevel.Known.MINIMAL;
            else if( ret == ThinkingLevel.Known.MEDIUM )
                ret = ThinkingLevel.Known.HIGH;
        }

        return ret;
    }

    private boolean shouldSearchWeb( @Nullable AttachmentType attachment )
    {
        if( attachment == null ) return textsearch;

        return switch( attachment )
        {
            case IMAGE -> imagesearch;
            case VIDEO -> videosearch;
            case AUDIO -> audiosearch;
        };
    }

    private List< Part > makeParts( String user, String text, @Nullable Attachment attachment )
    {
        List< Part > parts = new ArrayList<>();

        if( text == null )
            text = "";

        // user being null means that this message is coming from the bot
        if( user != null )
            text = "[%s]: %s".formatted( user, text );

        if( !text.isEmpty() )
            parts.add( Part.fromText( text ) );

        if( attachment != null )
            parts.add( Part.fromBytes( attachment.bytes(), attachment.mimetype() ) );

        return parts;
    }
}
