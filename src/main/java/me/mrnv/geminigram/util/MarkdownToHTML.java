package me.mrnv.geminigram.util;

import org.intellij.markdown.IElementType;
import org.intellij.markdown.MarkdownElementTypes;
import org.intellij.markdown.ast.ASTNode;
import org.intellij.markdown.flavours.MarkdownFlavourDescriptor;
import org.intellij.markdown.flavours.gfm.GFMFlavourDescriptor;
import org.intellij.markdown.html.GeneratingProvider;
import org.intellij.markdown.html.HtmlGenerator;
import org.intellij.markdown.html.TransparentInlineHolderProvider;
import org.intellij.markdown.parser.LinkMap;
import org.intellij.markdown.parser.MarkdownParser;

import java.util.HashMap;
import java.util.Map;

public class MarkdownToHTML
{
    private static final MarkdownFlavourDescriptor FLAVOUR = new GFMFlavourDescriptor();
    private static final MarkdownParser PARSER = new MarkdownParser( FLAVOUR );
    private static final GeneratingProvider TRANSPARENT = new TransparentInlineHolderProvider();
    private static final HtmlGenerator.DefaultTagRenderer RENDERER =
            new HtmlGenerator.DefaultTagRenderer(
                    ( astNode, charSequence, charSequences ) -> charSequences,
                    false
            );

    public static String convert( String markdown )
    {
        ASTNode parsed = PARSER.buildMarkdownTreeFromString( markdown );

        Map< IElementType, GeneratingProvider > providers =
                new HashMap<>(
                        FLAVOUR.createHtmlGeneratingProviders(
                                LinkMap.Builder.buildLinkMap( parsed, markdown ),
                                null
                        )
                );

        providers.put( MarkdownElementTypes.MARKDOWN_FILE, TRANSPARENT );
        providers.put( MarkdownElementTypes.PARAGRAPH, TRANSPARENT );

        return new HtmlGenerator( markdown, parsed, providers, false )
                .generateHtml( RENDERER );
    }
}
