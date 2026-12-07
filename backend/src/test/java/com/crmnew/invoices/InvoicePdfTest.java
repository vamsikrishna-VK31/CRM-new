package com.crmnew.invoices;

import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.math.BigDecimal;
import java.util.HexFormat;
import java.util.List;
import java.util.ArrayList;
import java.util.regex.Pattern;
import java.util.zip.InflaterInputStream;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

class InvoicePdfTest {
    @Test void downloadsPersistedTotalsAsAPrivatePdfAttachment() throws Exception {
        var invoices = mock(InvoiceService.class);
        when(invoices.document(17L)).thenReturn(new InvoiceService.InvoiceDocument(invoice("INV-00000017"),
                "Example Seller", "123 Sample Street", "Unit 7, Buyer Court", true));
        byte[] bytes = MockMvcBuilders.standaloneSetup(new InvoiceController(invoices)).build()
                .perform(get("/api/invoices/17/pdf"))
                .andExpect(status().isOk())
                .andExpect(content().contentType("application/pdf"))
                .andExpect(header().string("Cache-Control", "no-store, private"))
                .andExpect(header().string("Content-Disposition", "attachment; filename=\"INV-00000017.pdf\""))
                .andReturn().getResponse().getContentAsByteArray();
        String pdf = new String(bytes, StandardCharsets.ISO_8859_1);
        assertTrue(pdf.startsWith("%PDF-"));
        String extracted = String.join("\n", invoiceText(bytes));
        assertTrue(extracted.contains("Invoice number: INV-00000017"));
        assertTrue(extracted.contains("Due date: 2026-01-30"));
        assertTrue(extracted.contains("Posted sale: SALES-17"));
        assertTrue(extracted.contains("Seller: Example Seller"));
        assertTrue(extracted.contains("Bill to: Example Buyer"));
        assertTrue(extracted.contains("Item: Sample notebooks"));
        assertTrue(extracted.contains("SKU: NOTE-01"));
        assertTrue(extracted.contains("Quantity: 1  |  Unit price: INR 110.00  |  Discount: INR 10.00"));
        assertTrue(extracted.contains("Subtotal before tax: INR 100.00"));
        assertTrue(extracted.contains("Tax: INR 18.00"));
        assertTrue(extracted.contains("Gross total: INR 118.00"));
        assertTrue(extracted.contains("Recorded payments: INR 12.00"));
        assertTrue(extracted.contains("Posted credits: INR 4.00"));
        assertTrue(extracted.contains("Outstanding balance: INR 102.00"));
        assertTrue(pdf.contains("xref"));
        assertTrue(pdf.endsWith("%%EOF\n"));
    }

    @Test void preservesMixedScriptsAndConjunctsOnWrappedAndPaginatedRows() throws Exception {
        String telugu = "శ్రీ లక్ష్మీ ట్రేడర్స్";
        String devanagari = "श्री लक्ष्मी हिन्दी";
        String longAddress = ("వీధి १२३ — " + telugu + " " + devanagari + " | ").repeat(11).strip();
        var invoices = mock(InvoiceService.class);
        var invoice = invoice("INV-MULTI", telugu + " (Buyer)", devanagari, 30);
        when(invoices.document(17L)).thenReturn(new InvoiceService.InvoiceDocument(invoice,
            "Sample " + devanagari + " & " + telugu, longAddress, devanagari + " (2)\n" + telugu, true));
        byte[] bytes = MockMvcBuilders.standaloneSetup(new InvoiceController(invoices)).build()
            .perform(get("/api/invoices/17/pdf")).andExpect(status().isOk())
            .andExpect(header().string("Cache-Control", "no-store, private"))
            .andReturn().getResponse().getContentAsByteArray();
        List<String> rows = invoiceText(bytes);
        String all = String.join(" ", rows);
        assertTrue(all.contains("Bill to: " + telugu + " (Buyer)"));
        assertTrue(all.contains("Seller: Sample " + devanagari + " & " + telugu));
        assertTrue(all.contains("Seller address: " + longAddress));
        assertTrue(all.contains("Billing address: " + devanagari + " (2) " + telugu));
        assertEquals(30, rows.stream().filter(("Item: " + devanagari)::equals).count());
        assertTrue(rows.stream().anyMatch(row -> row.matches("Page 2 of [2-9][0-9]*")));
        assertTrue(all.contains("Outstanding balance: INR 102.00"));
        assertFalse(all.contains("lack a print glyph"));
    }

