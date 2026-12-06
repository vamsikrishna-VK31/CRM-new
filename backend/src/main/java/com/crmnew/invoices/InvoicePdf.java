package com.crmnew.invoices;

import com.crmnew.reports.ReportFiles;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;

final class InvoicePdf {
    private InvoicePdf() {}

    static String filename(InvoiceService.InvoiceView invoice) {
        String number = invoice.number();
        return (number != null && number.matches("[A-Za-z0-9][A-Za-z0-9_-]{0,39}")
                ? number : "invoice-" + invoice.id()) + ".pdf";
    }

    static byte[] render(InvoiceService.InvoiceView invoice) {
        String number = filename(invoice).replaceFirst("\\.pdf$", "");
        String status = invoice.overdue() ? "Overdue" : switch (invoice.status()) {
            case OPEN -> "Open";
            case PART_PAID -> "Part paid";
            case PAID -> "Paid";
            case CREDITED -> "Settled with credit";
        };
        List<String> text=new ArrayList<>(List.of(
                        "Invoice number: " + number,
                        "Issued date: " + invoice.issuedDate(),
                        "Due date: " + invoice.dueDate(),
                        "Customer ID: " + invoice.customerId(),
                        "",
                        "Subtotal before tax: " + amount(invoice.subtotal()),
                        "Tax: " + amount(invoice.tax()),
                        "Gross total: " + amount(invoice.total()),
                        "Recorded payments: " + amount(invoice.paid()),
                        "Posted credits: " + amount(invoice.credited()),
                        "Outstanding balance: " + amount(invoice.outstanding()),
                        "Payment status: " + status,
                        ""
                ));
        invoice.lines().forEach(line->text.add("Posted sale: "+line.saleReference()+" (#"+line.saleId()+") · "
                +line.quantity()+" unit(s) · "+amount(line.total())));
        return ReportFiles.documentPdf("Invoice " + number,
                "Internal invoice copy. Not a GST e-invoice or an IRN document.", text);
    }

    private static String amount(BigDecimal value) { return "INR " + value.toPlainString(); }
}
