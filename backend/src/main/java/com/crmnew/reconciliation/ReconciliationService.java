package com.crmnew.reconciliation;

import com.crmnew.sales.Payment;
import com.crmnew.sales.PaymentRepository;
import java.math.BigDecimal;
import java.time.*;
import java.util.List;
import java.util.Objects;
import java.time.temporal.ChronoUnit;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.server.ResponseStatusException;

@Service
class ReconciliationService {
    private static final ZoneId BUSINESS_ZONE = ZoneId.of("Asia/Kolkata");
    record Row(long id, String reference, LocalDate creditDate, BigDecimal amount, String status,
               Instant importedAt, String importedBy, Long paymentId, Instant matchedAt, String matchedBy,long version) {}
    record HistoryEvent(long version,long paymentId,String action,String reason,String actor,Instant eventAt) {}
    record History(List<HistoryEvent> rows,int page,boolean hasNext) {}
    record Page(List<Row> rows, int page, int size, boolean hasNext) {}
    record Imported(int created) {}
    private final BankCreditRepository credits;
    private final PaymentRepository payments;
    private final BankCreditEventRepository events;

    ReconciliationService(BankCreditRepository credits, PaymentRepository payments,BankCreditEventRepository events) {
        this.credits = credits;
        this.payments = payments;
        this.events = events;
    }

    @Transactional(readOnly = true)
    Page list(int page, int size) {
        if (page < 0 || page > 10_000 || size < 1 || size > 100)
            throw problem(HttpStatus.BAD_REQUEST, "Invalid reconciliation page");
        var result = credits.findAllBy(PageRequest.of(page, size, Sort.by(Sort.Direction.DESC, "creditDate", "id")));
        return new Page(result.stream().map(ReconciliationService::row).toList(), page, size,
                page < 10_000 && result.hasNext());
    }

    @Transactional
    Imported importFile(MultipartFile file, String actor) {
        var rows = BankCreditCsv.parse(file, LocalDate.now(BUSINESS_ZONE));
        if (credits.existsByBankReferenceIn(rows.stream().map(BankCreditCsv.Row::reference).toList()))
            throw problem(HttpStatus.CONFLICT, "At least one bank reference already exists; no rows imported");
        var importedAt = Instant.now();
        credits.saveAllAndFlush(rows.stream().map(line -> {
            var credit = new BankCredit();
            credit.bankReference = line.reference();
            credit.creditDate = line.date();
            credit.amount = line.amount();
            credit.importedAt = importedAt;
            credit.importedBy = actor;
            return credit;
        }).toList());
        return new Imported(rows.size());
    }

    @Transactional
    Row match(long creditId, long paymentId, Long version,String actor) {
        var credit = credits.lock(creditId).orElseThrow(() -> problem(HttpStatus.NOT_FOUND, "Bank credit not found"));
        if (credit.paymentId != null) {
            if (credit.paymentId != paymentId)
                throw problem(HttpStatus.CONFLICT, "Credit is already linked to another payment");
            return row(credit);
        }
        if(version==null ? credit.version!=0 : !Objects.equals(credit.version,version))
            throw problem(HttpStatus.CONFLICT,"The bank credit changed. Refresh before linking.");
        Payment payment = payments.findById(paymentId).orElseThrow(() -> problem(HttpStatus.NOT_FOUND, "Payment not found"));
        if (payment.method == Payment.Method.CASH)
            throw problem(HttpStatus.CONFLICT, "Cash payments cannot be linked to bank credits");
        if (credit.amount.compareTo(payment.amount) != 0)
            throw problem(HttpStatus.CONFLICT, "Bank credit and payment amounts must match exactly");
        if (credits.existsByPaymentId(paymentId))
            throw problem(HttpStatus.CONFLICT, "Payment is already linked to another bank credit");
        credit.payment = payment;
        credit.paymentId = paymentId;
        credit.matchedAt = Instant.now().truncatedTo(ChronoUnit.MICROS);
        credit.matchedBy = actor;
        credits.saveAndFlush(credit);
        writeEvent(credit,paymentId,BankCreditEvent.Action.LINK,null,actor,credit.matchedAt);
        return row(credit);
    }

