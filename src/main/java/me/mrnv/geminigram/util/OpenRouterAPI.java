package me.mrnv.geminigram.util;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import me.mrnv.geminigram.Main;
import me.mrnv.geminigram.common.Attachment;
import me.mrnv.geminigram.common.HistoryEntry;
import me.mrnv.geminigram.managers.Managers;
import org.jetbrains.annotations.Nullable;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Base64;
import java.util.List;
import java.util.concurrent.CompletableFuture;

public class OpenRouterAPI
{
    private static final String API_KEY = Managers.CONFIG.getString( "openrouterKey" );
    private static final HttpClient HTTPCLIENT = HttpClient.newHttpClient();
    private static final URI LINK = URI.create( "https://openrouter.ai/api/v1/chat/completions" );

    public static CompletableFuture< String > sendPrompt( byte[] instructions, String model, String user,
                                                          String text, @Nullable Attachment attachment,
                                                          List< HistoryEntry > history,
                                                          boolean websearch )
    {
        JsonArray messages = new JsonArray();

        // instructions
        {
            JsonObject el = new JsonObject();
            el.addProperty( "role", "system" );
            el.addProperty( "content", new String( instructions, StandardCharsets.UTF_8 ) );

            messages.add( el );
        }

        // history
        if( history != null )
        {
            for( HistoryEntry entry : history )
            {
                JsonObject el = new JsonObject();

                String entryuser = entry.user();
                if( entry.isFromBot() )
                {
                    el.addProperty( "role", "assistant" );
                    entryuser = null;
                }
                else
                    el.addProperty( "role", "user" );

                el.add( "content", makeContent( entryuser, entry.message(), entry.attachment() ) );
                messages.add( el );
            }
        }

        // prompt
        {
            JsonObject el = new JsonObject();
            el.addProperty( "role", "user" );
            el.add( "content", makeContent( user, text, attachment ) );
            messages.add( el );
        }

        JsonObject json = new JsonObject();
        json.addProperty( "model", model );
        json.addProperty( "service_tier", "flex" ); // attempt to save some money....
        json.addProperty( "max_completion_tokens", 4000 );
        json.add( "messages", messages );

        // restrict the response to text only
        {
            JsonArray modalities = new JsonArray();
            modalities.add( "text" );

            json.add( "modalities", modalities );
        }

        // tools (current date and web search/fetch)
        {
            JsonArray tools = new JsonArray();

            if( websearch )
            {
                // web search
                {
                    JsonObject tool = new JsonObject();
                    tool.addProperty( "type", "openrouter:web_search" );

                    {
                        JsonObject parameters = new JsonObject();

                        // engine settings
                        parameters.addProperty( "engine", "parallel" );
                        parameters.addProperty( "mode", "advanced" );

                        parameters.addProperty( "max_uses", 2 );
                        parameters.addProperty( "max_results", 8 );

                        tool.add( "parameters", parameters );
                    }

                    tools.add( tool );
                }

                // web fetch
                {
                    JsonObject tool = new JsonObject();
                    tool.addProperty( "type", "openrouter:web_fetch" );

                    {
                        JsonObject parameters = new JsonObject();
                        parameters.addProperty( "max_uses", 3 );
                        parameters.addProperty( "max_content_tokens", 10000 );

                        tool.add( "parameters", parameters );
                    }

                    tools.add( tool );
                }
            }

            // current date
            {
                JsonObject tool = new JsonObject();
                tool.addProperty( "type", "openrouter:datetime" );

                tools.add( tool );
            }

            json.add( "tools", tools );
        }

        HttpRequest request = HttpRequest.newBuilder()
                .uri( LINK )
                .header( "Authorization", "Bearer " + API_KEY )
                .header( "Content-Type", "application/json" )
                .header( "User-Agent", Main.PROGRAM + "/1.0" )
                .POST( HttpRequest.BodyPublishers.ofString( Main.GSON.toJson( json ), StandardCharsets.UTF_8 ) )
                .timeout( Duration.ofMinutes( 5L ) )
                .build();

        CompletableFuture< HttpResponse< String > > resp =
                HTTPCLIENT.sendAsync( request, HttpResponse.BodyHandlers.ofString() );

        return resp.handle( ( response, ex ) ->
        {
            if( ex != null || response.statusCode() != 200 ) return null;

            JsonObject jsonresp = Main.GSON.fromJson( response.body(), JsonObject.class );
            if( jsonresp.has( "choices" ) )
            {
                JsonArray choices = jsonresp.getAsJsonArray( "choices" );
                if( !choices.isEmpty() )
                {
                    JsonObject choice = choices.get( 0 ).getAsJsonObject();
                    if( choice.has( "message" ) && !choice.get( "message" ).isJsonNull() )
                    {
                        JsonObject msg = choice.get( "message" ).getAsJsonObject();
                        if( msg.has( "content" ) && !msg.get( "content" ).isJsonNull() )
                            return msg.get( "content" ).getAsString();
                    }
                }
            }

            return null;
        } );
    }

    private static JsonArray makeContent( String user, String text, Attachment attachment )
    {
        JsonArray content = new JsonArray();

        if( text == null )
            text = "";

        if( user != null )
            text = "[%s]: %s".formatted( user, text );

        // text
        {
            JsonObject prompt = new JsonObject();
            prompt.addProperty( "type", "text" );
            prompt.addProperty( "text", text );

            content.add( prompt );
        }

        if( attachment != null )
        {
            JsonObject prompt = new JsonObject();

            switch( attachment.type() )
            {
                case AUDIO:
                {
                    prompt.addProperty( "type", "input_audio" );

                    JsonObject input = new JsonObject();
                    {
                        input.addProperty( "data", Base64.getEncoder().encodeToString(
                                attachment.bytes()
                        ) );

                        String format = attachment.mimetype();
                        format = format.substring( format.indexOf( '/' ) + 1 );

                        input.addProperty( "format", format );
                    }

                    prompt.add( "input_audio", input );

                    break;
                }
                case VIDEO:
                {
                    prompt.addProperty( "type", "video_url" );

                    JsonObject videourl = new JsonObject();
                    videourl.addProperty( "url", "data:%s;base64,%s".formatted(
                            attachment.mimetype(),
                            Base64.getEncoder().encodeToString( attachment.bytes() )
                    ) );

                    prompt.add( "video_url", videourl );

                    break;
                }
                case IMAGE:
                {
                    prompt.addProperty( "type", "image_url" );

                    JsonObject imageurl = new JsonObject();
                    imageurl.addProperty( "url", "data:%s;base64,%s".formatted(
                            attachment.mimetype(),
                            Base64.getEncoder().encodeToString( attachment.bytes() )
                    ) );

                    prompt.add( "image_url", imageurl );

                    break;
                }
                default: throw new IllegalStateException( "Should not reach this" );
            }

            content.add( prompt );
        }

        return content;
    }
}
