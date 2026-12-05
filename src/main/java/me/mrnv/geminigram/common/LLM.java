package me.mrnv.geminigram.common;

import lombok.Getter;
import lombok.RequiredArgsConstructor;

import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.List;

@Getter
@RequiredArgsConstructor
public class LLM
{
    public static final LLM GEMINI_2_5_PRO =
            new LLM( "gemini-2.5-pro", 5, 100, true, 128 );

    public static final LLM GEMINI_2_5_FLASH =
            new LLM( "gemini-2.5-flash", 5, 20, true, 1 );

    public static final LLM GEMINI_2_5_FLASH_LITE =
            new LLM( "gemini-2.5-flash-lite", 10, 20, true, 512 );

    public static final LLM GEMINI_3_FLASH =
            new LLM( "gemini-3-flash-preview", 5, 20, true, 1 );

    public static final LLM GEMINI_3_1_FLASH_LITE =
            new LLM( "gemini-3.1-flash-lite", 15, 500, true, 1 );

    public static final LLM GEMINI_3_1_PRO =
            new LLM( "gemini-3.1-pro-preview", 5, 100, true, 1 ); // idk the real values

    public static final LLM GEMINI_3_5_FLASH =
            new LLM( "gemini-3.5-flash", 5, 20, true, 1 );

    public static final LLM GEMINI_3_5_FLASH_LITE =
            new LLM( "gemini-3.5-flash-lite", 15, 500, true, 0 );

    public static final LLM GEMINI_3_6_FLASH =
            new LLM( "gemini-3.6-flash", 5, 20, true, 0 );

    public static final LLM GEMINI_3_7_FLASH =
            new LLM( "gemini-3.7-flash", 5, 20, true, 0 );

    public static final LLM GEMINI_3_8_FLASH =
            new LLM( "gemini-3.8-flash", 5, 20, true, 0 );

    public static final LLM GEMMA_4_26B =
            new LLM( "gemma-4-26b-a4b-it", 30, 1500, true, 0 );

    public static final LLM GEMMA_4_31B =
            new LLM( "gemma-4-31b-it", 30, 1500, true, 0 );

    // models added in runtime, see GeminiManager's constructor
    private static final List< LLM > RUNTIME = new ArrayList<>();

    private final String code;
    private final int maxRequestsPerMinute;
    private final int maxRequestsPerDay;
    private final boolean canThink;
    private final int minimumThinkingBudget;

    @Override
    public boolean equals( Object obj )
    {
        if( !( obj instanceof LLM other ) ) return false;
        if( this == other ) return true;

        return this.code.equals( other.getCode() );
    }

    public static LLM valueOf( String model ) throws IllegalAccessException
    {
        for( Field field : LLM.class.getDeclaredFields() )
        {
            if( !Modifier.isStatic( field.getModifiers() ) ) continue;
            if( !field.getDeclaringClass().isAssignableFrom( LLM.class ) ) continue;

            field.setAccessible( true );
            LLM llm = ( LLM )field.get( null );
            if( llm.getCode().equals( model ) )
                return llm;
        }

        for( LLM llm : RUNTIME )
        {
            if( llm.getCode().equals( model ) )
                return llm;
        }

        throw new IllegalArgumentException( "No model with name " + model );
    }

    public static LLM[] values()
    {
        List< LLM > ret = new ArrayList<>( RUNTIME );

        for( Field field : LLM.class.getDeclaredFields() )
        {
            if( !Modifier.isStatic( field.getModifiers() ) ) continue;
            if( !field.getDeclaringClass().isAssignableFrom( LLM.class ) ) continue;

            field.setAccessible( true );

            try
            {
                LLM llm = ( LLM )field.get( null );

                ret.add( llm );
            }
            catch( Throwable ignored ) {}
        }

        return ret.toArray( new LLM[ 0 ] );
    }

    public static void addRuntimeLLM( LLM llm )
    {
        RUNTIME.add( llm );
    }
}
