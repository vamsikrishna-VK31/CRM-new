package com.crmnew.catalog;
import jakarta.validation.constraints.*;
import com.crmnew.shared.LiteralSearch;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.*;
import org.springframework.data.domain.*;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;
@Service
public class CatalogService {
 public record ProductInput(@NotBlank @Size(max=80) String sku,@NotBlank @Size(max=180) String name,@Size(max=80) String barcode,@Size(max=255) String category,@Size(max=255) String brand,@Size(max=255) String imageUrl,@NotNull @DecimalMin("0") @Digits(integer=17,fraction=2) BigDecimal unitPrice,@NotNull @DecimalMin("0") @Digits(integer=17,fraction=2) BigDecimal unitCost,@NotNull @DecimalMin("0") @DecimalMax("100") @Digits(integer=3,fraction=2) BigDecimal taxRate,@Min(0) long reorderLevel,boolean active,Long version){}
 public record StockInput(@NotNull Long productId,@NotBlank @Size(max=80) String warehouse,@Min(1) @Max(1000000000) long quantity,@NotNull Direction direction,@NotBlank @Size(max=180) String reference){}
 public record TransferInput(@NotNull Long productId,@NotBlank @Size(max=80) String fromWarehouse,@NotBlank @Size(max=80) String toWarehouse,@Min(1) @Max(1000000000) long quantity,@NotBlank @Size(max=180) String reference){}
 public enum Direction {IN,OUT}
 public enum StockFilter {ALL,IN_STOCK,LOW_STOCK,OUT_OF_STOCK,INACTIVE}
 public record ProductView(Long id,Long version,String sku,String name,String barcode,String category,String brand,String imageUrl,BigDecimal unitPrice,BigDecimal unitCost,BigDecimal taxRate,long reorderLevel,boolean active,long stockQuantity,String stockStatus,Product.TrackingMode trackingMode){}
 public record PriceChange(long id,long productVersion,BigDecimal previousPrice,BigDecimal newPrice,
   BigDecimal previousCost,BigDecimal newCost,BigDecimal previousTax,BigDecimal newTax,Instant recordedAt,String recordedBy){}
 private final ProductRepository products; private final StockMovementRepository movements;
 private final ProductPriceRevisionRepository priceRevisions;
 public CatalogService(ProductRepository products,StockMovementRepository movements,ProductPriceRevisionRepository priceRevisions){
   this.products=products;this.movements=movements;this.priceRevisions=priceRevisions;
 }
 private Pageable page(int page,int size){if(page<0||size<1||size>100)throw new ResponseStatusException(HttpStatus.BAD_REQUEST);return PageRequest.of(page,size,Sort.by("id").descending());}
 private Product get(long id){return products.findById(id).orElseThrow(()->new ResponseStatusException(HttpStatus.NOT_FOUND));}
 private Product lock(long id){
  var locked=products.lockById(id).orElseThrow(()->new ResponseStatusException(HttpStatus.NOT_FOUND));
  // Other transactional workflows may already hold a lazy Product proxy.
  return org.hibernate.Hibernate.unproxy(locked,Product.class);
 }
 private ProductView view(Product p){return view(p,movements.total(p.id));}
 private ProductView view(Product p,long stock){return new ProductView(p.id,p.version,p.sku,p.name,p.barcode,p.category,p.brand,p.imageUrl,p.unitPrice,p.unitCost,p.taxRate,p.reorderLevel,p.active,stock,stock<=0?"OUT_OF_STOCK":stock<=p.reorderLevel?"LOW_STOCK":"IN_STOCK",p.trackingMode);}
 @Transactional(readOnly=true)
 public Page<ProductView> list(int page,int size,String query,String category,String brand,StockFilter state){
  if(page>100_000||query.length()>180||category.length()>255||brand.length()>255)
   throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"Catalog search is too long or page is out of range.");
  var pageable=page(page,size);
  String pattern=LiteralSearch.contains(query), categoryName=LiteralSearch.normalized(category), brandName=LiteralSearch.normalized(brand);
  Page<Product> rows=pattern.isEmpty()&&categoryName.isEmpty()&&brandName.isEmpty()&&state==StockFilter.ALL
     ? products.findAll(pageable) : products.filter(pattern,categoryName,brandName,state.name(),pageable);
  if(rows.isEmpty())return rows.map(p->view(p,0));
  Map<Long,Long> balances=new HashMap<>();
  movements.totals(rows.getContent().stream().map(p->p.id).toList()).forEach(t->balances.put(t.getProductId(),t.getQuantity()));
  return rows.map(p->view(p,balances.getOrDefault(p.id,0L)));
 }
 @Transactional(readOnly=true) public ProductView detail(long id){return view(get(id));}
 @Transactional public ProductView create(ProductInput input){Product p=new Product();apply(p,input);return view(products.saveAndFlush(p));}
 @Transactional public ProductView update(long id,ProductInput input,String actor){
  Product p=lock(id);
  if(!Objects.equals(p.version,input.version()))throw new ResponseStatusException(HttpStatus.CONFLICT,"Stale product");
  var price=p.unitPrice;var cost=p.unitCost;var tax=p.taxRate;
  apply(p,input);
  products.saveAndFlush(p);
  if(price.compareTo(p.unitPrice)!=0||cost.compareTo(p.unitCost)!=0||tax.compareTo(p.taxRate)!=0)
   priceRevisions.save(new ProductPriceRevision(p,price,cost,tax,actor));
  return view(p);
 }
 @Transactional(readOnly=true)
 public Page<PriceChange> priceHistory(long productId,int page,int size){
  if(page>100_000)throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"Invalid history page");
  get(productId);
  return priceRevisions.findByProductId(productId,page(page,size)).map(r->new PriceChange(r.id,r.productVersion,
     r.previousPrice,r.newPrice,r.previousCost,r.newCost,r.previousTax,r.newTax,r.recordedAt,r.recordedBy));
 }
 private void apply(Product p,ProductInput i){p.sku=i.sku().trim();p.name=i.name().trim();p.barcode=i.barcode()==null||i.barcode().isBlank()?null:i.barcode().trim();p.category=i.category();p.brand=i.brand();p.imageUrl=i.imageUrl();p.unitPrice=i.unitPrice();p.unitCost=i.unitCost();p.taxRate=i.taxRate();p.reorderLevel=i.reorderLevel();p.active=i.active();}
 private String warehouse(String s){return s.trim().toUpperCase(Locale.ROOT);}
 private StockMovement append(long id,String wh,long quantity,String reference,String actor){StockMovement m=new StockMovement();m.productId=id;m.warehouse=wh;m.quantity=quantity;m.reference=reference;m.recordedAt=Instant.now();m.recordedBy=actor;return movements.save(m);}
 private void checkBalance(long id,String wh,long quantity){if(movements.balance(id,wh)<quantity)throw new ResponseStatusException(HttpStatus.CONFLICT,"Insufficient stock");}
 private void requireUntracked(Product p){
  if(p.trackingMode!=Product.TrackingMode.NONE)
   throw new ResponseStatusException(HttpStatus.CONFLICT,"This product requires a lot or serial allocation; use Stock Tracking");
 }
 @Transactional public StockMovement move(StockInput i,String actor){
  Product p=lock(i.productId());requireUntracked(p);return applyLockedMove(p,i,actor);
 }
 /** Internal quantity boundary for StockTrackingService, which records the matching identity event in its enclosing transaction. */
 @Transactional(propagation=org.springframework.transaction.annotation.Propagation.MANDATORY)
 public StockMovement moveWithTracking(StockInput i,String actor,Product.TrackingMode mode){
  Product p=lock(i.productId());
  if(mode==null||mode==Product.TrackingMode.NONE||p.trackingMode!=mode)
   throw new ResponseStatusException(HttpStatus.CONFLICT,"Product tracking mode does not match");
  return applyLockedMove(p,i,actor);
 }
 private StockMovement applyLockedMove(Product p,StockInput i,String actor){
  if(!p.active)throw new ResponseStatusException(HttpStatus.CONFLICT,"Inactive product");
  String wh=warehouse(i.warehouse());long qty=i.quantity();
  if(qty<=0||qty>1_000_000_000L||i.direction()==null)throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
  if(i.direction()==Direction.OUT){checkBalance(p.id,wh,qty);qty=-qty;}
  return append(p.id,wh,qty,i.reference(),actor);
 }
 @Transactional public List<StockMovement> transfer(TransferInput i,String actor){
  Product p=lock(i.productId());requireUntracked(p);
  if(!p.active)throw new ResponseStatusException(HttpStatus.CONFLICT);
  String from=warehouse(i.fromWarehouse()),to=warehouse(i.toWarehouse());
  if(from.equals(to)||i.quantity()<=0||i.quantity()>1_000_000_000L)throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
  checkBalance(p.id,from,i.quantity());
  return List.of(append(p.id,from,-i.quantity(),i.reference(),actor),append(p.id,to,i.quantity(),i.reference(),actor));
 }
 @Transactional(readOnly=true) public Page<StockMovement> history(Long productId,int page,int size){return productId==null?movements.findAll(page(page,size)):movements.findByProductId(productId,page(page,size));}
}