    @Transactional
    Row unmatch(long creditId,long expectedVersion,long expectedPayment,String reason,String actor){
        if(reason==null||reason.isBlank()||reason.length()>500)
            throw problem(HttpStatus.BAD_REQUEST,"Enter a correction reason of up to 500 characters.");
        var credit=credits.lock(creditId).orElseThrow(()->problem(HttpStatus.NOT_FOUND,"Bank credit not found"));
        String normalized=reason.strip();
        if(credit.paymentId==null&&credit.version>0&&credit.version-1==expectedVersion){
            var previous=events.findByCreditIdAndCreditVersion(creditId,credit.version).orElse(null);
            if(previous!=null&&previous.action==BankCreditEvent.Action.UNLINK&&previous.paymentId==expectedPayment
                &&Objects.equals(previous.reason,normalized))return row(credit);
        }
        if(credit.version!=expectedVersion||!Objects.equals(credit.paymentId,expectedPayment))
            throw problem(HttpStatus.CONFLICT,"The match changed. Refresh and review it again.");
        // File-mode H2 does not run the Flyway backfill. Retain the verified old link on first correction.
        if(credit.version==0&&events.findByCreditIdAndCreditVersion(creditId,0).isEmpty()
                &&credit.matchedBy!=null&&credit.matchedAt!=null)
            writeEvent(credit,expectedPayment,BankCreditEvent.Action.LINK,null,credit.matchedBy,credit.matchedAt);
        credit.payment=null; credit.paymentId=null; credit.matchedAt=null; credit.matchedBy=null;
        credits.saveAndFlush(credit);
        writeEvent(credit,expectedPayment,BankCreditEvent.Action.UNLINK,normalized,actor,
                Instant.now().truncatedTo(ChronoUnit.MICROS));
        return row(credit);
    }

    @Transactional(readOnly=true)
    History history(long creditId,int page,int size){
        if(page<0||page>10_000||size<1||size>100)throw problem(HttpStatus.BAD_REQUEST,"Invalid reconciliation history page.");
        var credit=credits.findById(creditId).orElseThrow(()->problem(HttpStatus.NOT_FOUND,"Bank credit not found."));
        var result=events.findByCreditId(creditId,PageRequest.of(page,size,Sort.by("creditVersion").descending()));
        if(page==0&&result.isEmpty()&&credit.version==0&&credit.paymentId!=null&&credit.matchedBy!=null&&credit.matchedAt!=null)
            return new History(List.of(new HistoryEvent(0,credit.paymentId,BankCreditEvent.Action.LINK.name(),null,
                    credit.matchedBy,credit.matchedAt)),0,false);
        return new History(result.stream().map(e->new HistoryEvent(e.creditVersion,e.paymentId,e.action.name(),e.reason,
                e.actor,e.eventAt)).toList(),page,page<10_000&&result.hasNext());
    }

    private void writeEvent(BankCredit credit,long paymentId,BankCreditEvent.Action action,String reason,String actor,Instant at){
        var e=new BankCreditEvent();
        e.creditId=credit.id;e.creditVersion=credit.version;e.paymentId=paymentId;e.action=action;
        e.reason=reason;e.actor=actor;e.eventAt=at;
        events.saveAndFlush(e);
    }

    private static Row row(BankCredit credit) {
        Long payment = credit.paymentId;
        return new Row(credit.id, credit.bankReference, credit.creditDate, credit.amount,
                payment == null ? "UNMATCHED" : "MATCHED", credit.importedAt, credit.importedBy, payment,
                credit.matchedAt, credit.matchedBy, credit.version);
    }

    private static ResponseStatusException problem(HttpStatus status, String detail) {
        return new ResponseStatusException(status, detail);
    }
}
