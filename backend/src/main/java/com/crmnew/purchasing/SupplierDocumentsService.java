package com.crmnew.purchasing;

import com.fasterxml.jackson.annotation.JsonFormat;
import jakarta.validation.constraints.*;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.Page;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import static com.crmnew.purchasing.SupplierSettlementService.*;

@Service
@Transactional(readOnly = true)
class SupplierDocumentsService {
    record InvoiceInput(@NotBlank @Size(max=80) String reference,@NotNull LocalDate invoiceDate,
           @NotNull @DecimalMin("0.01") @Digits(integer=17,fraction=2) BigDecimal taxableAmount,
           @NotNull @DecimalMin("0.00") @Digits(integer=17,fraction=2) BigDecimal taxAmount,
           @NotNull @DecimalMin("0.00") @Digits(integer=17,fraction=2) BigDecimal withholdingAmount) {}
    record InvoiceView(long id,long orderId,long vendorId,String reference,LocalDate invoiceDate,
           @JsonFormat(shape=JsonFormat.Shape.STRING) BigDecimal taxableAmount,
           @JsonFormat(shape=JsonFormat.Shape.STRING) BigDecimal taxAmount,
           @JsonFormat(shape=JsonFormat.Shape.STRING) BigDecimal withholdingAmount,
           @JsonFormat(shape=JsonFormat.Shape.STRING) BigDecimal invoiceTotal,
           @JsonFormat(shape=JsonFormat.Shape.STRING) BigDecimal statedNetAfterWithholding,Instant recordedAt,String actor) {}
    record DebitInput(@NotBlank @Size(max=80) String settlementReference,@NotBlank @Size(max=40) String accountAlias,
           @NotBlank @Size(max=80) String bankReference,@NotNull LocalDate debitDate,
           @NotNull @DecimalMin("0.01") @Digits(integer=17,fraction=2) BigDecimal amount) {}
    record DebitView(String settlementReference,String accountAlias,String bankReference,LocalDate debitDate,
                     @JsonFormat(shape=JsonFormat.Shape.STRING) BigDecimal amount,Instant recordedAt,String actor) {}

    private static final ZoneId BUSINESS_ZONE = ZoneId.of("Asia/Kolkata");
    private final PurchaseOrderRepository orders;
    private final SupplierSettlementService settlements;
    private final SupplierInvoices invoices;
    private final SupplierCashLedger cash;
    private final SupplierCashEvents events;
    private final SupplierDebitMatches matches;
    private final SupplierSettlementRepository entries;

    SupplierDocumentsService(PurchaseOrderRepository orders,SupplierSettlementService settlements,
          SupplierInvoices invoices,SupplierCashLedger cash,SupplierCashEvents events,SupplierDebitMatches matches,
          SupplierSettlementRepository entries) {
        this.orders=orders; this.settlements=settlements; this.invoices=invoices; this.cash=cash;
        this.events=events; this.matches=matches; this.entries=entries;
    }

    Page<InvoiceView> invoices(long orderId,int page,int size) {
        var request=page(page,size);
        if (!orders.existsById(orderId)) throw missing();
        return invoices.findByOrderId(orderId,request).map(SupplierDocumentsService::view);
    }

    @Transactional
    InvoiceView invoice(long orderId,InvoiceInput input,String actor) {
        var ref=reference(input.reference(),"Enter a valid supplier invoice number");
        var invoiceDate=validDate(input.invoiceDate(),"Enter a valid supplier invoice date, not in the future");
        var taxable=money(input.taxableAmount(),false);
        var tax=money(input.taxAmount(),true);
        var withholding=money(input.withholdingAmount(),true);
        var gross=money(taxable.add(tax),false);
        if (withholding.compareTo(gross) > 0) throw failure(HttpStatus.BAD_REQUEST,"Withholding cannot exceed the invoice total");
        var order=orders.lockById(orderId).orElseThrow(SupplierSettlementService::missing);
        long vendorId=settlements.vendorId(order);
        var prior=invoices.findByVendorIdAndReference(vendorId,ref);
        if (prior.isPresent()) {
            var row=prior.get();
            if (row.orderId != orderId || !row.invoiceDate.equals(invoiceDate)
              || row.taxableAmount.compareTo(taxable)!=0 || row.taxAmount.compareTo(tax)!=0
              || row.withholdingAmount.compareTo(withholding)!=0)
                throw conflict("This supplier invoice number has already been recorded with different details");
            return view(row);
        }
        var existing=invoices.documentedTaxableAmount(orderId);
        if (taxable.add(existing == null ? BigDecimal.ZERO : existing).compareTo(settlements.netGoodsCost(order)) > 0)
            throw conflict("The documented value before tax exceeds received goods less recorded returns");

        var row=new SupplierInvoice();
        row.vendorId=vendorId; row.orderId=orderId; row.reference=ref; row.invoiceDate=invoiceDate;
        row.taxableAmount=taxable; row.taxAmount=tax; row.withholdingAmount=withholding;
        row.recordedAt=now(); row.actor=actor;
        try {
            return view(invoices.saveAndFlush(row));
        } catch (DataIntegrityViolationException ex) {
            throw conflict("This supplier invoice number has already been recorded");
        }
    }

