package com.crmnew.catalog;
import jakarta.validation.Valid;
import java.security.Principal;
import java.util.List;
import org.springframework.data.domain.Page;
import org.springframework.http.HttpStatus;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
@RestController @RequestMapping("/api")
public class CatalogController {
 private final CatalogService service;
 public CatalogController(CatalogService service){this.service=service;}
 @GetMapping("/products")
 public Page<CatalogService.ProductView> products(@RequestParam(defaultValue="0") int page,
    @RequestParam(defaultValue="25") int size,@RequestParam(defaultValue="") String q,
    @RequestParam(defaultValue="") String category,@RequestParam(defaultValue="") String brand,
    @RequestParam(defaultValue="ALL") CatalogService.StockFilter stock){
  return service.list(page,size,q,category,brand,stock);
 }
 @GetMapping("/products/{id}") public CatalogService.ProductView product(@PathVariable long id){return service.detail(id);}
 @PostMapping("/products") @ResponseStatus(HttpStatus.CREATED) public CatalogService.ProductView create(@Valid @RequestBody CatalogService.ProductInput i){return service.create(i);}
 @PutMapping("/products/{id}") public CatalogService.ProductView update(@PathVariable long id,@Valid @RequestBody CatalogService.ProductInput i,Principal p){return service.update(id,i,p.getName());}
 @GetMapping("/products/{id}/price-history")
 public ResponseEntity<Page<CatalogService.PriceChange>> priceHistory(@PathVariable long id,
   @RequestParam(defaultValue="0") int page,@RequestParam(defaultValue="25") int size){
  return ResponseEntity.ok().cacheControl(CacheControl.noStore().cachePrivate()).body(service.priceHistory(id,page,size));
 }
 @GetMapping("/inventory") public Page<StockMovement> history(@RequestParam(required=false) Long productId,@RequestParam(defaultValue="0") int page,@RequestParam(defaultValue="25") int size){return service.history(productId,page,size);}
 @PostMapping("/inventory/movements") @ResponseStatus(HttpStatus.CREATED) public StockMovement move(@Valid @RequestBody CatalogService.StockInput i,Principal p){return service.move(i,p.getName());}
 @PostMapping("/inventory/transfers") @ResponseStatus(HttpStatus.CREATED) public List<StockMovement> transfer(@Valid @RequestBody CatalogService.TransferInput i,Principal p){return service.transfer(i,p.getName());}
}
