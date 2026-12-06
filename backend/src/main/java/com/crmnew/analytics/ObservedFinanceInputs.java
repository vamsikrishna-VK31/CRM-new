package com.crmnew.analytics;

import com.crmnew.expenses.Expense;
import com.crmnew.security.AccountRole;
import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;
import jakarta.validation.constraints.*;
import java.math.BigDecimal;
import java.time.*;
import java.time.temporal.ChronoUnit;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;
import static org.springframework.http.HttpStatus.*;

@Service
class ObservedFinanceInputs {
    private static final ZoneId IST=ZoneId.of("Asia/Kolkata");
    private static final Set<String> FINANCE=Set.of(AccountRole.SUPER_ADMIN.authority(),AccountRole.BUSINESS_OWNER.authority(),AccountRole.ACCOUNTANT.authority());
    private final EntityManager db;

    ObservedFinanceInputs(EntityManager db){this.db=db;}

    record DisbursementInput(@NotBlank @Size(max=80) String expenseReference,@NotNull LocalDate paidDate,
                             @NotNull @DecimalMin("0.01") @Digits(integer=17,fraction=2) BigDecimal amount,
                             @NotBlank @Size(max=80) String reference,@NotNull @AssertTrue Boolean paymentAlreadySent) {}
    record ValuationInput(@NotNull LocalDate asOfDate,
                          @NotNull @PositiveOrZero @Digits(integer=17,fraction=2) BigDecimal valueAmount,
                          @NotBlank @Size(max=80) String sourceReference,
                          @NotNull @AssertTrue Boolean actualCostVerified) {}
    record DisbursementView(long id,long expenseId,LocalDate paidDate,BigDecimal amount,String reference,Instant recordedAt,String recordedBy) {}
    record ValuationView(LocalDate asOfDate,BigDecimal valueAmount,String sourceReference,Instant recordedAt,String recordedBy) {}
    record InputState(ValuationView openingValuation,ValuationView closingValuation,boolean canRecord,
                      LocalDate openingValuationDate,LocalDate closingValuationDate) {}

    @Transactional(readOnly=true)
    InputState state(LocalDate start,LocalDate end,Authentication actor){
        if(start==null||end==null||!start.isBefore(end)||Duration.between(start.atStartOfDay(),end.atStartOfDay()).toDays()>90
                ||end.isAfter(LocalDate.now(IST)))
            throw new ResponseStatusException(BAD_REQUEST,"Use a completed period of one to 90 days.");
        var open=start.minusDays(1);
        var close=end.minusDays(1);
        return new InputState(view(db.find(InventoryValuationObservation.class,open)),view(db.find(InventoryValuationObservation.class,close)),
                permitted(actor),open,close);
    }

    @Transactional
    DisbursementView record(DisbursementInput input,Authentication actor){
        requireFinance(actor);
        if(!Boolean.TRUE.equals(input.paymentAlreadySent())||input.paidDate().isAfter(LocalDate.now(IST)))
            throw new ResponseStatusException(BAD_REQUEST,"Record only an operating expense already paid on the supplied date.");
        var expense=db.createQuery("select e from Expense e where e.reference=:reference",Expense.class)
                .setParameter("reference",input.expenseReference().strip()).setLockMode(LockModeType.PESSIMISTIC_WRITE)
                .getResultList().stream().findFirst().orElseThrow(()->new ResponseStatusException(NOT_FOUND,"Booked expense reference not found."));
        String ref=ref(input.reference());
        var previous=db.createQuery("select r from OperatingDisbursement r where r.reference=:ref",OperatingDisbursement.class)
            .setParameter("ref",ref).getResultList().stream().findFirst();
        if(previous.isPresent()){
            var prior=previous.get();
            if(!Objects.equals(prior.expenseId,expense.id)||prior.amount.compareTo(input.amount())!=0||!prior.paidDate.equals(input.paidDate()))
                throw new ResponseStatusException(CONFLICT,"This payment reference already belongs to a different entry.");
            return view(prior);
        }
        BigDecimal paid=db.createQuery("select coalesce(sum(r.amount),0) from OperatingDisbursement r where r.expenseId=:id",BigDecimal.class)
                .setParameter("id",expense.id).getSingleResult();
        if(expense.amount.subtract(paid).compareTo(input.amount())<0)
            throw new ResponseStatusException(CONFLICT,"Amount exceeds the outstanding booked expense.");
        var row=new OperatingDisbursement();
        row.expenseId=expense.id;row.reference=ref;row.amount=input.amount().setScale(2);row.paidDate=input.paidDate();
        row.recordedAt=Instant.now().truncatedTo(ChronoUnit.MICROS);row.recordedBy=actor.getName();
        db.persist(row);db.flush();
        return view(row);
    }

    @Transactional
    ValuationView record(ValuationInput input,Authentication actor){
        requireFinance(actor);
        if(!Boolean.TRUE.equals(input.actualCostVerified())||!input.asOfDate().isBefore(LocalDate.now(IST)))
            throw new ResponseStatusException(BAD_REQUEST,"Enter a verified cost valuation for a closed business day.");
        String reference=ref(input.sourceReference());
        var previous=db.find(InventoryValuationObservation.class,input.asOfDate());
        if(previous!=null){
            if(previous.valueAmount.compareTo(input.valueAmount())!=0||!previous.sourceReference.equals(reference))
                throw new ResponseStatusException(CONFLICT,"This date already has a recorded valuation. Its audit evidence cannot be overwritten.");
            return view(previous);
        }
        var row=new InventoryValuationObservation();
        row.asOfDate=input.asOfDate();row.valueAmount=input.valueAmount().setScale(2);row.sourceReference=reference;
        row.recordedAt=Instant.now().truncatedTo(ChronoUnit.MICROS);row.recordedBy=actor.getName();
        db.persist(row);db.flush();
        return view(row);
    }

    private static String ref(String raw){
        String value=raw.strip().toUpperCase(Locale.ROOT);
        if(!value.matches("[A-Z0-9][A-Z0-9._:/-]{0,79}"))
            throw new ResponseStatusException(BAD_REQUEST,"Use a reference containing letters, numbers, or . _ : / -.");
        return value;
    }
    private static boolean permitted(Authentication actor){
        return actor!=null&&actor.getAuthorities().stream().anyMatch(a->FINANCE.contains(a.getAuthority()));
    }
    private static void requireFinance(Authentication actor){
        if(!permitted(actor))throw new ResponseStatusException(FORBIDDEN,"Only finance roles may record a cash or inventory valuation observation.");
    }
    private static DisbursementView view(OperatingDisbursement r) {
        return new DisbursementView(r.id,r.expenseId,r.paidDate,r.amount,r.reference,r.recordedAt,r.recordedBy);
    }
    private static ValuationView view(InventoryValuationObservation r) {
        return r==null?null:new ValuationView(r.asOfDate,r.valueAmount,r.sourceReference,r.recordedAt,r.recordedBy);
    }
}
