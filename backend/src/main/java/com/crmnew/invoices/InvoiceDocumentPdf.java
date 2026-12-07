package com.crmnew.invoices;

import java.awt.geom.AffineTransform;
import java.awt.geom.PathIterator;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.zip.DeflaterOutputStream;

/**
 * Small, self-contained writer for this one document layout. Shapes from the JDK are emitted as
 * printable PDF paths: viewer font substitution and PDF glyph order do not affect Indic shaping.
 * An invisible text carrier with ActualText provides the original logical Unicode for each row.
 */
final class InvoiceDocumentPdf {
    private static final int PAGE_WIDTH = 595;
    private static final int PAGE_HEIGHT = 842;
    private static final int LEFT = 44;
    private static final int WIDTH = PAGE_WIDTH - 2 * LEFT;
    private static final int BOTTOM = 52;
    private static final HexFormat HEX = HexFormat.of().withUpperCase();

    private InvoiceDocumentPdf() {}

    static byte[] render(String title, String note, List<String> content) {
        var document = InvoiceTextLayout.wrap(content, WIDTH, 10.5f);
        var heading = InvoiceTextLayout.wrap(List.of("CRM-New   |   " + title), WIDTH, 16);
        var notes = InvoiceTextLayout.wrap(document.unsupported()
            ? List.of(note, "Some characters lack a print glyph. Refer to the saved invoice for the complete details.")
            : List.of(note), WIDTH, 9);
        float bodyTop = PAGE_HEIGHT - 38 - height(heading.rows()) - height(notes.rows()) - 16;
        List<List<InvoiceTextLayout.Row>> pages = paginate(document.rows(), bodyTop);
        List<byte[]> objects = new ArrayList<>();
        objects.add(ascii("<< /Type /Catalog /Pages 2 0 R /Lang (en) >>"));
        StringBuilder kids = new StringBuilder();
        for (int i = 0; i < pages.size(); i++) kids.append(4 + 2 * i).append(" 0 R ");
        objects.add(ascii("<< /Type /Pages /Kids [" + kids + "] /Count " + pages.size() + " >>"));
        objects.add(ascii("<< /Type /Font /Subtype /Type1 /BaseFont /Helvetica /Encoding /WinAnsiEncoding >>"));
        int i = 0;
        for (var page : pages) {
            objects.add(ascii("<< /Type /Page /Parent 2 0 R /MediaBox [0 0 " + PAGE_WIDTH + " " + PAGE_HEIGHT
                + "] /Resources << /Font << /F1 3 0 R >> >> /Contents " + (5 + 2 * i) + " 0 R >>"));
            StringBuilder commands = new StringBuilder("0.06 0.09 0.16 rg\n");
            float top = writeRows(commands, heading.rows(), PAGE_HEIGHT - 38);
            top = writeRows(commands, notes.rows(), top);
            commands.append("q 0.79 0.82 0.87 RG ");
            point(commands, LEFT, top - 6).append(" m ");
            point(commands, PAGE_WIDTH - LEFT, top - 6).append(" l S Q\n");
            writeRows(commands, page, bodyTop);
            writeRows(commands, InvoiceTextLayout.wrap(
                List.of("Page " + (++i) + " of " + pages.size()), WIDTH, 9).rows(), 34);
            objects.add(compress(commands.toString()));
        }
        return assemble(objects);
    }

    private static List<List<InvoiceTextLayout.Row>> paginate(List<InvoiceTextLayout.Row> rows, float top) {
        List<List<InvoiceTextLayout.Row>> pages = new ArrayList<>();
        int first = 0;
        float cursor = top;
        for (int i = 0; i < rows.size(); i++) {
            float next = cursor - rows.get(i).height();
            if (next < BOTTOM && i > first) {
                pages.add(rows.subList(first, i));
                first = i;
                next = top - rows.get(i).height();
            }
            cursor = next;
        }
        pages.add(rows.subList(first, rows.size()));
        return pages;
    }

    private static float height(List<InvoiceTextLayout.Row> rows) {
        return (float) rows.stream().mapToDouble(InvoiceTextLayout.Row::height).sum();
    }

    private static float writeRows(StringBuilder commands, List<InvoiceTextLayout.Row> rows, float top) {
        for (var row : rows) {
            if (row.layout() != null) writeRow(commands, row, top - row.layout().getAscent());
            top -= row.height();
        }
        return top;
    }