    Page<DebitView> debitMatches(int page,int size) {
        // Use the two-key sort for a stable report even if providers reuse bank references across accounts.
        page(page,size);
        return matches.findAll(org.springframework.data.domain.PageRequest.of(page,size,
            org.springframework.data.domain.Sort.by(org.springframework.data.domain.Sort.Direction.DESC,
                "recordedAt","settlementReference"))).map(SupplierDocumentsService::view);
    }

    @Transactional
    DebitView match(DebitInput input,String actor) {
        var settlement=reference(input.settlementReference(),"Enter a valid recorded settlement reference");
        var alias=reference(input.accountAlias(),"Enter the statement account alias");
        if (alias.length() > 40 || !Character.isLetter(alias.charAt(0)))
            throw failure(HttpStatus.BAD_REQUEST,"Use an account alias starting with a letter, not a raw account number");
        var bank=reference(input.bankReference(),"Enter the debit's bank statement reference");
        var date=validDate(input.debitDate(),"Enter a valid bank debit date, not in the future");
        var amount=money(input.amount(),false);
        var payment=events.findById(settlement).orElseGet(() -> legacyPayment(settlement));
        if (payment.kind == SupplierCashEvent.Kind.REFUND || payment.amount.compareTo(amount)!=0)
            throw conflict("A debit must match the full amount of an externally paid settlement, not a refund");
        var prior=matches.findById(settlement);
        if (prior.isPresent()) {
            var row=prior.get();
            if (!row.accountAlias.equals(alias) || !row.bankReference.equals(bank) || !row.debitDate.equals(date)
               || row.amount.compareTo(amount)!=0)
                throw conflict("This settlement already has a different bank match");
            return view(row);
        }
        var at=now();
        cash.insertMatch(settlement,alias,bank,date,amount,at,actor);
        return new DebitView(settlement,alias,bank,date,amount,at,actor);
    }

    private SupplierCashEvent legacyPayment(String reference) {
        // File-mode H2 upgrades cannot use SQL backfill. Create the identity for an older
        // payment only when needed, under the same order lock that protected its original write.
        var entry=entries.findByReference(reference)
            .filter(row->row.type==Type.PAYMENT && row.batchReference==null)
            .orElseThrow(()->failure(HttpStatus.NOT_FOUND,"Recorded supplier payment was not found"));
        orders.lockById(entry.orderId).orElseThrow(SupplierSettlementService::missing);
        var event=events.findById(reference);
        if (event.isPresent()) return event.get();
        cash.reserve(reference,SupplierCashEvent.Kind.PAYMENT,entry.amount,entry.recordedAt,entry.actor);
        return events.findById(reference).orElseThrow();
    }

    private static LocalDate validDate(LocalDate value,String message) {
        if (value==null || value.isBefore(LocalDate.of(1900,1,1)) || value.isAfter(LocalDate.now(BUSINESS_ZONE)))
            throw failure(HttpStatus.BAD_REQUEST,message);
        return value;
    }

    private static InvoiceView view(SupplierInvoice row) {
        var total=row.taxableAmount.add(row.taxAmount);
        return new InvoiceView(row.id,row.orderId,row.vendorId,row.reference,row.invoiceDate,row.taxableAmount,
            row.taxAmount,row.withholdingAmount,total,total.subtract(row.withholdingAmount),row.recordedAt,row.actor);
    }

    private static DebitView view(SupplierDebitMatch row) {
        return new DebitView(row.settlementReference,row.accountAlias,row.bankReference,row.debitDate,
            row.amount,row.recordedAt,row.actor);
    }
}
