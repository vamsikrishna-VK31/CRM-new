package com.crmnew.catalog;
import org.junit.jupiter.api.Test;
import java.util.Optional;
import org.springframework.web.server.ResponseStatusException;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
class CatalogServiceTest {
 @Test void rejectsNegativeStock(){ProductRepository products=mock(ProductRepository.class);StockMovementRepository movements=mock(StockMovementRepository.class);Product p=new Product();p.id=1L;when(products.lockById(1L)).thenReturn(Optional.of(p));when(movements.balance(1L,"MAIN")).thenReturn(3L);var service=new CatalogService(products,movements,mock(ProductPriceRevisionRepository.class));var request=new CatalogService.StockInput(1L,"main",4,CatalogService.Direction.OUT,"sale");assertEquals(409,assertThrows(ResponseStatusException.class,()->service.move(request,"admin")).getStatusCode().value());verify(movements,never()).save(any());}
 @Test void transferWritesOppositeMovements(){ProductRepository products=mock(ProductRepository.class);StockMovementRepository movements=mock(StockMovementRepository.class);Product p=new Product();p.id=1L;when(products.lockById(1L)).thenReturn(Optional.of(p));when(movements.balance(1L,"MAIN")).thenReturn(10L);when(movements.save(any(StockMovement.class))).thenAnswer(i->i.getArgument(0));var service=new CatalogService(products,movements,mock(ProductPriceRevisionRepository.class));var result=service.transfer(new CatalogService.TransferInput(1L,"main","branch",4,"transfer"),"admin");assertEquals(-4,result.get(0).quantity);assertEquals(4,result.get(1).quantity);assertEquals("BRANCH",result.get(1).warehouse);}
}
