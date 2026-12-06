package com.crmnew.purchase;
import com.crmnew.catalog.*;
import jakarta.validation.constraints.*;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.Locale;
import org.springframework.data.domain.*;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;
@Service
public class PurchaseService {
 public record VendorInput(@NotBlank @Size(max=80) String code,@NotBlank @Size(max=180) String name,@Email @Size(max=255) String email,@Size(max=255) String phone,@Size(max=255) String gstNumber,@Size(max=255) String address){}
 public record OrderInput(@NotBlank @Size(max=80) String reference,@NotNull Long vendorId,@NotNull Long productId,@NotBlank @Size(max=80) String warehouse,@Min(1) @Max(1000000000) long quantity,@NotNull @DecimalMin("0.01") @Digits(integer=17,fraction=2) BigDecimal unitCost){}
 public record PayInput(@NotBlank @Size(max=80) String reference,@NotNull @DecimalMin("0.01") @Digits(integer=17,fraction=2) BigDecimal amount,@NotNull VendorPayment.Method method){}
 private final VendorRepository vendors;private final PurchaseRepository purchases;private final VendorPaymentRepository payments;private final ProductRepository products;private final CatalogService catalog;
 public PurchaseService(VendorRepository vendors,PurchaseRepository purchases,VendorPaymentRepository payments,ProductRepository products,CatalogService catalog){this.vendors=vendors;this.purchases=purchases;this.payments=payments;this.products=products;this.catalog=catalog;}
 private Pageable page(int page,int size){if(page<0||size<1||size>100)throw new ResponseStatusException(HttpStatus.BAD_REQUEST);return PageRequest.of(page,size,Sort.by("id").descending());}
 @Transactional(readOnly=true) public Page<Vendor> vendors(int page,int size){return vendors.findAll(page(page,size));}
 @Transactional(readOnly=true) public Page<Purchase> orders(int page,int size){return purchases.findAll(page(page,size));}
 @Transactional(readOnly=true) public Page<VendorPayment> payments(int page,int size){return payments.findAll(page(page,size));}
 @Transactional public Vendor vendor(VendorInput i){Vendor v=new Vendor();v.code=i.code().trim();v.name=i.name().trim();v.email=i.email();v.phone=i.phone();v.gstNumber=i.gstNumber();v.address=i.address();return vendors.saveAndFlush(v);}
 @Transactional public Purchase order(OrderInput i,String actor){
 if(!vendors.existsById(i.vendorId()))throw new ResponseStatusException(HttpStatus.NOT_FOUND,"Vendor not found");
 var product=products.findById(i.productId()).orElseThrow(()->new ResponseStatusException(HttpStatus.NOT_FOUND,"Product not found"));
 if(!product.active||i.quantity()<1||i.unitCost()==null||i.unitCost().signum()<=0)throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
 Purchase p=new Purchase();p.reference=i.reference().trim();p.vendorId=i.vendorId();p.productId=i.productId();p.warehouse=i.warehouse().trim().toUpperCase(Locale.ROOT);p.quantity=i.quantity();p.unitCost=i.unitCost().setScale(2);p.total=p.unitCost.multiply(BigDecimal.valueOf(p.quantity));if(p.total.precision()>19)throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"Total too large");p.paid=BigDecimal.ZERO.setScale(2);p.status=Purchase.Status.ORDERED;p.orderedAt=Instant.now();p.orderedBy=actor;return purchases.saveAndFlush(p);
 }
 private Purchase lock(long id){return purchases.lockById(id).orElseThrow(()->new ResponseStatusException(HttpStatus.NOT_FOUND));}
 @Transactional public Purchase receive(long id,String actor){Purchase p=lock(id);if(p.status!=Purchase.Status.ORDERED)throw new ResponseStatusException(HttpStatus.CONFLICT,"Order not open");catalog.move(new CatalogService.StockInput(p.productId,p.warehouse,p.quantity,CatalogService.Direction.IN,"PURCHASE:"+p.id),actor);p.status=Purchase.Status.RECEIVED;p.receivedAt=Instant.now();p.receivedBy=actor;return purchases.saveAndFlush(p);}
 @Transactional public Purchase cancel(long id){Purchase p=lock(id);if(p.status!=Purchase.Status.ORDERED)throw new ResponseStatusException(HttpStatus.CONFLICT);p.status=Purchase.Status.CANCELLED;return purchases.saveAndFlush(p);}
 @Transactional public VendorPayment pay(long id,PayInput i,String actor){Purchase p=lock(id);if(p.status!=Purchase.Status.RECEIVED||i.amount()==null||i.amount().signum()<=0||i.amount().scale()>2||i.amount().compareTo(p.total.subtract(p.paid))>0)throw new ResponseStatusException(HttpStatus.CONFLICT,"Invalid payment or outstanding balance");VendorPayment v=new VendorPayment();v.purchaseId=id;v.reference=i.reference().trim();v.amount=i.amount().setScale(2);v.method=i.method();v.recordedAt=Instant.now();v.recordedBy=actor;payments.saveAndFlush(v);p.paid=p.paid.add(v.amount);purchases.saveAndFlush(p);return v;}
}
