package com.crmnew.orders;

import com.crmnew.catalog.Product;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.crmnew.catalog.ProductRepository;
import com.crmnew.contacts.Contact;
import com.crmnew.contacts.ContactRepository;
import com.crmnew.sales.Sale;
import com.crmnew.sales.SaleService;
import com.crmnew.security.AccountRole;
import com.crmnew.staff.StaffOutcomeLedger;
import com.crmnew.tracking.StockTrackingService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;
import java.math.*;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.util.*;
import static com.crmnew.orders.SalesOrder.State;
import static org.springframework.http.HttpStatus.*;

@Service
public class SalesOrderService {
    public record Items(@NotNull @Positive Long productId, @Min(1) @Max(1_000_000_000) long quantity,
                        @DecimalMin("0.00") @Digits(integer=17,fraction=2) BigDecimal discount) {
        public Items(Long productId,long quantity){this(productId,quantity,null);}
    }
    public record QuoteRequest(@NotNull @Positive Long customerId, @NotBlank @Size(max = 80) String warehouse,
                               @NotEmpty @Size(max = 30) List<@NotNull @Valid Items> lines) {}
    public record ReviseRequest(@NotNull @PositiveOrZero Long version, @NotNull @Positive Long customerId,
                                @NotBlank @Size(max=80) String warehouse,
                                @NotEmpty @Size(max=30) List<@NotNull @Valid Items> lines) {}
    public enum ApprovalStage { SINGLE, INITIAL, FINAL }
    public record ApprovalRequest(@NotNull @PositiveOrZero Long version,@PositiveOrZero Long policyVersion,ApprovalStage stage) {
        public ApprovalRequest(Long version){this(version,null,null);}
        public ApprovalRequest(Long version,Long policyVersion){this(version,policyVersion,null);}
    }
    public record PolicyInput(@NotNull @PositiveOrZero Long version,
                              @DecimalMin("0.01") @Digits(integer=17,fraction=2) BigDecimal escalationThreshold,
                              @NotNull Boolean separateDuties,Boolean multiStage) {
        public PolicyInput(Long version,BigDecimal escalationThreshold,Boolean separateDuties){
            this(version,escalationThreshold,separateDuties,null);
        }
    }
    public record PolicyView(long version,String escalationThreshold,boolean separateDuties,boolean multiStage,Instant changedAt,String changedBy) {}
    public record InitialEvidence(long quoteVersion,int revisionNumber,BigDecimal reviewedTotal,long policyVersion,
                                  BigDecimal escalationThreshold,boolean separateDuties,Instant reviewedAt,String reviewedBy,
                                  AccountRole reviewerRole) {}
    public record ApprovalEvidence(long quoteVersion,int revisionNumber,BigDecimal approvedTotal,long policyVersion,
                            BigDecimal escalationThreshold,boolean separateDuties,Instant approvedAt,String approvedBy,
                            AccountRole approverRole,InitialEvidence initialReview) {}
    public record Review(long policyVersion,boolean permitted,String reason,ApprovalEvidence evidence,ApprovalStage nextStage,
                         InitialEvidence initialReview) {}
    public record OrderSummary(long id, Long version, int revisionNumber, String reference, long customerId, String warehouse, State state,
                               BigDecimal subtotal, BigDecimal tax, BigDecimal total, Instant createdAt, Instant updatedAt) {}
    public record LineView(long id, int lineNumber, long productId, String sku, String productName, long quantity,
                           BigDecimal unitPrice, BigDecimal taxRate, BigDecimal discount, BigDecimal subtotal, BigDecimal tax, BigDecimal total,
                           Long postedSaleId,Product.TrackingMode trackingMode,List<AllocationView> allocations) {
        public LineView { allocations=allocations==null?List.of():List.copyOf(allocations); }
    }
    public record AllocationView(long identityId,String code,long quantity,long ledgerId){}
    public record AllocationInput(@NotNull @Positive Long lineId,@NotNull @Positive Long identityId,@Min(1) @Max(1_000_000_000L) long quantity){}
    public record DeliveryRequest(@Size(max=1000) List<@NotNull @Valid AllocationInput> allocations){}
    public record ShipLine(@NotNull @Positive Long lineId,@Min(1) @Max(1_000_000_000L) long quantity) {}
    public record ShipmentInput(@NotBlank @Size(max=80) String reference,
            @NotEmpty @Size(max=30) List<@NotNull @Valid ShipLine> lines,
            @Size(max=1000) List<@NotNull @Valid AllocationInput> allocations) {}
    public record ShippedLine(long orderLineId,long saleId,long quantity,BigDecimal discount,BigDecimal subtotal,
                              BigDecimal tax,BigDecimal total) {}
    public record ShipmentView(long id,String reference,Instant recordedAt,String recordedBy,List<ShippedLine> lines) {}
    public record CloseInput(@NotNull @PositiveOrZero Long version,@NotBlank @Size(max=500) String reason) {}
    public record ClosedLine(long orderLineId,long quantity,BigDecimal discount,BigDecimal subtotal,BigDecimal tax,BigDecimal total) {}
    public record ClosureView(long reviewedVersion,String reason,Instant closedAt,String closedBy,List<ClosedLine> lines) {}
    public record ShipmentProgress(long lineId,long shipped,long remaining,long cancelled) {}
    public record ShipmentHistory(List<ShipmentProgress> progress,List<ShipmentView> content,int page,int totalPages,ClosureView closure) {}
    private record ShipmentSelection(String reference,Map<Long,Long> lines,List<AllocationInput> allocations,String fingerprint) {}
    public record AllocationPage(List<StockTrackingService.AllocationOption> content,int number,int size,long totalElements,int totalPages){}
    public record OrderDetail(OrderSummary order, List<LineView> lines) {}
    public record OrderPage(List<OrderSummary> content, int number, int size, long totalElements, int totalPages) {}

