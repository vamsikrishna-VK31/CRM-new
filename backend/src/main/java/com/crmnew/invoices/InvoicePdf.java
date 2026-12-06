package com.crmnew.invoices;

import com.crmnew.reports.ReportFiles;
import java.math.BigDecimal;
import java.nio.charset.Charset;
import java.util.ArrayList;
import java.util.List;

/** Conventional invoice copy from issue-time details and the current payment balance. */
final class InvoicePdf {
    private static final Charset PDF_TEXT = Charset.forName("windows-1252");
    private InvoicePdf() {}

    static String filename(InvoiceService.InvoiceView invoice) {
        String number = invoice.number();
        return (number != null && number.matches("[A-Za-z0-9][A-Za-z0-9_-]{0,39}")
                ? number : "invoice-" + invoice.id()) + ".pdf";
    }

    static byte[] render(InvoiceService.InvoiceDocument document) {
        var invoice = document.invoice();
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
            ""));
        if(!document.detailsCaptured()){
            text.add("Legacy invoice: seller, buyer and item details were not captured when issued.");
        }else{
            add(text,"Seller",document.sellerName(),"Not configured at issue");
            if(document.sellerAddress()!=null)add(text,"Seller address",document.sellerAddress(),"");
            add(text,"Bill to",invoice.buyerName(),"Name not available at issue");
            if(document.buyerAddress()!=null)add(text,"Billing address",document.buyerAddress(),"");
        }
        text.add("Customer ID: " + invoice.customerId());
        text.add("");
        for(var item:invoice.lines()){
            if(item.itemName()!=null)add(text,"Item",item.itemName(),"");
            else text.add("Product ID: "+item.productId());
            if(item.itemSku()!=null)add(text,"SKU",item.itemSku(),"");
            add(text,"Posted sale",item.saleReference(),"");
            text.add("Quantity: " + item.quantity()
                + (item.unitPrice()==null?"":"  |  Unit price: " + amount(item.unitPrice()))
                + (item.lineDiscount()==null?"":"  |  Discount: " + amount(item.lineDiscount())));
            text.add("Line subtotal: " + amount(item.subtotal()) + "  |  Line tax: " + amount(item.tax())
                + "  |  Line total: " + amount(item.total()));
            text.add("");
        }
        text.addAll(List.of(
            "Subtotal before tax: " + amount(invoice.subtotal()),
            "Tax: " + amount(invoice.tax()),
            "Gross total: " + amount(invoice.total()),
            "Recorded payments: " + amount(invoice.paid()),
            "Posted credits: " + amount(invoice.credited()),
            "Outstanding balance: " + amount(invoice.outstanding()),
            "Payment status: " + status
        ));
        return ReportFiles.documentPdf("Invoice " + number,
            "Standard invoice copy. Not a GST e-invoice or an IRN document.", text);
    }

    private static void add(List<String> rows,String heading,String text,String missing) {
        String value=text==null?missing:text;
        if(!PDF_TEXT.newEncoder().canEncode(value))
            value="[Contains characters not supported in this PDF]";
        String pending=heading+": "+value;
        while(pending.length()>100){
            int cut=pending.lastIndexOf(' ',100);
            if(cut<20)cut=100;
            rows.add(pending.substring(0,cut));
            pending="  "+pending.substring(cut).stripLeading();
        }
        rows.add(pending);
    }

    private static String amount(BigDecimal value) { return "INR " + value.toPlainString(); }
}