    private static void writeRow(StringBuilder commands, InvoiceTextLayout.Row row, float baseline) {
        var layout = row.layout();
        var ink = layout.getBounds();
        double pad = Math.max(0, -ink.getMinX());
        double width = Math.max(1, pad + Math.max(layout.getAdvance(), ink.getMaxX()));
        double scale = Math.min(1, WIDTH / width);
        // A PDF x-height carrier approximately spans the same visual line as the shaped outlines.
        commands.append("/Span << /ActualText <FEFF").append(HEX.formatHex(row.text().getBytes(StandardCharsets.UTF_16BE)))
            .append("> >> BDC\nBT /F1 11 Tf 3 Tr ");
        number(commands, width * scale / 5.5 * 100).append(" Tz 1 0 0 1 ");
        point(commands, LEFT, baseline).append(" Tm (x) Tj ET\nEMC\n");

        var transform = new AffineTransform(scale, 0, 0, -1, LEFT + pad * scale, baseline);
        PathIterator path = layout.getOutline(transform).getPathIterator(null);
        double[] at = new double[6];
        double x = 0, y = 0, startX = 0, startY = 0;
        while (!path.isDone()) {
            switch (path.currentSegment(at)) {
                case PathIterator.SEG_MOVETO -> {
                    startX = x = at[0];
                    startY = y = at[1];
                    point(commands, x, y).append(" m\n");
                }
                case PathIterator.SEG_LINETO -> {
                    x = at[0];
                    y = at[1];
                    point(commands, x, y).append(" l\n");
                }
                case PathIterator.SEG_QUADTO -> {
                    // PDF uses cubic Béziers; convert TrueType quadratics without flattening.
                    point(commands, x + (at[0] - x) * 2 / 3, y + (at[1] - y) * 2 / 3).append(' ');
                    point(commands, at[2] + (at[0] - at[2]) * 2 / 3, at[3] + (at[1] - at[3]) * 2 / 3).append(' ');
                    x = at[2];
                    y = at[3];
                    point(commands, x, y).append(" c\n");
                }
                case PathIterator.SEG_CUBICTO -> {
                    point(commands, at[0], at[1]).append(' ');
                    point(commands, at[2], at[3]).append(' ');
                    x = at[4];
                    y = at[5];
                    point(commands, x, y).append(" c\n");
                }
                case PathIterator.SEG_CLOSE -> {
                    x = startX;
                    y = startY;
                    commands.append("h\n");
                }
                default -> throw new IllegalStateException("Unexpected outline segment");
            }
            path.next();
        }
        commands.append(path.getWindingRule() == PathIterator.WIND_EVEN_ODD ? "f*\n" : "f\n");
    }

    private static StringBuilder point(StringBuilder out, double x, double y) {
        return number(number(out, x).append(' '), y);
    }

    private static StringBuilder number(StringBuilder out, double number) {
        long hundredths = Math.round(number * 100);
        if (hundredths < 0) out.append('-');
        hundredths = Math.abs(hundredths);
        long fraction = hundredths % 100;
        out.append(hundredths / 100);
        if (fraction > 0) {
            out.append('.');
            if (fraction < 10) out.append('0');
            out.append(fraction);
        }
        return out;
    }

    private static byte[] compress(String commands) {
        ByteArrayOutputStream payload = new ByteArrayOutputStream();
        try (var zipped = new DeflaterOutputStream(payload)) {
            zipped.write(ascii(commands));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        ByteArrayOutputStream stream = new ByteArrayOutputStream();
        stream.writeBytes(ascii("<< /Length " + payload.size() + " /Filter /FlateDecode >>\nstream\n"));
        stream.writeBytes(payload.toByteArray());
        stream.writeBytes(ascii("\nendstream"));
        return stream.toByteArray();
    }

    private static byte[] assemble(List<byte[]> objects) {
        ByteArrayOutputStream file = new ByteArrayOutputStream();
        file.writeBytes(ascii("%PDF-1.4\n"));
        file.writeBytes(new byte[]{'%', (byte)0xe2, (byte)0xe3, (byte)0xcf, (byte)0xd3, '\n'});
        List<Integer> offsets = new ArrayList<>();
        for (byte[] object : objects) {
            offsets.add(file.size());
            file.writeBytes(ascii(offsets.size() + " 0 obj\n"));
            file.writeBytes(object);
            file.writeBytes(ascii("\nendobj\n"));
        }
        int xref = file.size();
        file.writeBytes(ascii("xref\n0 " + (objects.size() + 1) + "\n0000000000 65535 f \n"));
        for (int offset : offsets) file.writeBytes(ascii(String.format(Locale.ROOT, "%010d 00000 n \n", offset)));
        file.writeBytes(ascii("trailer\n<< /Size " + (objects.size() + 1) + " /Root 1 0 R >>\nstartxref\n" + xref + "\n%%EOF\n"));
        return file.toByteArray();
    }

    private static byte[] ascii(String text) {
        return text.getBytes(StandardCharsets.US_ASCII);
    }
}