    public record RevisionView(long id,int revisionNumber,long orderVersion,Instant recordedAt,String recordedBy,OrderDetail snapshot) {}
    public record RevisionPage(List<RevisionView> content,int number,int size,long totalElements,int totalPages) {}
    private record StoredSnapshot(OrderDetail detail,List<BigDecimal> originalUnitCosts) {}
    public enum Action { ORDER, DELIVER, CANCEL }
    private static final BigDecimal MONEY_ZERO = new BigDecimal("0.00");
    private final SalesOrderRepository orders;
    private final SalesOrderLineRepository lines;
    private final ContactRepository contacts;
    private final ProductRepository products;
    private final SaleService sales;
    private final QuoteRevisionRepository revisions;
    private final ObjectMapper mapper;
    private final StockTrackingService tracking;
    private final SalesOrderStockAllocationRepository stockAllocations;
    private final SalesShipments shipments;
    private final SalesShipmentLines shippedLines;
    private final QuoteApprovalPolicies policies;
    private final QuoteApprovals approvals;
    private final QuoteInitialApprovals initialApprovals;
    private final ObjectProvider<StaffOutcomeLedger> staffOutcomes;
    private final OrderRemainderCloses closures;
    private final OrderRemainderCloseLines closedLines;

    public SalesOrderService(SalesOrderRepository orders, SalesOrderLineRepository lines, ContactRepository contacts,
                             ProductRepository products, SaleService sales, QuoteRevisionRepository revisions, ObjectMapper mapper,
                             StockTrackingService tracking, SalesOrderStockAllocationRepository stockAllocations,
                             SalesShipments shipments, SalesShipmentLines shippedLines, QuoteApprovalPolicies policies, QuoteApprovals approvals,
                             OrderRemainderCloses closures, OrderRemainderCloseLines closedLines, QuoteInitialApprovals initialApprovals,
                             ObjectProvider<StaffOutcomeLedger> staffOutcomes) {
        this.orders = orders;
        this.lines = lines;
        this.contacts = contacts;
        this.products = products;
        this.sales = sales;
        this.revisions = revisions;
        this.mapper = mapper;
        this.tracking=tracking;
        this.stockAllocations=stockAllocations;
        this.shipments=shipments; this.shippedLines=shippedLines;
        this.policies=policies; this.approvals=approvals; this.initialApprovals=initialApprovals;
        this.closures=closures; this.closedLines=closedLines; this.staffOutcomes=staffOutcomes;
    }

    @Transactional(readOnly = true)
    public OrderPage list(int page, int size) {
        if (page < 0 || size < 1 || size > 100) throw fail(BAD_REQUEST, "Use a non-negative page and size from 1 to 100.");
        var result = orders.findAll(PageRequest.of(page, size, Sort.by("id").descending()));
        return new OrderPage(result.stream().map(this::summarize).toList(), page, size, result.getTotalElements(), result.getTotalPages());
    }

    @Transactional(readOnly = true)
    public OrderDetail get(long id) {
        return detail(orders.findById(id).orElseThrow(() -> fail(NOT_FOUND, "Order not found.")));
    }

    @Transactional
    public OrderDetail quote(QuoteRequest request, String actor) {
        var locked = validate(request);
        var order = new SalesOrder();
        order.state = State.QUOTATION;
        order.createdAt = instant();
        order.updatedAt = order.createdAt;
        order.createdBy = actor;
        order.updatedBy = actor;
        var quotedLines = applyQuote(order, request, locked);
        orders.saveAndFlush(order);
        persistLines(order, quotedLines);
        var detail = toDetail(order, quotedLines);
        capture(order,detail,quotedLines,actor,order.createdAt);
        return detail;
    }

    @Transactional
    public OrderDetail revise(long id,ReviseRequest request,String actor) {
        var order = lockOrder(id);
        require(order.state,State.QUOTATION,State.QUOTATION);
        checkVersion(order,request.version());
        var prior = lines.findByOrderIdOrderByLineNumberAsc(id);
        if(prior.isEmpty() || prior.stream().anyMatch(line -> line.postedSaleId != null))
            throw fail(CONFLICT,"The draft lines cannot be replaced.");
        var quoteRequest = new QuoteRequest(request.customerId(),request.warehouse(),request.lines());
        var locked = validate(quoteRequest);
        ensureSnapshot(order,prior);
        var replacement = applyQuote(order,quoteRequest,locked);
        order.revisionNumber++;
        order.updatedAt=instant();
        order.updatedBy=actor;
        orders.saveAndFlush(order);
        lines.deleteAll(prior);
        lines.flush();
        persistLines(order,replacement);
        var revised=toDetail(order,replacement);
        capture(order,revised,replacement,actor,order.updatedAt);
        return revised;
    }

