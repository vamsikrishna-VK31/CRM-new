package com.crmnew.invoices;

import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import java.math.BigDecimal;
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
        assertTrue(pdf.contains("Invoice number: INV-00000017"));
        assertTrue(pdf.contains("Due date: 2026-01-30"));
        assertTrue(pdf.contains("Posted sale: SALES-17"));
        assertTrue(pdf.contains("Seller: Example Seller"));
        assertTrue(pdf.contains("Bill to: Example Buyer"));
        assertTrue(pdf.contains("Item: Sample notebooks"));
        assertTrue(pdf.contains("SKU: NOTE-01"));
        assertTrue(pdf.contains("Quantity: 1  |  Unit price: INR 110.00  |  Discount: INR 10.00"));
        assertTrue(pdf.contains("Subtotal before tax: INR 100.00"));
        assertTrue(pdf.contains("Tax: INR 18.00"));
        assertTrue(pdf.contains("Gross total: INR 118.00"));
        assertTrue(pdf.contains("Recorded payments: INR 12.00"));
        assertTrue(pdf.contains("Posted credits: INR 4.00"));
        assertTrue(pdf.contains("Outstanding balance: INR 102.00"));
        assertTrue(pdf.contains("xref"));
        assertTrue(pdf.endsWith("%%EOF\n"));
    }

    @Test void rejectsUnsafeFilenameCharacters() {
        assertEquals("invoice-17.pdf", InvoicePdf.filename(invoice("../invalid\r\nname")));
    }

    private static InvoiceService.InvoiceView invoice(String number) {
        return new InvoiceService.InvoiceView(17, number, 10, "SALES-17", 7,
                LocalDate.parse("2026-01-01"), LocalDate.parse("2026-01-30"),
                amount("100.00"), amount("18.00"), amount("118.00"), amount("12.00"), amount("4.00"), amount("102.00"),
                InvoiceService.Status.PART_PAID, false, java.util.List.of(
                    new InvoiceService.InvoiceItem(10,"SALES-17",12,1,amount("100.00"),amount("18.00"),amount("118.00"),
                        amount("102.00"),"Sample notebooks","NOTE-01",amount("110.00"),amount("10.00"))),"Example Buyer");
    }

    private static BigDecimal amount(String value) { return new BigDecimal(value); }
}
