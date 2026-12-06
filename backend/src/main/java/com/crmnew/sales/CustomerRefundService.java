package com.crmnew.sales;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Locale;
import jakarta.validation.constraints.*;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;
import static org.springframework.http.HttpStatus.*;

@Service
class CustomerRefundService {
    private static final ZoneId BUSINESS_ZONE=ZoneId.of("Asia/Kolkata");
    private final CustomerRefundRepository refunds;
    private final PaymentRepository payments;
    private final SaleRepository sales;
    CustomerRefundService(CustomerRefundRepository refunds,PaymentRepository payments,SaleRepository sales){
        this.refunds=refunds;this.payments=payments;this.sales=sales;
    }

    record Record(@NotBlank @Size(max=80) String reference,
                  @NotNull @DecimalMin("0.01") @Digits(integer=17,fraction=2) BigDecimal amount,
                  @NotNull LocalDate actualDate,@NotBlank @Size(max=500) String reason) {}
    record Refund(long id,long paymentId,long saleId,String reference,BigDecimal amount,LocalDate actualDate,
                  String reason,Instant recordedAt,String recordedBy) {}
    record History(long paymentId,long saleId,BigDecimal originalAmount,BigDecimal refundableAmount,
                   List<Refund> content,int page,int totalPages) {}

    @Transactional
    Refund record(long paymentId,Record input,String actor){
        var payment=payments.findById(paymentId).orElseThrow(()->new ResponseStatusException(NOT_FOUND,"Recorded payment not found."));
        var sale=sales.lockById(payment.saleId).orElseThrow(()->new ResponseStatusException(CONFLICT,"Original sale not found."));
        if(input==null||input.amount()==null||input.amount().signum()<=0||input.amount().scale()>2
                ||(long)input.amount().precision()-input.amount().scale()>17||input.actualDate()==null||input.reference()==null
                ||input.reason()==null||input.reason().isBlank()||input.reason().length()>500)
            throw new ResponseStatusException(BAD_REQUEST,"Enter valid refund details.");
        String reference=input.reference().strip().toUpperCase(Locale.ROOT), reason=input.reason().strip();
        if(!reference.matches("[A-Z0-9][A-Z0-9._:/-]{0,79}"))
            throw new ResponseStatusException(BAD_REQUEST,"Use a valid unique transfer reference.");
        var previous=refunds.findByReference(reference);
        if(previous.isPresent()){
            var r=previous.get();
            if(r.paymentId!=paymentId||r.amount.compareTo(input.amount())!=0
               ||!r.actualDate.equals(input.actualDate())||!r.reason.equals(reason))
                throw new ResponseStatusException(CONFLICT,"This transfer reference has different recorded details.");
            return view(r);
        }
        var today=LocalDate.now(BUSINESS_ZONE);
        if(input.actualDate().isBefore(payment.recordedAt.atZone(BUSINESS_ZONE).toLocalDate())
                ||input.actualDate().isAfter(today))
            throw new ResponseStatusException(BAD_REQUEST,"Refund date must fall between the recorded payment date and today (IST).");
        if(payment.amount.subtract(refunds.refunded(paymentId)).compareTo(input.amount())<0
           ||sale.paid.compareTo(input.amount())<0)
            throw new ResponseStatusException(CONFLICT,"Refund exceeds the recorded funds remaining from this payment.");
        var r=new CustomerRefund();
        r.paymentId=paymentId; r.saleId=sale.id; r.amount=input.amount().setScale(2); r.reference=reference;
        r.reason=reason; r.actualDate=input.actualDate();
        r.recordedAt=Instant.now().truncatedTo(ChronoUnit.MICROS); r.recordedBy=actor;
        refunds.saveAndFlush(r);
        sale.paid=sale.paid.subtract(r.amount); sales.saveAndFlush(sale);
        return view(r);
    }

    @Transactional(readOnly=true,isolation=Isolation.REPEATABLE_READ)
    History history(long paymentId,int page,int size){
        if(page<0||page>10_000||size<1||size>100)
            throw new ResponseStatusException(BAD_REQUEST,"Invalid refund history page.");
        var payment=payments.findById(paymentId).orElseThrow(()->new ResponseStatusException(NOT_FOUND,"Recorded payment not found."));
        var found=refunds.findByPaymentId(paymentId,PageRequest.of(page,size,Sort.by("id").descending()));
        return new History(paymentId,payment.saleId,payment.amount,payment.amount.subtract(refunds.refunded(paymentId)),
                found.stream().map(CustomerRefundService::view).toList(),page,found.getTotalPages());
    }
    private static Refund view(CustomerRefund r){
        return new Refund(r.id,r.paymentId,r.saleId,r.reference,r.amount,r.actualDate,r.reason,r.recordedAt,r.recordedBy);
    }
}