    @Transactional
    public OrderDetail approve(long id,ApprovalRequest request,String actor,AccountRole role){
        var order=lockOrder(id);
        require(order.state,State.QUOTATION,State.APPROVED);
        checkVersion(order,request.version());
        var policy=policies.readCurrentLocked().orElseGet(this::defaultPolicy);
        if(request.policyVersion()!=null&&!request.policyVersion().equals(policy.version))
            throw fail(CONFLICT,"Approval rules changed. Reopen the quotation to review the current rules.");
        var initial=currentInitialReview(order,policy);
        var stage=nextApprovalStage(order,policy,initial);
        if(stage!=ApprovalStage.SINGLE && (request.stage()==null || request.policyVersion()==null))
            throw fail(CONFLICT,"This quotation requires two distinct reviewers. Reopen it and confirm the indicated approval stage.");
        if(request.stage()!=null && request.stage()!=stage)
            throw fail(CONFLICT,"The approval stage changed. Reopen the quotation before approving.");
        String restriction=approvalRestriction(order,policy,actor,role,stage,initial);
        if(restriction!=null)throw fail(FORBIDDEN,restriction);
        var orderLines=lines.findByOrderIdOrderByLineNumberAsc(id);
        if(orderLines.isEmpty())throw fail(CONFLICT,"The original quotation lines are unavailable.");
        ensureSnapshot(order,orderLines);
        if(stage==ApprovalStage.INITIAL){
            var recorded=new QuoteInitialApproval();
            recorded.orderId=id; recorded.quoteVersion=order.version; recorded.revisionNumber=order.revisionNumber;
            recorded.reviewedTotal=order.total; recorded.policyVersion=policy.version;
            recorded.escalationThreshold=policy.escalationThreshold; recorded.separateDuties=policy.separateDuties;
            recorded.reviewedAt=instant(); recorded.reviewedBy=actor; recorded.reviewerRole=role;
            initialApprovals.saveAndFlush(recorded);
            return toDetail(order,orderLines);
        }
        var evidence=new QuoteApproval();
        evidence.initialApprovalId=initial==null?null:initial.id;
        evidence.orderId=id; evidence.quoteVersion=order.version; evidence.revisionNumber=order.revisionNumber;
        evidence.approvedTotal=order.total; evidence.policyVersion=policy.version; evidence.escalationThreshold=policy.escalationThreshold;
        evidence.separateDuties=policy.separateDuties; evidence.approvedAt=instant(); evidence.approvedBy=actor; evidence.approverRole=role;
        approvals.saveAndFlush(evidence);
        order.state=State.APPROVED;
        order.updatedAt=evidence.approvedAt;
        order.updatedBy=actor;
        orders.saveAndFlush(order);
        return toDetail(order,orderLines);
    }

    @Transactional(readOnly=true)
    public PolicyView approvalPolicy(){
        return policyView(policies.findById(1L).orElseGet(this::defaultPolicy));
    }

    @Transactional
    public PolicyView updateApprovalPolicy(PolicyInput input,String actor,AccountRole role){
        if(!seniorApprover(role))throw fail(FORBIDDEN,"Only a business owner or super admin can change the approval policy.");
        var threshold=input.escalationThreshold();
        if(input.version()==null||input.version()<0||input.separateDuties()==null
                ||threshold!=null&&(threshold.signum()<=0||threshold.scale()>2||threshold.precision()-threshold.scale()>17))
            throw fail(BAD_REQUEST,"Enter a valid threshold above zero with at most two decimal places, or leave it blank.");
        var policy=policies.lockCurrent().orElseGet(this::defaultPolicy);
        if(!input.version().equals(policy.version))throw fail(CONFLICT,"Approval rules changed. Reload them before saving.");
        BigDecimal normalized=threshold==null?null:threshold.setScale(2,RoundingMode.UNNECESSARY);
        boolean multiStage=input.multiStage()==null?policy.multiStage:input.multiStage();
        if(multiStage && normalized==null)
            throw fail(BAD_REQUEST,"Set an owner approval threshold before enabling two-stage approval.");
        if(Objects.equals(normalized,policy.escalationThreshold)&&policy.separateDuties==input.separateDuties()
                &&policy.multiStage==multiStage)return policyView(policy);
        policy.multiStage=multiStage;
        policy.version=Math.incrementExact(policy.version);
        policy.escalationThreshold=normalized;policy.separateDuties=input.separateDuties();
        policy.changedAt=instant();policy.changedBy=actor;
        return policyView(policies.saveAndFlush(policy));
    }

    @Transactional(readOnly=true,isolation=Isolation.REPEATABLE_READ)
    public Review approvalReview(long id,String actor,AccountRole role){
        var order=orders.findById(id).orElseThrow(()->fail(NOT_FOUND,"Order not found."));
        var policy=policies.findById(1L).orElseGet(this::defaultPolicy);
        if(order.state!=State.QUOTATION){
            var evidence=approvals.findByOrderId(id).map(a->new ApprovalEvidence(a.quoteVersion,a.revisionNumber,
                    a.approvedTotal,a.policyVersion,a.escalationThreshold,a.separateDuties,a.approvedAt,a.approvedBy,a.approverRole,
                    a.initialApprovalId==null?null:initialApprovals.findById(a.initialApprovalId).map(this::initialEvidence)
                            .orElseThrow(()->new IllegalStateException("Linked initial review is missing")))).orElse(null);
            return new Review(policy.version,false,"This quotation is no longer pending approval.",evidence,null,null);
        }
        var initial=currentInitialReview(order,policy);
        var stage=nextApprovalStage(order,policy,initial);
        String reason=approvalRestriction(order,policy,actor,role,stage,initial);
        return new Review(policy.version,reason==null,reason,null,stage,initial==null?null:initialEvidence(initial));
    }

    private InitialEvidence initialEvidence(QuoteInitialApproval a){
        return new InitialEvidence(a.quoteVersion,a.revisionNumber,a.reviewedTotal,a.policyVersion,a.escalationThreshold,
                a.separateDuties,a.reviewedAt,a.reviewedBy,a.reviewerRole);
    }

    private boolean escalated(SalesOrder order,QuoteApprovalPolicy policy){
        return policy.escalationThreshold!=null&&order.total.compareTo(policy.escalationThreshold)>=0;
    }

    private QuoteInitialApproval currentInitialReview(SalesOrder order,QuoteApprovalPolicy policy){
        return policy.multiStage&&escalated(order,policy)
                ?initialApprovals.findByOrderIdAndQuoteVersionAndPolicyVersion(order.id,order.version,policy.version).orElse(null):null;
    }

    private ApprovalStage nextApprovalStage(SalesOrder order,QuoteApprovalPolicy policy,QuoteInitialApproval initial){
        if(!policy.multiStage||!escalated(order,policy))return ApprovalStage.SINGLE;
        return initial==null?ApprovalStage.INITIAL:ApprovalStage.FINAL;
    }

