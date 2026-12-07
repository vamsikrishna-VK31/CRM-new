package com.crmnew.invoices;

import java.awt.Font;
import java.awt.FontFormatException;
import java.awt.font.FontRenderContext;
import java.awt.font.LineBreakMeasurer;
import java.awt.font.TextAttribute;
import java.awt.font.TextLayout;
import java.io.IOException;
import java.io.InputStream;
import java.text.AttributedString;
import java.text.BreakIterator;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

/** Shapes invoice text with deterministic, bundled fonts before handing geometry to PDF. */
final class InvoiceTextLayout {
    private static final FontRenderContext CONTEXT = new FontRenderContext(null, true, true);
    private static final Pattern GRAPHEMES = Pattern.compile("\\X");
    private static final String REPLACEMENT = "\uFFFD";
    private static final Font LATIN = load("NotoSans-Regular.ttf");
    private static final Font TELUGU = load("NotoSansTelugu-Regular.ttf");
    private static final Font DEVANAGARI = load("NotoSansDevanagari-Regular.ttf");

    private InvoiceTextLayout() {}

    record Row(String text, TextLayout layout) {
        float height() {
            return layout == null ? 8f : Math.max(16f, layout.getAscent() + layout.getDescent() + 2);
        }
    }

    record Body(List<Row> rows, boolean unsupported) {}

    static Body wrap(List<String> paragraphs, float width, float fontSize) {
        List<Row> rows = new ArrayList<>();
        boolean unsupported = false;
        for (String paragraph : paragraphs) {
            for (String input : paragraph.split("\\R", -1)) {
                String line = clean(input);
                if (line.isBlank()) {
                    rows.add(new Row("", null));
                    continue;
                }
                StringBuilder visual = new StringBuilder();
                List<Integer> bounds = new ArrayList<>();
                List<Integer> visualBounds = new ArrayList<>();
                List<Font> clusterFonts = new ArrayList<>();
                bounds.add(0);
                visualBounds.add(0);
                var clusters = GRAPHEMES.matcher(line);
                while (clusters.find()) {
                    String cluster = clusters.group();
                    Font preferred = fontFor(cluster);
                    for (int offset = 0; offset < cluster.length();) {
                        int cp = cluster.codePointAt(offset);
                        if (isJoiner(cp) || preferred.canDisplay(cp)) {
                            visual.appendCodePoint(cp);
                        } else {
                            // Keep original Unicode in ActualText; mark the unsupported glyph in print.
                            visual.append(REPLACEMENT);
                            unsupported = true;
                        }
                        offset += Character.charCount(cp);
                    }
                    clusterFonts.add(preferred);
                    bounds.add(clusters.end());
                    visualBounds.add(visual.length());
                }
                AttributedString attributed = new AttributedString(visual.toString());
                attributed.addAttribute(TextAttribute.KERNING, TextAttribute.KERNING_ON);
                for (int i = 0, j; i < clusterFonts.size(); i = j) {
                    Font font = clusterFonts.get(i);
                    j = i + 1;
                    while (j < clusterFonts.size() && clusterFonts.get(j) == font) j++;
                    attributed.addAttribute(TextAttribute.FONT, font.deriveFont(fontSize),
                        visualBounds.get(i), visualBounds.get(j));
                }
                var measurer = new LineBreakMeasurer(attributed.getIterator(),
                    BreakIterator.getLineInstance(Locale.ROOT), CONTEXT);

                for (int start = 0, end; start < clusterFonts.size(); start = end) {
                    int suggested = measurer.nextOffset(width);
                    end = start + 1;
                    while (end < clusterFonts.size() && visualBounds.get(end + 1) <= suggested) end++;
                    // Java 21's grapheme break iterator may separate a virama from the following letter.
                    // A newline must not change an Indic conjunct into two unshaped character groups.
                    while (end > start + 1 && unsafeBoundary(line, bounds.get(end))) end--;
                    while (end < clusterFonts.size() && unsafeBoundary(line, bounds.get(end))) end++;
                    int offset = visualBounds.get(end);
                    TextLayout layout = measurer.nextLayout(width, offset, false);
                    if (measurer.getPosition() != offset) {
                        layout = new TextLayout(attributed.getIterator(null, visualBounds.get(start), offset), CONTEXT);
                        measurer.setPosition(offset);
                    }
                    rows.add(new Row(line.substring(bounds.get(start), bounds.get(end)).strip(), layout));
                }
            }
        }
        return new Body(List.copyOf(rows), unsupported);
    }

    private static boolean unsafeBoundary(String text, int offset) {
        if (offset >= text.length()) return false;
        int before = text.codePointBefore(offset);
        int after = text.codePointAt(offset);
        return before == 0x094D || before == 0x0C4D || isJoiner(before) || isJoiner(after);
    }

    private static Font fontFor(String cluster) {
        if (cluster.codePoints().anyMatch(cp -> Character.UnicodeScript.of(cp) == Character.UnicodeScript.TELUGU))
            return TELUGU;
        if (cluster.codePoints().anyMatch(cp -> Character.UnicodeScript.of(cp) == Character.UnicodeScript.DEVANAGARI))
            return DEVANAGARI;
        return LATIN;
    }

    private static boolean isJoiner(int codePoint) {
        return codePoint == 0x200C || codePoint == 0x200D;
    }

    private static String clean(String input) {
        StringBuilder clean = new StringBuilder();
        input.codePoints().forEach(cp -> {
            int type = Character.getType(cp);
            if (cp == '\t') clean.append(' ');
            else if (type == Character.SURROGATE) clean.append(REPLACEMENT);
            else if (type != Character.CONTROL && (type != Character.FORMAT || isJoiner(cp))) clean.appendCodePoint(cp);
        });
        return clean.toString();
    }

    private static Font load(String filename) {
        try (InputStream file = InvoiceTextLayout.class.getResourceAsStream("/invoice-fonts/" + filename)) {
            if (file == null) throw new IOException("Missing bundled invoice font " + filename);
            return Font.createFont(Font.TRUETYPE_FONT, file);
        } catch (IOException | FontFormatException e) {
            throw new IllegalStateException("Could not load bundled invoice font", e);
        }
    }
}