    @Test void flagsUnsupportedGlyphWithoutDiscardingOriginalText() throws Exception {
        String original = "Company𠮷";
        var document = new InvoiceService.InvoiceDocument(invoice("INV-MULTI"), original, null, null, true);
        var rows = invoiceText(InvoicePdf.render(document));
        assertTrue(rows.contains("Seller: " + original));
        assertTrue(rows.stream().anyMatch(row -> row.contains("Some characters lack a print glyph")));
    }

    @Test void doesNotWrapInsideIndicConjunctsEvenOnVeryNarrowLines() {
        for (String cluster : List.of("క్ష్మీ", "क्ष्मी")) {
            var wrapped = InvoiceTextLayout.wrap(List.of(cluster.repeat(12)), 6f, 10.5f);
            assertFalse(wrapped.unsupported());
            assertEquals(12, wrapped.rows().size());
            assertTrue(wrapped.rows().stream().allMatch(row -> cluster.equals(row.text())));
        }
    }

    @Test void rejectsUnsafeFilenameCharacters() {
        assertEquals("invoice-17.pdf", InvoicePdf.filename(invoice("../invalid\r\nname")));
    }

    // Only parses streams emitted by InvoiceDocumentPdf; real viewer tests use Poppler/Chromium.
    static List<String> invoiceText(byte[] bytes) throws IOException {
        String raw = new String(bytes, StandardCharsets.ISO_8859_1);
        var streams = Pattern.compile("/Length ([0-9]+) /Filter /FlateDecode >>\\nstream\\n").matcher(raw);
        var actualText = Pattern.compile("/ActualText <FEFF([0-9A-F]+)>");
        List<String> rows = new ArrayList<>();
        while (streams.find()) {
            int size = Integer.parseInt(streams.group(1));
            try (var stream = new InflaterInputStream(new ByteArrayInputStream(bytes, streams.end(), size))) {
                String content = new String(stream.readAllBytes(), StandardCharsets.US_ASCII);
                assertTrue(content.contains(" c\n"), "The printable glyph outlines must be present");
                var matches = actualText.matcher(content);
                while (matches.find()) {
                    rows.add(new String(HexFormat.of().parseHex(matches.group(1)), StandardCharsets.UTF_16BE));
                }
            }
        }
        assertFalse(rows.isEmpty(), "The searchable text layer must be present");
        return rows;
    }

    private static InvoiceService.InvoiceView invoice(String number) {
        return invoice(number, "Example Buyer", "Sample notebooks", 1);
    }

    private static InvoiceService.InvoiceView invoice(String number, String buyer, String item, int copies) {
        return new InvoiceService.InvoiceView(17, number, 10, "SALES-17", 7,
                LocalDate.parse("2026-01-01"), LocalDate.parse("2026-01-30"),
                amount("100.00"), amount("18.00"), amount("118.00"), amount("12.00"), amount("4.00"), amount("102.00"),
                InvoiceService.Status.PART_PAID, false, java.util.Collections.nCopies(copies,
                    new InvoiceService.InvoiceItem(10,"SALES-17",12,1,amount("100.00"),amount("18.00"),amount("118.00"),
                        amount("102.00"),item,"NOTE-01",amount("110.00"),amount("10.00"))),buyer);
    }

    private static BigDecimal amount(String value) { return new BigDecimal(value); }
}