    private String approvalRestriction(SalesOrder order,QuoteApprovalPolicy policy,String actor,AccountRole role,
                                       ApprovalStage stage,QuoteInitialApproval initial){
        if(!seniorApprover(role)&&role!=AccountRole.MANAGER)return "Only designated approval roles can approve quotations.";
        if(policy.separateDuties && (actor.equalsIgnoreCase(order.createdBy)||actor.equalsIgnoreCase(order.updatedBy)
                ||revisions.existsByOrderIdAndRecordedByIgnoreCase(order.id,actor)))
            return "A different reviewer must approve this quotation. You created or revised it.";
        if(stage!=ApprovalStage.INITIAL && escalated(order,policy) && !seniorApprover(role))
            return "This quotation total requires approval by a business owner or super admin.";
        if(stage==ApprovalStage.FINAL && actor.equalsIgnoreCase(initial.reviewedBy))
            return "A different business owner or super admin must perform the final approval.";
        return null;
    }

    private boolean seniorApprover(AccountRole role){
        return role==AccountRole.SUPER_ADMIN||role==AccountRole.BUSINESS_OWNER;
    }
    private QuoteApprovalPolicy defaultPolicy(){
        var policy=new QuoteApprovalPolicy();policy.id=1L;
        return policy;
    }
    private PolicyView policyView(QuoteApprovalPolicy policy){
        return new PolicyView(policy.version,policy.escalationThreshold==null?null:policy.escalationThreshold.toPlainString(),
                policy.separateDuties,policy.multiStage,policy.changedAt,policy.changedBy);
    }

    @Transactional(readOnly=true)
    public RevisionPage revisionHistory(long id,int page,int size) {
        if (page < 0 || size < 1 || size > 25) throw fail(BAD_REQUEST, "Use a non-negative page and size from 1 to 25.");
        if(!orders.existsById(id))throw fail(NOT_FOUND,"Order not found.");
        var result=revisions.findByOrderId(id,PageRequest.of(page,size,Sort.by("revisionNumber").descending()));
        var content=result.stream().map(r -> new RevisionView(r.id,r.revisionNumber,r.orderVersion,
                r.recordedAt,r.recordedBy,readSnapshot(r.snapshotJson))).toList();
        return new RevisionPage(content,page,size,result.getTotalElements(),result.getTotalPages());
    }

    private SalesOrder lockOrder(long id){
        return orders.lockById(id).orElseThrow(()->fail(NOT_FOUND,"Order not found."));
    }

    private void checkVersion(SalesOrder order,Long version){
        if(version==null || version<0)throw fail(BAD_REQUEST,"The reviewed quotation version is required.");
        if(!version.equals(order.version))throw fail(CONFLICT,"The quotation changed. Reopen and review the latest revision first.");
    }

    private void ensureSnapshot(SalesOrder order,List<SalesOrderLine> orderLines){
        if(!revisions.existsByOrderIdAndRevisionNumber(order.id,order.revisionNumber)){
            // Pre-migration quotations get their known baseline captured before approval or replacement.
            capture(order,toDetail(order,orderLines),orderLines,order.updatedBy,order.updatedAt);
        }
    }

    private void capture(SalesOrder order,OrderDetail snapshot,List<SalesOrderLine> quoteLines,String actor,Instant recordedAt) {
        var revision=new QuoteRevision();
        revision.orderId=order.id;
        revision.revisionNumber=order.revisionNumber;
        revision.orderVersion=order.version;
        revision.recordedAt=recordedAt;
        revision.recordedBy=actor;
        try{revision.snapshotJson=mapper.writeValueAsString(new StoredSnapshot(snapshot,quoteLines.stream().map(line->line.unitCost).toList()));}
        catch(JsonProcessingException e){throw new IllegalStateException("Could not encode quotation snapshot",e);}
        if(revision.snapshotJson.length()>100000)throw fail(BAD_REQUEST,"Quotation snapshot exceeds the supported size.");
        revisions.saveAndFlush(revision);
    }

    private OrderDetail readSnapshot(String raw){
        try{return mapper.readValue(raw,StoredSnapshot.class).detail();}
        catch(JsonProcessingException e){throw new IllegalStateException("Could not read quotation snapshot",e);}
    }

    private Map<Long,Product> validate(QuoteRequest request){
        if (request.customerId() == null || request.customerId() < 1 || request.warehouse() == null
                || request.warehouse().isBlank() || request.warehouse().length() > 80 || request.lines() == null
                || request.lines().isEmpty() || request.lines().size() > 30) {
            throw fail(BAD_REQUEST, "Enter a customer, warehouse and 1–30 lines.");
        }
        var itemIds = new HashSet<Long>();
        for (var item : request.lines()) {
            if (item == null || item.productId() == null || item.productId() < 1 || item.quantity() < 1 || item.quantity() > 1_000_000_000) {
                throw fail(BAD_REQUEST, "Each line needs a product ID and a valid quantity.");
            }
            if (!itemIds.add(item.productId())) throw fail(BAD_REQUEST, "Combine repeated products into one line.");
        }
        lockCustomer(request.customerId());
        return lockProducts(itemIds);
    }

    private List<SalesOrderLine> applyQuote(SalesOrder order,QuoteRequest request,Map<Long,Product> locked){
        order.customerId = request.customerId();
        order.warehouse = request.warehouse().strip().toUpperCase(Locale.ROOT);
        if (order.warehouse.length() > 80) throw fail(BAD_REQUEST, "Normalized warehouse exceeds 80 characters.");
        order.subtotal = MONEY_ZERO;
        order.tax = MONEY_ZERO;
        order.total = MONEY_ZERO;
        var quotedLines = new ArrayList<SalesOrderLine>();
        for (Items item : request.lines()) {
            Product p = locked.get(item.productId());
            var line = new SalesOrderLine();
            line.lineNumber = quotedLines.size() + 1;
            line.productId = p.id;
            line.sku = p.sku;
            line.productName = p.name;
            line.quantity = item.quantity();
            line.unitPrice = p.unitPrice;
            line.unitCost = p.unitCost;
            line.taxRate = p.taxRate;
            BigDecimal lineGross = money(p.unitPrice.multiply(BigDecimal.valueOf(line.quantity)));
            BigDecimal discount=item.discount()==null ? MONEY_ZERO : item.discount();
            if(discount.signum()<0||discount.scale()>2||discount.compareTo(lineGross)>0)
                throw fail(BAD_REQUEST,"Line discount must be non-negative, at most two decimals, and cannot exceed the catalogue subtotal.");
            line.discount=money(discount);
            line.subtotal=lineGross.subtract(line.discount);
            line.tax = money(line.subtotal.multiply(p.taxRate).movePointLeft(2));
            line.total = money(line.subtotal.add(line.tax));
            order.subtotal = money(order.subtotal.add(line.subtotal));
            order.tax = money(order.tax.add(line.tax));
            order.total = money(order.total.add(line.total));
            quotedLines.add(line);
        }
        return quotedLines;
    }

