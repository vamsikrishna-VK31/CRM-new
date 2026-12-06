package com.crmnew.reconciliation;

import com.crmnew.sales.Payment;
import com.crmnew.sales.PaymentRepository;
import java.math.BigDecimal;
import java.time.*;
import java.util.List;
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
               Instant importedAt, String importedBy, Long paymentId, Instant matchedAt, String matchedBy) {}
    record Page(List<Row> rows, int page, int size, boolean hasNext) {}
    record Imported(int created) {}
    private final BankCreditRepository credits;
    private final PaymentRepository payments;

    ReconciliationService(BankCreditRepository credits, PaymentRepository payments) {
        this.credits = credits;
        this.payments = payments;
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
    Row match(long creditId, long paymentId, String actor) {
        var credit = credits.lock(creditId).orElseThrow(() -> problem(HttpStatus.NOT_FOUND, "Bank credit not found"));
        if (credit.paymentId != null) {
            if (credit.paymentId != paymentId)
                throw problem(HttpStatus.CONFLICT, "Credit is already linked to another payment");
            return row(credit);
        }
        Payment payment = payments.findById(paymentId).orElseThrow(() -> problem(HttpStatus.NOT_FOUND, "Payment not found"));
        if (payment.method == Payment.Method.CASH)
            throw problem(HttpStatus.CONFLICT, "Cash payments cannot be linked to bank credits");
        if (credit.amount.compareTo(payment.amount) != 0)
            throw problem(HttpStatus.CONFLICT, "Bank credit and payment amounts must match exactly");
        if (credits.existsByPaymentId(paymentId))
            throw problem(HttpStatus.CONFLICT, "Payment is already linked to another bank credit");
        credit.payment = payment;
        credit.paymentId = paymentId;
        credit.matchedAt = Instant.now();
        credit.matchedBy = actor;
        return row(credits.saveAndFlush(credit));
    }

    private static Row row(BankCredit credit) {
        Long payment = credit.paymentId;
        return new Row(credit.id, credit.bankReference, credit.creditDate, credit.amount,
                payment == null ? "UNMATCHED" : "MATCHED", credit.importedAt, credit.importedBy, payment,
                credit.matchedAt, credit.matchedBy);
    }

    private static ResponseStatusException problem(HttpStatus status, String detail) {
        return new ResponseStatusException(status, detail);
    }
}
