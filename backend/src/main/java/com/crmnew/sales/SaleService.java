package com.crmnew.sales;
import com.crmnew.catalog.*;
import com.crmnew.contacts.*;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.math.*;
import java.time.Instant;
import java.util.Locale;
import java.util.List;
import com.crmnew.tracking.StockTrackingService;
import org.springframework.data.domain.*;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;
@Service
public class SaleService {
 public record DirectAllocation(@NotNull @Positive Long identityId,@Min(1) @Max(1_000_000_000L) long quantity){}
 public record SaleInput(@NotBlank @Size(max=80) String reference,@NotNull @Positive Long customerId,@NotNull @Positive Long productId,
    @NotBlank @Size(max=80) String warehouse,@Min(1) @Max(1000000000) long quantity,
    @Size(max=1000) List<@NotNull @Valid DirectAllocation> allocations){
  public SaleInput(String reference,Long customerId,Long productId,String warehouse,long quantity){
   this(reference,customerId,productId,warehouse,quantity,null);
  }
 }
 public record DirectOptions(Product.TrackingMode mode,Page<StockTrackingService.AllocationOption> options){}
 public record PaymentInput(@NotBlank @Size(max=80) String reference,@NotNull @DecimalMin("0.01") @Digits(integer=17,fraction=2) BigDecimal amount,@NotNull Payment.Method method){}
 public record ShipmentAmounts(BigDecimal unitPrice,BigDecimal unitCost,BigDecimal discount,BigDecimal tax){}
 public record TrackedPosting(Sale sale,List<StockTrackingService.IssuedAllocation> allocations){}
 private final SaleRepository sales; private final PaymentRepository payments; private final ProductRepository products; private final ContactRepository contacts; private final CatalogService catalog; private final StockTrackingService tracking;
 public SaleService(SaleRepository sales,PaymentRepository payments,ProductRepository products,ContactRepository contacts,CatalogService catalog,StockTrackingService tracking){this.sales=sales;this.payments=payments;this.products=products;this.contacts=contacts;this.catalog=catalog;this.tracking=tracking;}
 private Pageable page(int page,int size){if(page<0||size<1||size>100)throw new ResponseStatusException(HttpStatus.BAD_REQUEST);return PageRequest.of(page,size,Sort.by("id").descending());}
 private BigDecimal money(BigDecimal n){BigDecimal rounded=n.setScale(2,RoundingMode.HALF_UP);if(rounded.precision()>19)throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"Amount too large");return rounded;}
 @Transactional(readOnly=true) public Page<Sale> purchases(long customerId,int page,int size){
  return sales.findByCustomerId(customerId,page(page,size));
 }
 public record Basket(@NotEmpty @Size(max=50) List<@Valid @NotNull SaleInput> lines){}
 @Transactional public List<Sale> checkout(Basket basket,String actor){
  var lines=basket.lines();
  if(lines.stream().map(SaleInput::customerId).distinct().count()!=1)
   throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"Choose one customer per purchase.");
  var posted=new java.util.ArrayList<Sale>();
  for(var line:lines)posted.add(post(line,actor));
  return posted;
 }
 @Transactional public Sale post(SaleInput input,String actor){
  var selections=input.allocations();
  if(selections==null||selections.isEmpty())return postWithDiscount(input,BigDecimal.ZERO,null,List.of(),actor).sale();
  if(selections.size()>1000||selections.stream().anyMatch(a->a==null||a.identityId()==null||a.identityId()<1||a.quantity()<1||a.quantity()>1_000_000_000L)
       ||selections.stream().mapToLong(DirectAllocation::quantity).sum()!=input.quantity())
   throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"Allocation quantities must exactly match the posted sale quantity.");
  var issues=selections.stream().map(a->new StockTrackingService.IssueAllocation(a.identityId(),a.quantity())).toList();
  var result=postWithDiscount(input,BigDecimal.ZERO,null,issues,actor);
  tracking.recordDirectIssue(result.sale().id,result.allocations());
  return result.sale();
 }
 @Transactional(readOnly=true)
 public DirectOptions directOptions(long productId,String warehouse,int page,int size){
  return new DirectOptions(tracking.mode(productId),tracking.availableForAllocation(productId,warehouse,page,size));
 }
 /** Trusted order orchestration only; the public direct-sale request never accepts discounts. */
 @Transactional public Sale postQuoted(SaleInput i,BigDecimal discount,String actor){return postWithDiscount(i,discount,null,List.of(),actor).sale();}
 /** Order-only tracked posting. The order service records its own line and sale provenance. */
 @Transactional(propagation=org.springframework.transaction.annotation.Propagation.MANDATORY)
 public TrackedPosting postQuotedTracked(SaleInput i,BigDecimal discount,List<StockTrackingService.IssueAllocation> allocations,String actor){
  if(allocations==null||allocations.isEmpty()||allocations.size()>1000||allocations.stream().anyMatch(a->a==null||a.quantity()<1||a.quantity()>1_000_000_000L)
     || allocations.stream().mapToLong(StockTrackingService.IssueAllocation::quantity).sum()!=i.quantity())
   throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"Allocation quantities must exactly match the posted quantity.");
  return postWithDiscount(i,discount,null,List.copyOf(allocations),actor);
 }
 /** Order shipment's tax is a cumulative quote delta, preserving penny accuracy across shipments. */
 @Transactional(propagation=org.springframework.transaction.annotation.Propagation.MANDATORY)
 public TrackedPosting postShipment(SaleInput i,ShipmentAmounts amounts,List<StockTrackingService.IssueAllocation> allocations,String actor){
  if(amounts==null||!validMoney(amounts.unitPrice())||!validMoney(amounts.unitCost())||!validMoney(amounts.tax())
      ||allocations==null||allocations.size()>1000
      ||allocations.stream().anyMatch(a->a==null||a.quantity()<1||a.quantity()>1_000_000_000L)
      ||!allocations.isEmpty()&&allocations.stream().mapToLong(StockTrackingService.IssueAllocation::quantity).sum()!=i.quantity())
    throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"Invalid shipment allocation or pricing.");
  return postWithDiscount(i,amounts.discount(),amounts,List.copyOf(allocations),actor);
 }
 private boolean validMoney(BigDecimal v){return v!=null&&v.signum()>=0&&v.scale()<=2&&v.precision()<=19;}
 private TrackedPosting postWithDiscount(SaleInput i,BigDecimal discount,ShipmentAmounts shipment,List<StockTrackingService.IssueAllocation> allocations,String actor){
 if(i.quantity()<1||i.quantity()>1000000000)throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
 contacts.lockByIdAndKind(i.customerId(),Contact.Kind.CUSTOMER).orElseThrow(()->new ResponseStatusException(HttpStatus.NOT_FOUND,"Customer not found"));
 Product p=org.hibernate.Hibernate.unproxy(products.lockById(i.productId()).orElseThrow(()->new ResponseStatusException(HttpStatus.NOT_FOUND,"Product not found")),Product.class);
 if(!p.active)throw new ResponseStatusException(HttpStatus.CONFLICT,"Inactive product");
 if(allocations.isEmpty()&&p.trackingMode!=Product.TrackingMode.NONE)
  throw new ResponseStatusException(HttpStatus.CONFLICT,"Choose exact lot or serial units for this tracked product.");
 if(!allocations.isEmpty()&&p.trackingMode==Product.TrackingMode.NONE)
  throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"A non-tracked product cannot have an identity allocation.");
 BigDecimal unitPrice=shipment==null?p.unitPrice:shipment.unitPrice();
 BigDecimal unitCost=shipment==null?p.unitCost:shipment.unitCost();
 BigDecimal gross=money(unitPrice.multiply(BigDecimal.valueOf(i.quantity())));
 if(discount==null||discount.scale()>2||discount.signum()<0||discount.compareTo(gross)>0)throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"Line discount exceeds the allowed subtotal or precision.");
 Sale s=new Sale();s.reference=i.reference().trim();s.customerId=i.customerId();s.productId=p.id;s.warehouse=i.warehouse().trim().toUpperCase(Locale.ROOT);s.quantity=i.quantity();s.unitPrice=unitPrice;s.unitCost=unitCost;s.discount=money(discount);s.subtotal=gross.subtract(s.discount);s.tax=shipment==null?money(s.subtotal.multiply(p.taxRate).movePointLeft(2)):money(shipment.tax());s.total=money(s.subtotal.add(s.tax));s.paid=BigDecimal.ZERO.setScale(2);s.postedAt=Instant.now();s.postedBy=actor;
 sales.saveAndFlush(s);
 if(!allocations.isEmpty())
  return new TrackedPosting(s,tracking.issueForSale(p.id,s.warehouse,s.id,allocations,actor));
 catalog.move(new CatalogService.StockInput(p.id,s.warehouse,s.quantity,CatalogService.Direction.OUT,"SALE:"+s.id),actor);
 return new TrackedPosting(s,List.of());
 }
 @Transactional public Payment pay(long id,PaymentInput input,String actor){
  if(input.method()!=Payment.Method.CASH)
   throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"New customer payments must be recorded as cash.");
  if(input.amount()==null||input.amount().signum()<=0||input.amount().scale()>2
      ||input.reference()==null||input.reference().isBlank()||input.reference().length()>80)
   throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"Enter a valid cash amount and receipt reference.");
  String reference=input.reference().trim();
  BigDecimal amount=money(input.amount());
  // Lock first: simultaneous retries for this sale must see the committed receipt.
  Sale sale=sales.lockById(id).orElseThrow(()->new ResponseStatusException(HttpStatus.NOT_FOUND));
  var existing=payments.findByReference(reference);
  if(existing.isPresent()){
   Payment receipt=existing.get();
   if(receipt.saleId.equals(id)&&receipt.method==input.method()&&receipt.amount.compareTo(amount)==0)
    return receipt;
   throw new ResponseStatusException(HttpStatus.CONFLICT,"That receipt reference is already in use.");
  }
  if(amount.compareTo(sale.total.subtract(sale.paid).subtract(sale.credited))>0)
   throw new ResponseStatusException(HttpStatus.CONFLICT,"Payment exceeds outstanding balance.");
  Payment receipt=new Payment();receipt.reference=reference;receipt.saleId=id;receipt.amount=amount;
  receipt.method=input.method();receipt.recordedAt=Instant.now();receipt.recordedBy=actor;
  payments.saveAndFlush(receipt);sale.paid=money(sale.paid.add(amount));sales.saveAndFlush(sale);
  return receipt;
 }
 public record CashReceipt(long id,String reference,Instant recordedAt,BigDecimal amount,
                           long saleId,String saleReference,long customerId){}
 @Transactional(readOnly=true)
 public CashReceipt cashReceipt(long id) {
  Payment p=payments.findById(id).filter(payment->payment.method==Payment.Method.CASH)
      .orElseThrow(()->new ResponseStatusException(HttpStatus.NOT_FOUND,"Cash receipt not found."));
  Sale s=sales.findById(p.saleId).orElseThrow(()->new ResponseStatusException(HttpStatus.NOT_FOUND,"Cash receipt not found."));
  return new CashReceipt(p.id,p.reference,p.recordedAt,p.amount,s.id,s.reference,s.customerId);
 }
 @Transactional(readOnly=true) public Page<Sale> list(int page,int size){return sales.findAll(page(page,size));}
 @Transactional(readOnly=true) public Page<Payment> payments(Long id,int page,int size){return id==null?payments.findAll(page(page,size)):payments.findBySaleId(id,page(page,size));}
}