    private void persistLines(SalesOrder order,List<SalesOrderLine> quotedLines) {
        for (var line : quotedLines) line.orderId = order.id;
        lines.saveAllAndFlush(quotedLines);
    }

    private Instant instant(){return Instant.now().truncatedTo(java.time.temporal.ChronoUnit.MICROS);}

    @Transactional(readOnly=true)
    public AllocationPage allocationOptions(long id,long lineId,int page,int size){
        var order=orders.findById(id).orElseThrow(()->fail(NOT_FOUND,"Order not found."));
        if(order.state!=State.ORDERED&&order.state!=State.PARTIAL)throw fail(CONFLICT,"Allocation options are only available for an order awaiting delivery.");
        var line=lines.findById(lineId).filter(l->Objects.equals(l.orderId,order.id))
                .orElseThrow(()->fail(NOT_FOUND,"This line does not belong to the order."));
        var result=tracking.availableForAllocation(line.productId,order.warehouse,page,size);
        return new AllocationPage(result.getContent(),result.getNumber(),result.getSize(),result.getTotalElements(),result.getTotalPages());
    }

    @Transactional(readOnly=true,isolation=Isolation.REPEATABLE_READ)
    public ShipmentHistory shipmentHistory(long id,int page,int size){
        if(page<0||size<1||size>25)throw fail(BAD_REQUEST,"Use a non-negative shipment page and size from 1 to 25.");
        orders.findById(id).orElseThrow(()->fail(NOT_FOUND,"Order not found."));
        var orderLines=lines.findByOrderIdOrderByLineNumberAsc(id);
        var previous=shipped(orderLines);
        var history=shipments.findByOrderIdOrderByIdDesc(id,PageRequest.of(page,size));
        var entries=shipmentRows(history.stream().map(x->x.id).toList());
        var closure=closures.findById(id).map(row->{
            var items=closedLines.findByOrderIdOrderByOrderLineIdAsc(id).stream().map(l->
                    new ClosedLine(l.orderLineId,l.quantity,l.discount,l.subtotal,l.tax,l.subtotal.add(l.tax))).toList();
            return new ClosureView(row.reviewedVersion,row.reason,row.closedAt,row.closedBy,items);
        }).orElse(null);
        var cancelled=new HashMap<Long,Long>();
        if(closure!=null)closure.lines().forEach(l->cancelled.put(l.orderLineId(),l.quantity()));
        return new ShipmentHistory(orderLines.stream().map(l->{
            long units=previous.getOrDefault(l.id,0L);
            long closed=cancelled.getOrDefault(l.id,0L);
            return new ShipmentProgress(l.id,units,l.quantity-units-closed,closed);
        }).toList(),history.stream().map(row->shipmentView(row,entries.getOrDefault(row.id,List.of()))).toList(),
                page,history.getTotalPages(),closure);
    }

    @Transactional
    public OrderDetail closeRemainder(long id,CloseInput input,String actor,AccountRole role){
        if(role!=AccountRole.SUPER_ADMIN && role!=AccountRole.BUSINESS_OWNER && role!=AccountRole.MANAGER)
            throw fail(FORBIDDEN,"Only a manager, business owner, or administrator can close an undelivered remainder.");
        if(input==null || input.version()==null || input.version()<0 || input.reason()==null
                || input.reason().isBlank() || input.reason().length()>500
                || input.reason().codePoints().anyMatch(c->Character.isISOControl(c) && c!='\n' && c!='\r' && c!='\t'))
            throw fail(BAD_REQUEST,"Enter the reviewed order version and a reason of up to 500 characters.");
        String reason=input.reason().strip().replace("\r\n","\n").replace('\r','\n');
        var order=orders.lockById(id).orElseThrow(()->fail(NOT_FOUND,"Order not found."));
        if(order.state==State.SHORT_CLOSED){
            var closure=closures.findById(id).orElseThrow(()->fail(CONFLICT,"The order closure record is unavailable."));
            if(closure.reviewedVersion!=input.version() || !closure.reason.equals(reason))
                throw fail(CONFLICT,"The remainder was already closed with different review details.");
            return detail(order);
        }
        if(order.state!=State.PARTIAL)
            throw fail(CONFLICT,"Only a partially delivered order has an undelivered remainder to close.");
        if(!Objects.equals(order.version,input.version()))
            throw fail(CONFLICT,"The order changed after you reviewed it. Reopen it before closing the remainder.");

        var orderLines=lines.findByOrderIdOrderByLineNumberAsc(id);
        var previous=shipped(orderLines);
        var records=new ArrayList<OrderRemainderCloseLine>();
        for(var line:orderLines){
            long delivered=previous.getOrDefault(line.id,0L);
            if(delivered>line.quantity)throw fail(CONFLICT,"Shipment records exceed the ordered quantity.");
            long remaining=line.quantity-delivered;
            if(remaining==0)continue;
            var pricing=ShipmentPricing.slice(line,delivered,remaining);
            var entry=new OrderRemainderCloseLine();
            entry.orderLineId=line.id; entry.orderId=id; entry.quantity=remaining;
            entry.discount=pricing.discount(); entry.subtotal=pricing.subtotal(); entry.tax=pricing.tax();
            records.add(entry);
        }
        if(records.isEmpty()||previous.values().stream().noneMatch(q->q>0))
            throw fail(CONFLICT,"Both posted and undelivered quantities are required to close a remainder.");

        var closure=new OrderRemainderClose();
        closure.orderId=id; closure.reviewedVersion=input.version(); closure.reason=reason;
        closure.closedAt=instant(); closure.closedBy=actor;
        closures.saveAndFlush(closure);
        closedLines.saveAllAndFlush(records);
        order.state=State.SHORT_CLOSED; order.updatedAt=closure.closedAt; order.updatedBy=actor;
        orders.saveAndFlush(order);
        recordStaffOutcome(order);
        return toDetail(order,orderLines);
    }

    @Transactional
    public ShipmentView ship(long id,ShipmentInput input,String actor){
        var selected=normalizeShipment(input);
        var order=orders.lockById(id).orElseThrow(()->fail(NOT_FOUND,"Order not found."));
        var retry=shipments.findByOrderIdAndReference(id,selected.reference());
        if(retry.isPresent()){
            var row=retry.get();
            if(!row.fingerprint.equals(selected.fingerprint()))
                throw fail(CONFLICT,"This shipment reference has already been used for a different delivery.");
            return shipmentView(row,shipmentRows(List.of(row.id)).getOrDefault(row.id,List.of()));
        }
        if(order.state!=State.ORDERED&&order.state!=State.PARTIAL)
            throw fail(CONFLICT,"Only an ordered or partially delivered order can accept a shipment.");
        var orderLines=lines.findByOrderIdOrderByLineNumberAsc(id);
        var previous=shipped(orderLines);
        var chosen=orderLines.stream().filter(line->selected.lines().containsKey(line.id)).toList();
        if(chosen.size()!=selected.lines().size())throw fail(BAD_REQUEST,"Each shipment line must belong to this order.");
        for(var line:chosen){
            long remaining=line.quantity-previous.getOrDefault(line.id,0L);
            if(selected.lines().get(line.id)>remaining)
                throw fail(CONFLICT,"Shipment exceeds remaining quantity for "+line.sku+".");
        }
        lockCustomer(order.customerId);
        var locked=lockProducts(chosen.stream().map(line->line.productId).toList());
        var assigned=validateAllocations(selected.allocations(),chosen,locked,selected.lines());
        var shipment=new SalesShipment();
        shipment.orderId=id; shipment.reference=selected.reference(); shipment.fingerprint=selected.fingerprint();
        shipment.recordedAt=instant(); shipment.recordedBy=actor;
        shipments.saveAndFlush(shipment);
        var records=new ArrayList<SalesShipmentLine>();
        var movements=new ArrayList<SalesOrderStockAllocation>();
        for(var line:chosen){
            long quantity=selected.lines().get(line.id);
            var pricing=ShipmentPricing.slice(line,previous.getOrDefault(line.id,0L),quantity);
            var saleInput=new SaleService.SaleInput("CRMSHIP:"+shipment.id+":"+line.lineNumber,order.customerId,
                    line.productId,order.warehouse,quantity);
            var amounts=new SaleService.ShipmentAmounts(line.unitPrice,line.unitCost,pricing.discount(),pricing.tax());
            var result=sales.postShipment(saleInput,amounts,assigned.getOrDefault(line.id,List.of()),actor);
            if(result.sale().subtotal.compareTo(pricing.subtotal())!=0 || result.sale().unitCost.compareTo(line.unitCost)!=0)
                throw fail(CONFLICT,"Posted shipment amounts do not match the quote.");
            addAllocations(movements,line,result);
            var row=new SalesShipmentLine();
            row.shipmentId=shipment.id; row.orderLineId=line.id; row.saleId=result.sale().id; row.quantity=quantity;
            row.discount=pricing.discount(); row.subtotal=pricing.subtotal(); row.tax=pricing.tax();
            records.add(row);
        }
        shippedLines.saveAllAndFlush(records);
        if(!movements.isEmpty())stockAllocations.saveAllAndFlush(movements);
        order.state=orderLines.stream().allMatch(l->previous.getOrDefault(l.id,0L)+selected.lines().getOrDefault(l.id,0L)==l.quantity)
                ?State.DELIVERED:State.PARTIAL;
        order.updatedAt=shipment.recordedAt; order.updatedBy=actor;
        orders.saveAndFlush(order);
        recordStaffOutcome(order);
        return shipmentView(shipment,records);
    }

    private ShipmentSelection normalizeShipment(ShipmentInput input){
        if(input==null||input.reference()==null||input.lines()==null||input.lines().isEmpty()||input.lines().size()>30)
            throw fail(BAD_REQUEST,"Enter a shipment reference and one to 30 order lines.");
        String reference=input.reference().strip().toUpperCase(Locale.ROOT);
        if(!reference.matches("[A-Z0-9][A-Z0-9._:-]{0,79}"))throw fail(BAD_REQUEST,"Enter a valid unique shipment reference.");
        var quantities=new TreeMap<Long,Long>();
        for(var line:input.lines()){
            if(line==null||line.lineId()==null||line.lineId()<1||line.quantity()<1||line.quantity()>1_000_000_000L
                    ||quantities.putIfAbsent(line.lineId(),line.quantity())!=null)
                throw fail(BAD_REQUEST,"Choose every shipped order line once and enter a valid quantity.");
        }
        var allocations=input.allocations()==null?List.<AllocationInput>of():input.allocations();
        if(allocations.size()>1000||allocations.stream().anyMatch(a->a==null||a.lineId()==null||a.identityId()==null))
            throw fail(BAD_REQUEST,"Choose up to 1000 valid stock identities.");
        var sorted=allocations.stream().sorted(Comparator.comparing(AllocationInput::lineId)
                .thenComparing(AllocationInput::identityId).thenComparingLong(AllocationInput::quantity)).toList();
        var canonical=new StringBuilder();
        quantities.forEach((line,q)->canonical.append(line).append(':').append(q).append(';'));
        canonical.append('|');
        for(var a:sorted)canonical.append(a.lineId()).append(':').append(a.identityId()).append(':').append(a.quantity()).append(';');
        try {
            String hash=HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(canonical.toString().getBytes(StandardCharsets.US_ASCII)));
            return new ShipmentSelection(reference,Map.copyOf(quantities),sorted,hash);
        } catch(NoSuchAlgorithmException e){throw new IllegalStateException(e);}
    }

    private Map<Long,Long> shipped(List<SalesOrderLine> orderLines){
        var totals=new HashMap<Long,Long>();
        if(orderLines.isEmpty())return totals;
        for(var l:shippedLines.totals(orderLines.stream().map(row->row.id).toList()))totals.put(l.getLineId(),l.getQuantity());
        for(var line:orderLines)if(line.postedSaleId!=null)totals.put(line.id,line.quantity);
        return totals;
    }
    private Map<Long,List<SalesShipmentLine>> shipmentRows(List<Long> ids){
        var rows=new HashMap<Long,List<SalesShipmentLine>>();
        if(!ids.isEmpty())for(var l:shippedLines.findByShipmentIdInOrderByIdAsc(ids))
            rows.computeIfAbsent(l.shipmentId,key->new ArrayList<>()).add(l);
        return rows;
    }
    private ShipmentView shipmentView(SalesShipment row,List<SalesShipmentLine> entries){
        return new ShipmentView(row.id,row.reference,row.recordedAt,row.recordedBy,entries.stream().map(l->
                new ShippedLine(l.orderLineId,l.saleId,l.quantity,l.discount,l.subtotal,l.tax,l.subtotal.add(l.tax))).toList());
    }

    @Transactional
    public OrderDetail deliverOrder(long id,DeliveryRequest request,String actor){
        List<AllocationInput> selection=request==null||request.allocations()==null?List.of():request.allocations();
        return transitionWithSelections(id,Action.DELIVER,selection,actor);
    }

    @Transactional
    public OrderDetail transition(long id, Action action, String actor) {
        return transitionWithSelections(id,action,List.of(),actor);
    }

    private OrderDetail transitionWithSelections(long id,Action action,List<AllocationInput> selection,String actor){
        var order = orders.lockById(id).orElseThrow(() -> fail(NOT_FOUND, "Order not found."));
        var orderLines = lines.findByOrderIdOrderByLineNumberAsc(id);
        State next = switch (action) {
            case ORDER -> require(order.state, State.APPROVED, State.ORDERED);
            case DELIVER -> {
                require(order.state, State.ORDERED, State.DELIVERED);
                deliver(order, orderLines, selection, actor);
                yield State.DELIVERED;
            }
            case CANCEL -> {
                if (order.state != State.QUOTATION && order.state != State.APPROVED && order.state != State.ORDERED) {
                    throw fail(CONFLICT, "Only a not-yet-delivered order can be cancelled.");
                }
                yield State.CANCELLED;
            }
        };
        order.state = next;
        order.updatedAt = Instant.now();
        order.updatedBy = actor;
        orders.saveAndFlush(order);
        recordStaffOutcome(order);
        return toDetail(order, orderLines);
    }

    private void recordStaffOutcome(SalesOrder order){
        if(order.state==State.DELIVERED||order.state==State.SHORT_CLOSED||order.state==State.CANCELLED)
            staffOutcomes.ifAvailable(ledger->ledger.recordOrder(order.id,order.state,order.updatedAt));
    }

    private void deliver(SalesOrder order, List<SalesOrderLine> orderLines,List<AllocationInput> selections,String actor) {
        if (orderLines.isEmpty() || orderLines.stream().anyMatch(line -> line.postedSaleId != null)) {
            throw fail(CONFLICT, "Order line records are not available for delivery.");
        }
        var locked=lockQuoteProducts(order,orderLines);
        var quantities=new HashMap<Long,Long>();
        orderLines.forEach(line->quantities.put(line.id,line.quantity));
        var byLine=validateAllocations(selections,orderLines,locked,quantities);
        var issuedRows=new ArrayList<SalesOrderStockAllocation>();
        for (var line : orderLines) {
            String reference = String.format(Locale.ROOT, "CRMORD:%d:%d", order.id, line.lineNumber);
            var saleInput=new SaleService.SaleInput(reference, order.customerId, line.productId,order.warehouse,line.quantity);
            Sale posted;
            var selected=byLine.getOrDefault(line.id,List.of());
            if(selected.isEmpty()){
                posted=sales.postQuoted(saleInput,line.discount,actor);
            }else{
                var result=sales.postQuotedTracked(saleInput,line.discount,selected,actor);
                posted=result.sale();
                addAllocations(issuedRows,line,result);
            }
            if (line.total.compareTo(posted.total) != 0 || line.tax.compareTo(posted.tax) != 0
                    || line.subtotal.compareTo(posted.subtotal) != 0 || line.unitCost.compareTo(posted.unitCost) != 0
                    || line.discount.compareTo(posted.discount) != 0) {
                throw fail(CONFLICT, "Posted sale amounts do not match the quote; delivery was not recorded.");
            }
            line.postedSaleId = posted.id;
        }
        lines.saveAllAndFlush(orderLines);
        if(!issuedRows.isEmpty())stockAllocations.saveAllAndFlush(issuedRows);
    }

    private void addAllocations(List<SalesOrderStockAllocation> rows,SalesOrderLine line,SaleService.TrackedPosting posted){
        for(var allocated:posted.allocations()){
            var row=new SalesOrderStockAllocation();
            row.orderLineId=line.id; row.saleId=posted.sale().id; row.identityId=allocated.identityId();
            row.code=allocated.code(); row.quantity=allocated.quantity(); row.ledgerId=allocated.ledgerId(); rows.add(row);
        }
    }
    private Map<Long,Product> lockQuoteProducts(SalesOrder order,List<SalesOrderLine> orderLines){
        lockCustomer(order.customerId);
        var locked=lockProducts(orderLines.stream().map(line->line.productId).toList());
        for(var line:orderLines){
            var p=locked.get(line.productId);
            if(p.unitPrice.compareTo(line.unitPrice)!=0||p.unitCost.compareTo(line.unitCost)!=0||p.taxRate.compareTo(line.taxRate)!=0)
                throw fail(CONFLICT,"Quoted price, cost or tax changed for "+line.sku+". Restore the reviewed catalog values before delivering.");
        }
        return locked;
    }
    private Map<Long,List<StockTrackingService.IssueAllocation>> validateAllocations(
           List<AllocationInput> input,List<SalesOrderLine> orderLines,Map<Long,Product> locked,Map<Long,Long> quantities){
        if(input.size()>1000)throw fail(BAD_REQUEST,"At most 1000 lot or serial allocations can be posted at once.");
        var lineIds=new HashSet<Long>();
        for(var line:orderLines)lineIds.add(line.id);
        var seen=new HashSet<Long>();
        var matches=new HashMap<Long,List<StockTrackingService.IssueAllocation>>();
        for(var selected:input){
            if(selected==null||selected.lineId()==null||!lineIds.contains(selected.lineId())||selected.identityId()==null
                  ||selected.identityId()<1||selected.quantity()<1||selected.quantity()>1_000_000_000L)
                throw fail(BAD_REQUEST,"Each allocation must name an actual order line, identity and valid quantity.");
            if(!seen.add(selected.identityId()))throw fail(BAD_REQUEST,"Choose each identity only once in an order.");
            matches.computeIfAbsent(selected.lineId(),key->new ArrayList<>())
                    .add(new StockTrackingService.IssueAllocation(selected.identityId(),selected.quantity()));
        }
        for(var line:orderLines){
            var allocated=matches.getOrDefault(line.id,List.of());
            var mode=locked.get(line.productId).trackingMode;
            if(mode==Product.TrackingMode.NONE&&!allocated.isEmpty())
                throw fail(BAD_REQUEST,"A non-tracked order line cannot have an identity allocation: "+line.sku);
            if(mode!=Product.TrackingMode.NONE&&allocated.stream().mapToLong(StockTrackingService.IssueAllocation::quantity).sum()!=quantities.get(line.id))
                throw fail(CONFLICT,"Allocate the exact quantity of lot or serial stock for "+line.sku+" before delivery.");
            if(mode==Product.TrackingMode.SERIAL&&allocated.stream().anyMatch(a->a.quantity()!=1))
                throw fail(BAD_REQUEST,"Each allocated serial must have quantity one: "+line.sku);
        }
        return matches;
    }

    private void lockCustomer(long id) {
        contacts.lockByIdAndKind(id, Contact.Kind.CUSTOMER).orElseThrow(() -> fail(NOT_FOUND, "Customer not found."));
    }

    private Map<Long, Product> lockProducts(Collection<Long> ids) {
        var result = new HashMap<Long, Product>();
        for (long id : ids.stream().sorted().toList()) {
            Product product = org.hibernate.Hibernate.unproxy(products.lockById(id).orElseThrow(() -> fail(NOT_FOUND, "Product #" + id + " was not found.")),Product.class);
            if (!product.active) throw fail(CONFLICT, "Product " + product.sku + " is inactive.");
            result.put(id, product);
        }
        return result;
    }

    private BigDecimal money(BigDecimal input) {
        BigDecimal result = input.setScale(2, RoundingMode.HALF_UP);
        if (result.precision() > 19) throw fail(BAD_REQUEST, "The quotation amount exceeds the supported range.");
        return result;
    }

    private State require(State state, State expected, State next) {
        if (state != expected) throw fail(CONFLICT, "This order must be " + expected + " before " + next + ".");
        return next;
    }

    private OrderDetail detail(SalesOrder order) {
        return toDetail(order, lines.findByOrderIdOrderByLineNumberAsc(order.id));
    }

    private OrderDetail toDetail(SalesOrder order, List<SalesOrderLine> items) {
        var modes=new HashMap<Long,Product.TrackingMode>();
        products.findAllById(items.stream().map(line->line.productId).distinct().toList())
                .forEach(p->{var actual=org.hibernate.Hibernate.unproxy(p,Product.class);modes.put(actual.id,actual.trackingMode);});
        var issued=new HashMap<Long,List<AllocationView>>();
        if(items.stream().anyMatch(line->line.postedSaleId!=null)){
            for(var row:stockAllocations.findByOrderLineIdInOrderByIdAsc(items.stream().map(line->line.id).toList()))
                issued.computeIfAbsent(row.orderLineId,id->new ArrayList<>())
                       .add(new AllocationView(row.identityId,row.code,row.quantity,row.ledgerId));
        }
        return new OrderDetail(summarize(order), items.stream().map(line -> new LineView(line.id, line.lineNumber,
                line.productId, line.sku, line.productName, line.quantity, line.unitPrice, line.taxRate, line.discount,
                line.subtotal, line.tax, line.total, line.postedSaleId,modes.get(line.productId),issued.getOrDefault(line.id,List.of()))).toList());
    }

    private OrderSummary summarize(SalesOrder order) {
        return new OrderSummary(order.id, order.version, order.revisionNumber, String.format(Locale.ROOT, "ORD-%08d", order.id), order.customerId, order.warehouse,
                order.state, order.subtotal, order.tax, order.total, order.createdAt, order.updatedAt);
    }

    private static ResponseStatusException fail(HttpStatus status, String message) {
        return new ResponseStatusException(status, message);
    }
}
